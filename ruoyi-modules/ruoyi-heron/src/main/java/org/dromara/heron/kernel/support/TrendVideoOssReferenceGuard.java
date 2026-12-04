package org.dromara.heron.kernel.support;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronTrendVideo;
import org.dromara.heron.persistence.mapper.HeronTrendVideoMapper;
import org.dromara.system.api.OssReferenceGuard;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 抖音热点视频原片的 OSS 引用保护。
 *
 * <p>heron_trend_video.oss_id 仍指向某个 ossId 时，清理任务只统计、不删行。
 * 生产库可能还没有这张表，MySQL 1146 时按“无引用”处理，不影响其他清理。</p>
 *
 * @author heron
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TrendVideoOssReferenceGuard implements OssReferenceGuard {

    private final HeronTrendVideoMapper trendVideoMapper;

    /**
     * 查询仍被 heron_trend_video 引用的 ossId。
     *
     * @param ossIds 待检查的 ossId
     * @return 被引用的 ossId
     */
    @Override
    public Set<Long> referenced(Collection<Long> ossIds) {
        if (ossIds == null || ossIds.isEmpty()) {
            return Set.of();
        }
        try {
            return trendVideoMapper.selectList(QueryBuilder.lambda(HeronTrendVideo.class)
                    .select(HeronTrendVideo::getOssId)
                    .in(HeronTrendVideo::getOssId, ossIds)
                    .build())
                .stream()
                .map(HeronTrendVideo::getOssId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        } catch (BadSqlGrammarException e) {
            Throwable cause = e.getMostSpecificCause();
            if (cause instanceof SQLException sqlException && sqlException.getErrorCode() == 1146) {
                log.warn("heron_trend_video 表不存在，跳过 trend 视频引用检查");
                return Set.of();
            }
            throw e;
        }
    }
}
