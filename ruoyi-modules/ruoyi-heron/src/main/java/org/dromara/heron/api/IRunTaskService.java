package org.dromara.heron.api;

import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.vo.RunEventVo;
import org.dromara.heron.domain.vo.RunGraphVo;
import org.dromara.heron.domain.vo.RunTaskDetailVo;
import org.dromara.heron.domain.vo.RunTaskVo;
import org.dromara.heron.api.contract.RunPlan;

import java.util.List;

/**
 * Run 子任务生命周期：计划、尝试、心跳、终结、重试与查询。
 */
public interface IRunTaskService {

    /**
     * 为一次 Run 建立阶段节点；重复调用幂等。已有旧单节点的 Run 保持原样。
     *
     * <p>兼容入口：内部经 {@code RunPlanRegistry} 解析冻结计划后委托
     * {@link #planPipelineTask(HeronProductionTask, RunPlan)}。
     *
     * @param run 生产任务 / Run
     */
    void planPipelineTask(HeronProductionTask run);

    /**
     * 按调用方显式给定的冻结计划规划 Run：同一事务写入 graphVersion、节点行与依赖边；
     * 重复调用幂等，不重复插节点或边。计划自身的未知上游 / 成环在写入前拒绝；
     * 已存在节点集合只校验冻结依赖，缺失即抛明确错误，不再隐式补建。
     *
     * @param run  生产任务 / Run
     * @param plan 冻结执行计划
     */
    void planPipelineTask(HeronProductionTask run, RunPlan plan);

    /**
     * 为一次 Run 建立阶段节点；重复调用幂等。
     *
     * @param runId Run ID
     */
    void planPipelineTasks(long runId);

    /**
     * 确保 Run 的阶段节点存在，并返回当前可执行的节点。
     *
     * @param runId Run ID
     * @return 可执行节点；没有就绪节点时为空
     */
    HeronRunTask ensurePipelineTask(long runId);

    /**
     * 取下一个依赖已全部成功的节点；没有就绪节点时为空。
     *
     * @param runId Run ID
     * @return 就绪节点
     */
    HeronRunTask nextReady(long runId);

    /**
     * 清理同一 Run 上不属于当前领取令牌的 running 节点：crash 后新 Worker 必须能把它们重新排队。
     *
     * @param runId    Run ID
     * @param runToken 当前新领取的执行令牌
     */
    void recoverStale(long runId, String runToken);

    /**
     * 开始一次子任务尝试：置 running、递增尝试数、写 Attempt。
     *
     * @param runTaskId 子任务 ID
     * @param run       生产执行归属快照
     * @param workerId  Worker 实例标识
     * @return 更新后的子任务；不存在时为空
     */
    HeronRunTask startAttempt(long runTaskId, ProductionRunVo run, String workerId);

    /**
     * 续租子任务；租约已失效时返回 false。
     *
     * @param task 子任务
     * @return true 表示仍持有租约
     */
    boolean heartbeat(HeronRunTask task);

    /**
     * 子任务成功：落输出摘要、关闭 Attempt、写事件。
     *
     * @param task      子任务
     * @param result    流水线结果
     * @param versionId 交付版本
     * @return true 表示写回生效；false 表示租约已失效或状态已变化
     */
    boolean succeed(HeronRunTask task, ProductionResultVo result, long versionId);

    /**
     * 子任务失败：落错误码与原因、关闭 Attempt、写事件。
     *
     * @param task   子任务
     * @param code   失败码
     * @param reason 失败原因
     * @return true 表示写回生效；false 表示租约已失效或状态已变化
     */
    boolean fail(HeronRunTask task, String code, String reason);

    /**
     * 子任务取消：置 cancelled，Attempt 记为 interrupted。
     *
     * @param task 子任务
     * @return true 表示写回生效；false 表示租约已失效或状态已变化
     */
    boolean cancelled(HeronRunTask task);

    /**
     * 查询 Run 的全部子任务。
     *
     * @param runId Run ID
     * @return 子任务列表
     */
    List<RunTaskVo> queryTasks(long runId);

    /**
     * 查询子任务详情与尝试历史。
     *
     * @param taskId 子任务 ID
     * @return 详情
     */
    RunTaskDetailVo queryDetail(long taskId);

    /**
     * 查询 Run 的任务图。
     *
     * @param runId Run ID
     * @return 节点与依赖边
     */
    RunGraphVo graph(long runId);

    /**
     * 查询 seq 之后的 Run 事件。
     *
     * @param runId    Run ID
     * @param afterSeq 上次已读事件序号；空表示从头
     * @return 事件列表
     */
    List<RunEventVo> events(long runId, Long afterSeq);

    /**
     * 同一输入下重试一个失败子任务：重置子任务与生产任务为 queued。
     *
     * @param taskId 子任务 ID
     * @return 重置后的子任务
     */
    RunTaskVo retry(long taskId);

    /**
     * 写一条 Run 事件。
     *
     * @param runId     Run ID
     * @param taskId    相关子任务；可为空
     * @param eventType 事件类型
     * @param payload   事件载荷 JSON；可为空
     */
    void recordEvent(long runId, Long taskId, String eventType, String payload);

    /**
     * 解析节点输入：直接上游节点键到其已成功输出的 JSON；无依赖时返回 Run 冻结输入。
     *
     * @param taskId 子任务 ID
     * @return 不可变输入 JSON
     * @throws org.dromara.heron.domain.HeronBusinessException 直接上游缺少输出
     */
    String inputsJson(long taskId);

    /**
     * @param taskId 子任务 ID
     * @return 是否存在直接上游；根节点为 false
     */
    boolean hasUpstream(long taskId);

    /**
     * @param taskId 子任务 ID
     * @return 是否是图中没有下游的终结节点
     */
    boolean isTerminal(long taskId);
}
