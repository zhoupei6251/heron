package org.dromara.system.service.impl;

import cn.hutool.core.convert.Convert;
import cn.hutool.core.lang.Dict;
import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.CacheNames;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.oss.client.OssClient;
import org.dromara.common.oss.factory.OssFactory;
import org.dromara.common.redis.utils.CacheUtils;
import org.dromara.common.redis.utils.RedisUtils;
import org.dromara.system.api.OssReferenceGuard;
import org.dromara.system.config.SysOssCleanupProperties;
import org.dromara.system.domain.SysOss;
import org.dromara.system.domain.SysUser;
import org.dromara.system.mapper.SysOssMapper;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.service.ISysOssCleanupService;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * sys_oss 孤儿行清理实现。
 *
 * <p>判定只认对象键 HEAD：只有 404 / NoSuchKey 算缺失。首次缺失写 ext1 标记，
 * 缺失满宽限天数才删除元数据；任何一次 HEAD 命中都会清掉标记。</p>
 *
 * @author heron
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SysOssCleanupServiceImpl implements ISysOssCleanupService {

    /**
     * 多实例互斥锁，2 小时自动过期，避免实例崩溃后永久锁死。
     */
    private static final String LOCK_KEY = "global:sys_oss:cleanup:lock";

    /**
     * 扫描游标，记录上一轮处理到的最大 ossId；单轮达到上限时下一轮从这里继续。
     */
    private static final String CURSOR_KEY = "global:sys_oss:cleanup:cursor";

    /**
     * 探活随机键前缀；随机键正常应为 404。
     */
    private static final String PROBE_KEY_PREFIX = "_cleanup_probe/";

    /**
     * 单个存储配置连续 HEAD 失败多少次后中止本轮。
     */
    private static final int MAX_CONSECUTIVE_ERRORS = 10;

    /**
     * 引用检查单批 IN 查询上限。
     */
    private static final int REFERENCE_CHUNK_SIZE = 500;

    private static final String MISSING_SINCE = "ossMissingSince";

    private static final String MISSING_CHECKS = "ossMissingChecks";

    private final SysOssMapper ossMapper;

    private final SysUserMapper userMapper;

    private final SysOssCleanupProperties properties;

    private final JsonMapper jsonMapper;

    private final List<OssReferenceGuard> referenceGuards;

    /**
     * 执行一轮清理。
     *
     * @return 本轮统计
     */
    @Override
    public CleanupReport runOnce() {
        long start = System.currentTimeMillis();
        String runId = IdUtil.fastSimpleUUID();
        if (!tryLock(runId)) {
            log.info("sys_oss 清理已有实例在运行，跳过本轮");
            return CleanupReport.skipped(System.currentTimeMillis() - start);
        }

        Stats stats = new Stats();
        try {
            doRun(stats);
        } finally {
            releaseLock(runId);
            stats.durationMs = System.currentTimeMillis() - start;
            logReport(stats);
        }
        return stats.toReport(false);
    }

    /**
     * 尝试获取本轮清理锁。
     *
     * @param runId 本轮运行 ID
     * @return 是否拿到锁
     */
    protected boolean tryLock(String runId) {
        return RedisUtils.setObjectIfAbsent(LOCK_KEY, runId, Duration.ofHours(2));
    }

    /**
     * 读取上一轮扫描游标。
     *
     * @return 起始 ossId，没有游标时返回 0
     */
    protected long readCursor() {
        return Convert.toLong(RedisUtils.getCacheObject(CURSOR_KEY), 0L);
    }

    /**
     * 保存本轮扫描游标，保留 7 天；长时间不跑时自然回到全表扫描。
     *
     * @param cursor 已处理到的最大 ossId
     */
    protected void writeCursor(long cursor) {
        RedisUtils.setCacheObject(CURSOR_KEY, cursor, Duration.ofDays(7));
    }

    /**
     * 扫描到表尾后清除游标，避免表被清空重建后 ossId 回绕导致漏扫。
     */
    protected void resetCursor() {
        RedisUtils.deleteObject(CURSOR_KEY);
    }

    /**
     * 获取指定存储配置的客户端。
     *
     * @param service 存储配置键
     * @return OSS 客户端
     */
    protected OssClient ossClient(String service) {
        return OssFactory.instance(service);
    }

    /**
     * 清除指定 ossId 的缓存。
     *
     * @param ossId 对象主键
     */
    protected void evictCache(Long ossId) {
        CacheUtils.evict(CacheNames.SYS_OSS, ossId);
    }

    /**
     * 游标扫描 sys_oss，按 service 分组后逐个对象探活。
     *
     * @param stats 统计
     */
    private void doRun(Stats stats) {
        int batchSize = Math.max(1, properties.getBatchSize());
        int maxPerRun = Math.max(1, properties.getMaxPerRun());
        LocalDateTime cutoff = LocalDateTime.now().minusHours(Math.max(1, properties.getMinAgeHours()));
        long cursor = readCursor();

        while (stats.scanned < maxPerRun) {
            List<SysOss> rows = ossMapper.selectList(new LambdaQueryWrapper<SysOss>()
                .select(SysOss::getOssId, SysOss::getService, SysOss::getFileName,
                    SysOss::getUrl, SysOss::getCreateTime, SysOss::getExt1)
                .gt(SysOss::getOssId, cursor)
                .lt(SysOss::getCreateTime, cutoff)
                .orderByAsc(SysOss::getOssId)
                .last("limit " + batchSize));
            if (rows.isEmpty()) {
                resetCursor();
                break;
            }
            long nextCursor = rows.get(rows.size() - 1).getOssId();
            processBatch(rows, stats);
            writeCursor(nextCursor);
            cursor = nextCursor;
        }
    }

    /**
     * 处理一批行：先做引用检查，再按存储配置分组。
     *
     * @param rows  一批 sys_oss 行
     * @param stats 统计
     */
    private void processBatch(List<SysOss> rows, Stats stats) {
        Map<String, List<SysOss>> groups = new LinkedHashMap<>();
        List<SysOss> missingService = new ArrayList<>();
        for (SysOss row : rows) {
            if (StringUtils.isBlank(row.getService())) {
                missingService.add(row);
            } else {
                groups.computeIfAbsent(row.getService(), key -> new ArrayList<>()).add(row);
            }
        }
        if (!missingService.isEmpty()) {
            stats.scanned += missingService.size();
            stats.invalid += missingService.size();
        }

        Set<Long> referenced = collectReferenced(rows);
        for (Map.Entry<String, List<SysOss>> entry : groups.entrySet()) {
            processService(entry.getKey(), entry.getValue(), referenced, stats);
        }
    }

    /**
     * 处理单个存储配置下的行。
     *
     * @param service    存储配置键
     * @param rows       该配置下的行
     * @param referenced 被业务引用的 ossId
     * @param stats      统计
     */
    private void processService(String service, List<SysOss> rows, Set<Long> referenced, Stats stats) {
        OssClient client;
        try {
            client = ossClient(service);
        } catch (RuntimeException e) {
            stats.scanned += rows.size();
            stats.unknownService += rows.size();
            log.warn("sys_oss 清理跳过配置 [{}]：{}", service, e.getMessage());
            return;
        }

        String probeKey = PROBE_KEY_PREFIX + IdUtil.fastSimpleUUID();
        try {
            if (client.exists(probeKey)) {
                stats.scanned += rows.size();
                stats.unavailableService += rows.size();
                log.warn("sys_oss 清理配置 [{}] 探活异常：随机键命中，跳过该配置", service);
                return;
            }
        } catch (RuntimeException e) {
            stats.scanned += rows.size();
            stats.unavailableService += rows.size();
            log.warn("sys_oss 清理配置 [{}] 探活失败，跳过该配置：{}", service, e.getMessage());
            return;
        }

        LocalDateTime now = LocalDateTime.now();
        int consecutiveErrors = 0;
        for (SysOss row : rows) {
            stats.scanned++;
            if (StringUtils.isBlank(row.getFileName())) {
                stats.invalid++;
                continue;
            }
            if (isExcluded(row.getFileName())) {
                stats.excluded++;
                continue;
            }
            if (row.getOssId() != null && referenced.contains(row.getOssId())) {
                stats.referenced++;
                continue;
            }

            boolean exists;
            try {
                exists = client.exists(row.getFileName());
                consecutiveErrors = 0;
            } catch (RuntimeException e) {
                stats.errors++;
                consecutiveErrors++;
                log.warn("sys_oss 清理 HEAD 失败 service={} ossId={} key={}：{}",
                    service, row.getOssId(), row.getFileName(), e.getMessage());
                if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                    log.error("sys_oss 清理配置 [{}] 连续 {} 次 HEAD 失败，中止该配置本轮",
                        service, consecutiveErrors);
                    break;
                }
                continue;
            }

            if (exists) {
                clearMissing(row, stats);
                stats.exists++;
            } else {
                handleMissing(row, now, stats);
            }
        }
    }

    /**
     * 处理确认缺失的对象：首次标记，满宽限后删除（dry-run 只统计）。
     *
     * @param row   sys_oss 行
     * @param now   当前时间
     * @param stats 统计
     */
    private void handleMissing(SysOss row, LocalDateTime now, Stats stats) {
        Dict ext;
        try {
            ext = parseExt(row.getExt1());
        } catch (RuntimeException e) {
            stats.invalid++;
            log.warn("sys_oss ext1 不是合法 JSON，跳过标记 ossId={}", row.getOssId());
            return;
        }
        if (ext == null) {
            ext = new Dict();
        }

        LocalDateTime missingSince = parseMissingSince(ext.get(MISSING_SINCE));
        if (missingSince == null) {
            ext.set(MISSING_SINCE, now.toString());
            ext.set(MISSING_CHECKS, 1);
            updateExt(row, ext);
            stats.marked++;
            return;
        }

        int checks = Convert.toInt(ext.get(MISSING_CHECKS), 0) + 1;
        ext.set(MISSING_CHECKS, checks);

        if (missingSince.plusDays(Math.max(0, properties.getGraceDays())).isAfter(now)) {
            updateExt(row, ext);
            stats.withinGrace++;
            return;
        }
        if (properties.isDryRun()) {
            updateExt(row, ext);
            stats.wouldDelete++;
            return;
        }
        deleteRow(row, stats);
    }

    /**
     * 对象恢复存在时清掉缺失标记，保留 ext1 里的其他业务字段。
     *
     * @param row   sys_oss 行
     * @param stats 统计
     */
    private void clearMissing(SysOss row, Stats stats) {
        Dict ext;
        try {
            ext = parseExt(row.getExt1());
        } catch (RuntimeException e) {
            stats.invalid++;
            log.warn("sys_oss ext1 不是合法 JSON，无法清除缺失标记 ossId={}", row.getOssId());
            return;
        }
        if (ext == null) {
            return;
        }
        boolean changed = ext.remove(MISSING_SINCE) != null;
        changed |= ext.remove(MISSING_CHECKS) != null;
        if (changed) {
            updateExt(row, ext);
            stats.cleared++;
        }
    }

    /**
     * 回写 ext1 标记。
     *
     * @param row sys_oss 行
     * @param ext 扩展字段
     */
    private void updateExt(SysOss row, Dict ext) {
        if (row.getOssId() == null) {
            return;
        }
        ossMapper.update(null, new LambdaUpdateWrapper<SysOss>()
            .eq(SysOss::getOssId, row.getOssId())
            .set(SysOss::getExt1, toJson(ext)));
    }

    /**
     * 解析 ext1；空串返回 null，非法 JSON 抛出运行时异常。
     *
     * @param text ext1 文本
     * @return 扩展字段
     */
    private Dict parseExt(String text) {
        if (StringUtils.isBlank(text)) {
            return null;
        }
        return jsonMapper.readValue(text, jsonMapper.getTypeFactory().constructType(Dict.class));
    }

    /**
     * 序列化 ext1。
     *
     * @param ext 扩展字段
     * @return JSON 文本
     */
    private String toJson(Dict ext) {
        return jsonMapper.writeValueAsString(ext);
    }

    /**
     * 删除元数据并清缓存。
     *
     * @param row   sys_oss 行
     * @param stats 统计
     */
    private void deleteRow(SysOss row, Stats stats) {
        int deleted = ossMapper.deleteById(row.getOssId());
        evictCache(row.getOssId());
        if (deleted > 0) {
            stats.deleted++;
            log.info("sys_oss 清理删除孤儿行 ossId={} service={} key={}",
                row.getOssId(), row.getService(), row.getFileName());
        } else {
            log.debug("sys_oss 清理删除时行已不存在 ossId={}", row.getOssId());
        }
    }

    /**
     * 收集仍被业务引用的 ossId：内置 sys_user.avatar + 各业务模块 SPI。
     *
     * @param rows 一批 sys_oss 行
     * @return 被引用的 ossId
     */
    private Set<Long> collectReferenced(List<SysOss> rows) {
        Set<Long> ids = rows.stream()
            .map(SysOss::getOssId)
            .filter(Objects::nonNull)
            .collect(LinkedHashSet::new, Set::add, Set::addAll);
        if (ids.isEmpty()) {
            return Set.of();
        }

        Set<Long> referenced = new HashSet<>();
        for (List<Long> chunk : chunks(ids)) {
            List<SysUser> users = userMapper.selectList(new LambdaQueryWrapper<SysUser>()
                .select(SysUser::getAvatar)
                .in(SysUser::getAvatar, chunk));
            users.stream()
                .map(SysUser::getAvatar)
                .filter(Objects::nonNull)
                .forEach(referenced::add);
        }

        if (referenceGuards != null) {
            for (OssReferenceGuard guard : referenceGuards) {
                try {
                    Set<Long> hit = guard.referenced(ids);
                    if (hit != null) {
                        referenced.addAll(hit);
                    }
                } catch (RuntimeException e) {
                    // 引用检查失败时保守处理：本批全部视为被引用，绝不删除
                    log.error("sys_oss 引用检查失败 [{}]，本批跳过删除", guard.getClass().getSimpleName(), e);
                    referenced.addAll(ids);
                }
            }
        }
        return referenced;
    }

    /**
     * 把 id 集合切成固定大小的块，避免 IN 参数过大。
     *
     * @param ids id 集合
     * @return 分块结果
     */
    private static List<List<Long>> chunks(Collection<Long> ids) {
        List<Long> list = new ArrayList<>(ids);
        List<List<Long>> result = new ArrayList<>();
        for (int i = 0; i < list.size(); i += REFERENCE_CHUNK_SIZE) {
            result.add(list.subList(i, Math.min(list.size(), i + REFERENCE_CHUNK_SIZE)));
        }
        return result;
    }

    /**
     * 判断对象键是否在排除前缀内。
     *
     * @param key 对象键
     * @return 是否排除
     */
    private boolean isExcluded(String key) {
        List<String> prefixes = properties.getExcludeKeyPrefixes();
        if (prefixes == null) {
            return false;
        }
        for (String prefix : prefixes) {
            if (StringUtils.isNotBlank(prefix) && key.startsWith(prefix.trim())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 解析缺失起始时间；格式非法时返回 null，按首次缺失重新标记。
     *
     * @param value ext1 中的值
     * @return 缺失起始时间
     */
    private static LocalDateTime parseMissingSince(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDateTime.parse(String.valueOf(value));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * 释放分布式锁；只删自己持有的锁，避免误删其他实例的锁。
     *
     * @param runId 本轮运行 ID
     */
    protected void releaseLock(String runId) {
        try {
            Object holder = RedisUtils.getCacheObject(LOCK_KEY);
            if (runId.equals(holder)) {
                RedisUtils.deleteObject(LOCK_KEY);
            }
        } catch (RuntimeException e) {
            log.warn("sys_oss 清理锁释放失败，等待 TTL 自动过期：{}", e.getMessage());
        }
    }

    /**
     * 打印本轮统计。
     *
     * @param stats 统计
     */
    private void logReport(Stats stats) {
        log.info("sys_oss 清理完成 dryRun={} scanned={} exists={} marked={} cleared={} withinGrace={} "
                + "wouldDelete={} deleted={} referenced={} excluded={} invalid={} unknownService={} "
                + "unavailableService={} errors={} durationMs={}",
            properties.isDryRun(), stats.scanned, stats.exists, stats.marked, stats.cleared,
            stats.withinGrace, stats.wouldDelete, stats.deleted, stats.referenced, stats.excluded,
            stats.invalid, stats.unknownService, stats.unavailableService, stats.errors, stats.durationMs);
    }

    /**
     * 单轮统计。
     */
    private static final class Stats {

        private long scanned;
        private long exists;
        private long marked;
        private long cleared;
        private long withinGrace;
        private long wouldDelete;
        private long deleted;
        private long referenced;
        private long excluded;
        private long invalid;
        private long unknownService;
        private long unavailableService;
        private long errors;
        private long durationMs;

        /**
         * 转成对外报表。
         *
         * @param skipped 是否跳过
         * @return 报表
         */
        private CleanupReport toReport(boolean skipped) {
            return new CleanupReport(skipped, scanned, exists, marked, cleared, withinGrace,
                wouldDelete, deleted, referenced, excluded, invalid, unknownService,
                unavailableService, errors, durationMs);
        }
    }
}
