package org.dromara.heron.app.controller.intake;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.HeronResearchTask;
import org.dromara.heron.domain.bo.ResearchTaskCreateBo;
import org.dromara.heron.domain.bo.ResearchTaskQueryBo;
import org.dromara.heron.domain.vo.ResearchTaskVo;
import org.dromara.heron.api.IResearchTaskService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 研究任务：发起、查看、取消。
 *
 * <p>发起是异步的：一轮研究最长 10 分钟，同步等必然被网关掐断。接口立刻返回当前状态，
 * 结果靠列表/详情回看。
 *
 * <p>条件装配跟服务保持一致：{@code heron.agent.enabled=false} 时这个控制器整个不注册。
 * 否则服务 Bean 不存在，控制器装配失败会把整个应用带崩。
 *
 * <p>权限统一在 {@code heron:research:*} 下：列表、详情、发起/重跑与取消分别对应 list/query/run/cancel。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/research")
@ConditionalOnProperty(prefix = "heron.agent", name = "enabled", havingValue = "true")
public class ResearchTaskController extends BaseController {

    private static final String DEFAULT_GOAL =
        "判断这条机会值不值得做成一条 60 秒的数据视频，并说明你的依据。";

    private final IResearchTaskService researchTasks;

    /**
     * 分页查询研究任务，支持机会、状态与决策类型过滤。
     *
     * <p>权限 {@code heron:research:list}。
     *
     * @param query     筛选条件；时间范围预留 {@code params}
     * @param pageQuery 分页参数
     * @return 研究任务分页结果
     */
    @SaCheckPermission("heron:research:list")
    @GetMapping("/list")
    public R<PageResult<ResearchTaskVo>> list(ResearchTaskQueryBo query, PageQuery pageQuery) {
        return R.ok(researchTasks.queryPageList(query, pageQuery));
    }

    /**
     * 研究任务详情。
     *
     * <p>任务不存在时 {@code data} 为 null，不抛 404；页面按空结果处理。
     * 权限 {@code heron:research:query}。
     *
     * @param researchId 研究任务 ID
     * @return 任务详情，不存在时为 null
     */
    @SaCheckPermission("heron:research:query")
    @GetMapping("/{researchId}")
    public R<ResearchTaskVo> getInfo(@PathVariable long researchId) {
        return R.ok(toVo(researchTasks.find(researchId)));
    }

    /**
     * 为一条机会建研究任务并立刻排上执行；同一机会同一天复用已有任务。
     *
     * <p>这里走 {@code trigger} 而不是 {@code requeue}：发起研究只该「建或返回」，
     * 不该顺手把已跑完的旧任务重跑一遍——那既违背「同机会同日只研究一次」，
     * 也让重复点按钮等于重复烧额度。显式重跑有自己的入口。
     *
     * <p>执行是异步的：一轮研究最长 10 分钟，同步等必然被网关掐断。线程池满时任务仍留在库里排队，
     * 由调度器下一拍再领，不向调用方报错。权限 {@code heron:research:run}。
     *
     * @param body 机会 ID 与可选的研究目标；目标为空时使用默认目标
     * @return 触发后的任务快照（通常是 queued）
     */
    @SaCheckPermission("heron:research:run")
    @RepeatSubmit
    @Log(title = "数据机会研究", businessType = BusinessType.INSERT, isSaveRequestData = false)
    @PostMapping
    public R<ResearchTaskVo> create(@Valid @RequestBody ResearchTaskCreateBo body) {
        String goal = body.getGoal() == null || body.getGoal().isBlank()
            ? DEFAULT_GOAL : body.getGoal().trim();
        long researchId = researchTasks.createFor(body.getOpportunityId(), goal);
        return R.ok(toVo(researchTasks.trigger(researchId)));
    }

    /**
     * 重跑：只有排队中或租约已过期的任务会被重新领走。
     *
     * <p>已结束的任务不会因为再点一次而执行——显式重跑走 {@code rerun}。
     * 权限 {@code heron:research:run}。
     *
     * @param researchId 研究任务 ID
     * @return 触发后的任务快照
     * @throws org.dromara.heron.domain.HeronBusinessException 任务不存在（404 {@code research_not_found}）
     */
    @SaCheckPermission("heron:research:run")
    @RepeatSubmit
    @Log(title = "数据机会研究", businessType = BusinessType.UPDATE, isSaveRequestData = false)
    @PostMapping("/{researchId}/run")
    public R<ResearchTaskVo> run(@PathVariable long researchId) {
        return R.ok(toVo(researchTasks.trigger(researchId)));
    }

    /**
     * 取消研究任务：排队中直接置为已取消，执行中由执行方探测后收尾。
     *
     * <p>权限 {@code heron:research:cancel}。
     *
     * @param researchId 研究任务 ID
     * @return 取消后的任务
     * @throws org.dromara.heron.domain.HeronBusinessException 任务不存在（404 {@code research_not_found}）
     */
    @SaCheckPermission("heron:research:cancel")
    @Log(title = "数据机会研究", businessType = BusinessType.UPDATE)
    @PostMapping("/{researchId}/cancel")
    public R<ResearchTaskVo> cancel(@PathVariable long researchId) {
        return R.ok(toVo(researchTasks.cancel(researchId)));
    }

    /**
     * 重跑已结束的任务：先回退到排队再触发，直接触发是领不走的。
     *
     * <p>只回退终态（成功/部分成功/失败/已取消）或租约已过期的 cancelling；
     * 执行中或排队中的重复点击不会改变状态。权限 {@code heron:research:run}。
     *
     * @param researchId 研究任务 ID
     * @return 重排并触发后的任务快照
     * @throws org.dromara.heron.domain.HeronBusinessException 任务不存在（404 {@code research_not_found}）
     */
    @SaCheckPermission("heron:research:run")
    @RepeatSubmit
    @Log(title = "数据机会研究", businessType = BusinessType.UPDATE, isSaveRequestData = false)
    @PostMapping("/{researchId}/rerun")
    public R<ResearchTaskVo> rerun(@PathVariable long researchId) {
        return R.ok(toVo(researchTasks.requeue(researchId)));
    }

    /** 实体转 VO；找不到任务时返回 null，不在这里抛 404。 */
    private static ResearchTaskVo toVo(HeronResearchTask task) {
        return task == null ? null : MapstructUtils.convert(task, ResearchTaskVo.class);
    }
}
