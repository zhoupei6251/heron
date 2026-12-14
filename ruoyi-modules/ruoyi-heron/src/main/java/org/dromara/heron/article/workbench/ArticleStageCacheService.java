package org.dromara.heron.article.workbench;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticlePipelineProperties;
import org.dromara.heron.domain.HeronArticleStageCache;
import org.dromara.heron.persistence.mapper.HeronArticleStageCacheMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * 图文阶段产物缓存。
 *
 * <p>键由项目、阶段、输入 SHA 与配置 SHA 唯一确定；只缓存可重放的生成阶段，
 * 不缓存需要新版本身份的 bundle.freeze。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleStageCacheService {

    private final HeronArticleStageCacheMapper caches;
    private final ArticlePipelineProperties policy;

    public Optional<Hit> find(long projectId, String stageKey, String inputHash, String configHash) {
        if (!policy.isStageCacheEnabled()) {
            return Optional.empty();
        }
        HeronArticleStageCache row = caches.selectOne(QueryBuilder.lambda(HeronArticleStageCache.class)
            .eq(HeronArticleStageCache::getProjectId, projectId)
            .eq(HeronArticleStageCache::getStageKey, stageKey)
            .eq(HeronArticleStageCache::getInputHash, inputHash)
            .eq(HeronArticleStageCache::getConfigHash, configHash)
            .eq(HeronArticleStageCache::getStatus, "AVAILABLE")
            .last("LIMIT 1").build());
        if (row == null || row.getArtifactId() == null || row.getOutputJson() == null) {
            return Optional.empty();
        }
        log.info("图文阶段缓存命中 projectId={} stage={} input={} config={}",
            projectId, stageKey, shortHash(inputHash), shortHash(configHash));
        return Optional.of(new Hit(row.getArtifactId(), row.getOutputJson()));
    }

    @Transactional(rollbackFor = Exception.class)
    public Hit put(long projectId, String stageKey, String inputHash, String configHash,
                   long artifactId, String outputJson, long actor) {
        if (!policy.isStageCacheEnabled()) {
            return new Hit(artifactId, outputJson);
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticleStageCache row = new HeronArticleStageCache();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setProjectId(projectId);
        row.setStageKey(stageKey);
        row.setInputHash(inputHash);
        row.setConfigHash(configHash);
        row.setArtifactId(artifactId);
        row.setOutputJson(outputJson);
        row.setStatus("AVAILABLE");
        row.setCreateBy(actor);
        row.setUpdateBy(actor);
        row.setCreateTime(now);
        row.setUpdateTime(now);
        try {
            caches.insert(row);
            return new Hit(artifactId, outputJson);
        } catch (DuplicateKeyException e) {
            // 并发 Worker 同时完成同一阶段：读取先写入的一份，保持输出一致。
            return find(projectId, stageKey, inputHash, configHash)
                .orElse(new Hit(artifactId, outputJson));
        }
    }

    private static String shortHash(String hash) {
        return hash == null || hash.length() <= 12 ? hash : hash.substring(0, 12);
    }

    public record Hit(long artifactId, String outputJson) { }
}
