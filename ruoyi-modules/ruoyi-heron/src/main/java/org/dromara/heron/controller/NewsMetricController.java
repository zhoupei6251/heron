package org.dromara.heron.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.bo.NewsMetricBo;
import org.dromara.heron.domain.vo.NewsMetricVo;
import org.dromara.heron.domain.vo.NewsPerformanceInsightVo;
import org.dromara.heron.domain.vo.NewsSuggestionVo;
import org.dromara.heron.domain.vo.StrategyHypothesisVo;
import org.dromara.heron.domain.vo.StrategyReferenceVo;
import org.dromara.heron.service.INewsMetricService;
import org.dromara.heron.service.impl.shared.research.StrategyHypothesisService;
import org.dromara.heron.service.impl.shared.research.StrategyReferenceService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 发布表现回填：平台侧拿到的数据录进来，选题器会参考最近几期。
 *
 * <p>回填要求 {@code heron:newsWork:publish}，其余查询要求 {@code heron:newsWork:list}（生成假设除外）。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/metrics")
public class NewsMetricController extends BaseController {
    private final INewsMetricService metrics;
    private final StrategyReferenceService references;
    private final StrategyHypothesisService hypotheses;

    /**
     * 追加一条发布表现记录（每次采集都新增，不覆盖历史）。
     *
     * <p>权限 {@code heron:newsWork:publish}。
     *
     * @param bo 版本 ID、平台与播放/完播/互动数据
     * @return 保存后的记录
     * @throws org.dromara.heron.domain.HeronBusinessException 版本或平台缺失（400 {@code metric_invalid}）、
     *         版本不存在（404 {@code metric_version_missing}）、保存失败（409 {@code metric_write}）
     */
    @SaCheckPermission("heron:newsWork:publish")
    @Log(title = "发布表现", businessType = BusinessType.INSERT)
    @PostMapping
    public R<NewsMetricVo> save(@RequestBody @Valid NewsMetricBo bo) {
        return R.ok(metrics.save(bo));
    }

    /**
     * 某版本的全部表现记录，按采集时间倒序。
     *
     * <p>权限 {@code heron:newsWork:query}。
     *
     * @param versionId 版本 ID
     * @return 表现记录列表，没有记录时为空表
     */
    @SaCheckPermission("heron:newsWork:query")
    @GetMapping("/{versionId}")
    public R<List<NewsMetricVo>> byVersion(@PathVariable long versionId) {
        return R.ok(metrics.byVersion(versionId));
    }

    /**
     * 归因结论：按维度分桶，结论带证据分量。
     *
     * <p>中位数、样本等级、是否被单条极端值主导，都随结果一起给，前端不必自己猜。
     * 旧版只给均值的 breakdown 接口已经撤掉：同一件事留两个口径，
     * 迟早有人拿均值当结论。权限 {@code heron:newsWork:list}。
     *
     * @param dimension 归因维度，默认 template
     * @return 归因结论页；样本不足时只给原始样本
     * @throws org.dromara.heron.domain.HeronBusinessException 维度不支持（400 {@code metric_dimension_invalid}）
     */
    @SaCheckPermission("heron:newsWork:list")
    @GetMapping("/insight")
    public R<NewsPerformanceInsightVo> insight(
        @RequestParam(defaultValue = "template") String dimension) {
        return R.ok(metrics.performanceInsight(dimension));
    }

    /**
     * 历史表现参考卡。
     *
     * <p>只给人看：这张卡不进提示词，也不自动改策略。
     * 被人工锁定的维度照常返回，但要带上锁定理由与期限，并且不给聚合结论。
     * 权限 {@code heron:newsWork:list}。
     *
     * @param dimension   归因维度，默认 template
     * @param bucketValue 正在看的分组值，可空；空时返回该维度全部分组
     * @return 参考卡
     * @throws org.dromara.heron.domain.HeronBusinessException 维度不支持（400 {@code metric_dimension_invalid}）
     */
    @SaCheckPermission("heron:newsWork:list")
    @GetMapping("/reference")
    public R<StrategyReferenceVo> reference(
        @RequestParam(defaultValue = "template") String dimension,
        @RequestParam(required = false) String bucketValue) {
        return R.ok(references.reference(dimension, bucketValue));
    }

    /**
     * 创作建议：L3 质量报告里的主观条目（subjective / hypothesis）。
     *
     * <p>它们不是结论、也不是预测：采纳与否是人决定的，采纳后要显式记一条策略覆盖。
     * 权限 {@code heron:newsWork:list}。
     *
     * @param limit 返回条数，默认 20，上限 20
     * @return 主观建议列表
     */
    @SaCheckPermission("heron:newsWork:list")
    @GetMapping("/suggestions")
    public R<List<NewsSuggestionVo>> suggestions(@RequestParam(defaultValue = "20") int limit) {
        return R.ok(metrics.suggestions(limit));
    }

    /**
     * 模型提出的策略假设：只作待验证项，不是结论。
     *
     * <p>权限 {@code heron:newsWork:list}。
     *
     * @param limit 返回条数，默认 20，上限 20
     * @return 假设列表，新的在前
     */
    @SaCheckPermission("heron:newsWork:list")
    @GetMapping("/hypotheses")
    public R<List<StrategyHypothesisVo>> hypotheses(@RequestParam(defaultValue = "20") int limit) {
        return R.ok(hypotheses.list(limit));
    }

    /**
     * 生成一批策略假设：人工触发，一次最多 5 条。
     *
     * <p>模型只看归因分组，分组不存在、验证条件不够硬、带预测措辞的一律不进库。
     * 权限 {@code heron:newsWork:review}。
     *
     * @return 本次落库的假设
     * @throws org.dromara.heron.domain.HeronBusinessException 没有可用分组（409 {@code strategy_hypothesis_no_data}）、
     *         模型没有给出可验证假设（409 {@code strategy_hypothesis_invalid}）
     */
    @SaCheckPermission("heron:newsWork:review")
    @Log(title = "策略假设", businessType = BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/hypotheses")
    public R<List<StrategyHypothesisVo>> generateHypotheses() {
        return R.ok(hypotheses.generate());
    }
}
