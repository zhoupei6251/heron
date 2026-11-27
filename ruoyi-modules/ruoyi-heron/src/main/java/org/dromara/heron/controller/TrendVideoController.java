package org.dromara.heron.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.service.impl.shared.support.HeronNewsProperties;
import org.dromara.heron.domain.HeronTrendHotword;
import org.dromara.heron.domain.HeronTrendVideo;
import org.dromara.heron.domain.vo.TrendHotwordVo;
import org.dromara.heron.domain.vo.TrendVideoVo;
import org.dromara.heron.mapper.HeronTrendHotwordMapper;
import org.dromara.heron.mapper.HeronTrendVideoMapper;
import org.dromara.heron.service.impl.shared.research.TrendCollectService;
import org.dromara.heron.service.impl.shared.research.TrendLearnService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 市面爆款候选：看采集到了什么，也能手动触发一次采集。
 *
 * <p>列表先按采集时间、再按热榜位次升序排；热词按最近一次采到的时间倒序、再按位次升序。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/trend")
public class TrendVideoController extends BaseController {

    private final HeronTrendVideoMapper videos;
    private final HeronTrendHotwordMapper hotwords;
    private final TrendCollectService collect;
    private final TrendLearnService learn;
    private final HeronNewsProperties news;

    /**
     * 热度候选分页。
     *
     * <p>{@code onlyShort=true} 只看够短的（上限配 0 表示不过滤，时长未知按够短处理）；
     * 结果按采集时间、热榜位次升序。权限 {@code heron:newsWork:query}。
     *
     * @param pageQuery 分页参数
     * @param onlyShort 是否只看够短的候选，默认 true
     * @return 候选分页结果，{@code shortEnough} 标出每条是否够短
     */
    @SaCheckPermission("heron:newsWork:query")
    @GetMapping("/videos")
    public R<PageResult<TrendVideoVo>> videos(PageQuery pageQuery,
                                              @RequestParam(defaultValue = "true") boolean onlyShort) {
        long maxDuration = news.getTrendMaxDurationMs();
        var lqw = QueryBuilder.lambda(HeronTrendVideo.class);
        if (onlyShort && maxDuration > 0) {
            lqw.and(w -> w.le(HeronTrendVideo::getDurationMs, maxDuration).or().isNull(HeronTrendVideo::getDurationMs));
        }
        lqw.orderByAsc(HeronTrendVideo::getCollectedAt).orderByAsc(HeronTrendVideo::getRankNo);
        var rows = videos.selectVoPage(pageQuery.build(), lqw.build());
        rows.getRecords().forEach(vo -> vo.setShortEnough(
            maxDuration <= 0 || vo.getDurationMs() == null || vo.getDurationMs() <= maxDuration));
        return R.ok(PageResult.build(rows.getRecords(), rows.getTotal()));
    }

    /**
     * 热词分页：按最近一次采到的时间倒序，再按位次升序。
     *
     * <p>权限 {@code heron:newsWork:query}。
     *
     * @param pageQuery 分页参数
     * @return 热词分页结果
     */
    @SaCheckPermission("heron:newsWork:query")
    @GetMapping("/hotwords")
    public R<PageResult<TrendHotwordVo>> hotwords(PageQuery pageQuery) {
        var lqw = QueryBuilder.lambda(HeronTrendHotword.class);
        lqw.orderByDesc(HeronTrendHotword::getLastSeenAt);
        lqw.orderByAsc(HeronTrendHotword::getRankNo);
        var rows = hotwords.selectVoPage(pageQuery.build(), lqw.build());
        return R.ok(PageResult.build(rows.getRecords(), rows.getTotal()));
    }

    /**
     * 手动采集一次；定时任务没开的时候也用它。
     *
     * <p>权限 {@code heron:newsWork:publish}；热词采集失败不拖垮整次采集，作品结果已落库。
     *
     * @return 本次采到的作品数
     * @throws org.dromara.heron.domain.HeronBusinessException 采集脚本输出/退出异常（502/503/504）
     */
    @SaCheckPermission("heron:newsWork:publish")
    @Log(title = "抖音热点采集", businessType = BusinessType.INSERT)
    @PostMapping("/collect")
    public R<Integer> collect() {
        return R.ok(collect.collect());
    }

    /**
     * 手动跑一轮爆款学习；允许 0 条，单条失败不阻塞同批其他样本。
     *
     * <p>权限 {@code heron:newsWork:publish}；没有候选时也会写一份空汇总，保证当天有可读产出。
     *
     * @return 本轮统计（候选、选中、成功、失败、跳过、日期、产物目录与失败明细）
     * @throws org.dromara.heron.domain.HeronBusinessException 学习 Agent 未启用（503 {@code trend_learn_agent_disabled}）、
     *         选样/拆解/归纳输出不合法（502）等
     */
    @SaCheckPermission("heron:newsWork:publish")
    @RepeatSubmit
    @Log(title = "爆款学习闭环", businessType = BusinessType.OTHER, isSaveRequestData = false)
    @PostMapping("/learn")
    public R<TrendLearnService.Report> learn() {
        return R.ok(learn.run());
    }
}
