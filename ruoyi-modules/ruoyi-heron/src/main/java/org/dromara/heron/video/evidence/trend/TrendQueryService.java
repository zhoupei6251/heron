package org.dromara.heron.video.evidence.trend;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.domain.HeronTrendHotword;
import org.dromara.heron.domain.HeronTrendVideo;
import org.dromara.heron.domain.vo.TrendHotwordVo;
import org.dromara.heron.domain.vo.TrendVideoVo;
import org.dromara.heron.persistence.mapper.HeronTrendHotwordMapper;
import org.dromara.heron.persistence.mapper.HeronTrendVideoMapper;
import org.springframework.stereotype.Service;

/**
 * 趋势候选查询：把分页、短时长过滤和 VO 判定留在内容域，控制器不再直接摸 Mapper。
 */
@Service
@RequiredArgsConstructor
public class TrendQueryService {

    private final HeronTrendVideoMapper videos;
    private final HeronTrendHotwordMapper hotwords;
    private final HeronNewsProperties news;

    /**
     * 热度候选分页。{@code onlyShort=true} 只看够短的（上限配 0 表示不过滤，时长未知按够短处理）。
     *
     * @param pageQuery 分页参数
     * @param onlyShort 是否只看够短的候选
     * @return 候选分页结果
     */
    public PageResult<TrendVideoVo> videos(PageQuery pageQuery, boolean onlyShort) {
        long maxDuration = news.getTrendMaxDurationMs();
        var lqw = QueryBuilder.lambda(HeronTrendVideo.class);
        if (onlyShort && maxDuration > 0) {
            lqw.and(w -> w.le(HeronTrendVideo::getDurationMs, maxDuration).or().isNull(HeronTrendVideo::getDurationMs));
        }
        lqw.orderByAsc(HeronTrendVideo::getCollectedAt).orderByAsc(HeronTrendVideo::getRankNo);
        var rows = videos.selectVoPage(pageQuery.build(), lqw.build());
        rows.getRecords().forEach(vo -> vo.setShortEnough(
            maxDuration <= 0 || vo.getDurationMs() == null || vo.getDurationMs() <= maxDuration));
        return PageResult.build(rows.getRecords(), rows.getTotal());
    }

    /**
     * 热词分页：按最近一次采到的时间倒序，再按位次升序。
     *
     * @param pageQuery 分页参数
     * @return 热词分页结果
     */
    public PageResult<TrendHotwordVo> hotwords(PageQuery pageQuery) {
        var lqw = QueryBuilder.lambda(HeronTrendHotword.class);
        lqw.orderByDesc(HeronTrendHotword::getLastSeenAt);
        lqw.orderByAsc(HeronTrendHotword::getRankNo);
        var rows = hotwords.selectVoPage(pageQuery.build(), lqw.build());
        return PageResult.build(rows.getRecords(), rows.getTotal());
    }
}
