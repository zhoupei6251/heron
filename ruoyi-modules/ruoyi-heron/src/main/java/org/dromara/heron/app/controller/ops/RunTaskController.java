package org.dromara.heron.app.controller.ops;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.vo.RunEventVo;
import org.dromara.heron.domain.vo.RunGraphVo;
import org.dromara.heron.domain.vo.RunTaskDetailVo;
import org.dromara.heron.domain.vo.RunTaskVo;
import org.dromara.heron.api.IRunTaskService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Run 任务图、子任务详情、事件与单节点重试入口。
 *
 * <p>权限沿用项目权限：查询 {@code heron:project:query}，重试 {@code heron:project:generate}。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron")
public class RunTaskController extends BaseController {

    private final IRunTaskService runTasks;

    /**
     * 查询 Run 的任务图。
     *
     * @param runId Run ID
     * @return 节点与依赖边
     */
    @SaCheckPermission(value = {"heron:project:query", "heron:articleProject:query"}, mode = SaMode.OR)
    @GetMapping("/runs/{runId}/graph")
    public R<RunGraphVo> graph(@PathVariable long runId) {
        return R.ok(runTasks.graph(runId));
    }

    /**
     * 查询 Run 的子任务列表。
     *
     * @param runId Run ID
     * @return 子任务列表
     */
    @SaCheckPermission(value = {"heron:project:query", "heron:articleProject:query"}, mode = SaMode.OR)
    @GetMapping("/runs/{runId}/tasks")
    public R<List<RunTaskVo>> tasks(@PathVariable long runId) {
        return R.ok(runTasks.queryTasks(runId));
    }

    /**
     * 查询 Run 事件；前端用 afterSeq 增量补发。
     *
     * @param runId    Run ID
     * @param afterSeq 上次已读序号，可空
     * @return 事件列表
     */
    @SaCheckPermission(value = {"heron:project:query", "heron:articleProject:query"}, mode = SaMode.OR)
    @GetMapping("/runs/{runId}/events")
    public R<List<RunEventVo>> events(@PathVariable long runId,
                                      @RequestParam(required = false) Long afterSeq) {
        return R.ok(runTasks.events(runId, afterSeq));
    }

    /**
     * 查询子任务详情与尝试历史。
     *
     * @param taskId 子任务 ID
     * @return 详情
     */
    @SaCheckPermission(value = {"heron:project:query", "heron:articleProject:query"}, mode = SaMode.OR)
    @GetMapping("/tasks/{taskId}")
    public R<RunTaskDetailVo> detail(@PathVariable long taskId) {
        return R.ok(runTasks.queryDetail(taskId));
    }

    /**
     * 同一输入下重试失败子任务。
     *
     * @param taskId 子任务 ID
     * @return 重置后的子任务
     */
    @SaCheckPermission(value = {"heron:project:generate", "heron:articleProject:generate"}, mode = SaMode.OR)
    @Log(title = "重试子任务", businessType = BusinessType.OTHER)
    @RepeatSubmit
    @PostMapping("/tasks/{taskId}/retry")
    public R<RunTaskVo> retry(@PathVariable long taskId) {
        return R.ok(runTasks.retry(taskId));
    }
}
