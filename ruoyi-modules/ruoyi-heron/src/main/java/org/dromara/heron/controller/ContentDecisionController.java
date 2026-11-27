package org.dromara.heron.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.bo.ContentDecisionQueryBo;
import org.dromara.heron.domain.vo.ContentDecisionVo;
import org.dromara.heron.domain.vo.ResearchCostVo;
import org.dromara.heron.service.IContentDecisionService;
import org.dromara.heron.service.impl.shared.research.ResearchCostService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 内容决策中心：看 Agent 给的判断，并作出人的裁决。
 *
 * <p>「采纳」不等于允许生产——plan.md §7.1 说得明白，最终是否生产仍由业务规则校验。
 * 这里只负责记下人的意图，生产闸在它自己的链路上。
 *
 * <p>权限统一在 {@code heron:decision:*} 下：列表 {@code list}、详情 {@code query}、裁决与提升 {@code decide}。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/decision")
public class ContentDecisionController extends BaseController {

    private final IContentDecisionService decisions;
    private final ResearchCostService costs;

    /**
     * 分页查询决策，支持按机会、决策类型与状态过滤。
     *
     * <p>权限 {@code heron:decision:list}。
     *
     * @param query     机会 ID、决策类型与状态筛选，字段为空时不过滤
     * @param pageQuery 分页参数
     * @return 决策分页结果
     */
    @SaCheckPermission("heron:decision:list")
    @GetMapping("/list")
    public R<PageResult<ContentDecisionVo>> list(ContentDecisionQueryBo query, PageQuery pageQuery) {
        return R.ok(decisions.queryPageList(query, pageQuery));
    }

    /**
     * 决策详情。
     *
     * <p>权限 {@code heron:decision:query}。
     *
     * @param decisionId 决策 ID
     * @return 决策详情
     * @throws org.dromara.heron.domain.HeronBusinessException 决策不存在（404 {@code decision_not_found}）
     */
    @SaCheckPermission("heron:decision:query")
    @GetMapping("/{decisionId}")
    public R<ContentDecisionVo> getInfo(@PathVariable long decisionId) {
        return R.ok(decisions.queryById(decisionId));
    }

    /**
     * 采纳 Agent 的判断；请求体可省略，意见为空时不写意见。
     *
     * <p>只接受待处理状态：已裁决的决策不能被后一次点击改写。
     *
     * @param decisionId 决策 ID
     * @param body       裁决意见，可空
     * @return 裁决后的决策
     * @throws org.dromara.heron.domain.HeronBusinessException 决策不存在（404 {@code decision_not_found}）、
     *         已裁决（409 {@code decision_already_decided}）
     */
    @SaCheckPermission("heron:decision:decide")
    @Log(title = "内容决策", businessType = BusinessType.UPDATE)
    @PostMapping("/{decisionId}/accept")
    public R<ContentDecisionVo> accept(@PathVariable long decisionId,
                                       @RequestBody(required = false) DecisionNoteBo body) {
        return R.ok(decisions.decide(decisionId, true, body == null ? null : body.note()));
    }

    /**
     * 人工否决：理由必填，说不出理由的否决事后没法复盘，也没法反馈给模型。
     *
     * <p>权限 {@code heron:decision:decide}。
     *
     * @param decisionId 决策 ID
     * @param body       否决意见，必须包含 note
     * @return 裁决后的决策
     * @throws org.dromara.heron.domain.HeronBusinessException 理由为空（400 {@code invalid_argument}）、
     *         决策不存在（404 {@code decision_not_found}）、已裁决（409 {@code decision_already_decided}）
     */
    @SaCheckPermission("heron:decision:decide")
    @Log(title = "内容决策", businessType = BusinessType.UPDATE)
    @PostMapping("/{decisionId}/reject")
    public R<ContentDecisionVo> reject(@PathVariable long decisionId,
                                       @RequestBody(required = false) DecisionNoteBo body) {
        return R.ok(decisions.decide(decisionId, false, body == null ? null : body.note()));
    }

    /**
     * 采纳并提升为选题候选。
     *
     * <p>两个动作合成一个接口是刻意的：采纳之后不做提升，那条判断就停在决策中心里没人用。
     * 分成两步的话，第二步一定会被忘掉。后端也把两步放进同一个事务，不留半截状态。
     *
     * <p>提升只产出候选，不建生产任务——plan.md §16 要求它「作为候选之一，不取代总编辑」。
     * 只有已采纳的「建议生产」判断能提升，且只认该研究最新一次执行。
     *
     * @param decisionId 决策 ID
     * @param body       裁决意见与两道人工放行理由，可空；核验冲突或证据链不完整时必须给出对应理由
     * @return 决策 ID 与产出的候选 ID
     * @throws org.dromara.heron.domain.HeronBusinessException 决策不存在（404）、已裁决或状态/类型不允许提升、
     *         旧 attempt、证据链不完整、核验冲突、候选写入失败（409）
     */
    @SaCheckPermission("heron:decision:decide")
    @Log(title = "内容决策", businessType = BusinessType.UPDATE)
    @PostMapping("/{decisionId}/promote")
    public R<PromotionVo> promote(@PathVariable long decisionId,
                                  @RequestBody(required = false) DecisionNoteBo body) {
        long candidateId = decisions.acceptAndPromote(decisionId,
            body == null ? null : body.note(),
            body == null ? null : body.verificationOverride(),
            body == null ? null : body.evidenceOverride());
        return R.ok(new PromotionVo(decisionId, candidateId));
    }

    /**
     * 成本与质量概览：监督工作台用。
     *
     * <p>权限 {@code heron:decision:list}。
     *
     * @param days 统计窗口天数，空或非正数按 30 天
     * @return 研究任务数、token、金额、按等级与决策类型的汇总；{@code priced=false} 表示单价未配置、金额不可信
     */
    @SaCheckPermission("heron:decision:list")
    @GetMapping("/cost")
    public R<ResearchCostVo> cost(@RequestParam(required = false) Integer days) {
        return R.ok(costs.overview(days == null ? 30 : days));
    }

    /**
     * 裁决意见。
     *
     * @param note                 采纳意见，采纳时可省略、否决时必填
     * @param verificationOverride 核验判 DISAGREE 时人工放行的理由；只在提升时用
     * @param evidenceOverride     证据链不完整时人工放行的理由；只在提升时用
     */
    public record DecisionNoteBo(String note, String verificationOverride, String evidenceOverride) {
    }
    /** 提升结果：决策 id 与产出的候选 id。 */
    public record PromotionVo(long decisionId, long candidateId) {
    }
}
