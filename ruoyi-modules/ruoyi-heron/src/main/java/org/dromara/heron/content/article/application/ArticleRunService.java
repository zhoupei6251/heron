package org.dromara.heron.content.article.application;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticleRunProperties;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleRun;
import org.dromara.heron.domain.HeronArticleTask;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleRunMapper;
import org.dromara.heron.persistence.mapper.HeronArticleTaskMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** Run/Task 状态机、预算、lease 与阶段恢复；不实现各阶段业务算法。 */
@Service
@RequiredArgsConstructor
public class ArticleRunService {

    public static final List<String> STAGES = List.of("RESEARCH", "PLAN", "DRAFT", "VERIFY", "VISUAL", "REVIEW", "ASSEMBLE");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HeronArticleRunMapper runs;
    private final HeronArticleTaskMapper tasks;
    private final HeronArticleProjectMapper projects;
    private final ArticleRunProperties budget;

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleRun create(long projectId, String triggerType, String inputHash, long actor) {
        HeronArticleProject project = projects.selectById(projectId);
        if (project == null) throw new HeronBusinessException(404, "article_project_not_found", "图文项目不存在");
        if (inputHash == null || !inputHash.matches("[0-9a-f]{64}")) {
            throw new HeronBusinessException(400, "article_run_input_hash", "Run 输入摘要必须是 64 位小写 SHA-256");
        }
        String trigger = triggerType == null ? "MANUAL" : triggerType.strip().toUpperCase();
        if (!List.of("MANUAL", "SCHEDULED", "RETRY", "REPAIR").contains(trigger)) {
            throw new HeronBusinessException(400, "article_run_trigger", "触发类型不合法");
        }
        List<HeronArticleRun> existing = runs.selectList(QueryBuilder.lambda(HeronArticleRun.class)
            .eq(HeronArticleRun::getProjectId, projectId).orderByDesc(HeronArticleRun::getRunNo).last("LIMIT 1").build());
        int runNo = existing.isEmpty() ? 1 : existing.getFirst().getRunNo() + 1;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticleRun run = new HeronArticleRun();
        run.setId(IdUtil.getSnowflakeNextId());
        run.setProjectId(projectId);
        run.setRunNo(runNo);
        run.setTriggerType(trigger);
        run.setInputHash(inputHash);
        run.setStatus("CREATED");
        run.setBudgetJson(budgetJson());
        run.setStrategyVersion("article-v2");
        run.setCurrentStage("RESEARCH");
        run.setCreateBy(actor);
        run.setUpdateBy(actor);
        run.setCreateTime(now);
        run.setUpdateTime(now);
        runs.insert(run);
        for (String stage : STAGES) {
            HeronArticleTask task = new HeronArticleTask();
            task.setId(IdUtil.getSnowflakeNextId());
            task.setRunId(run.getId());
            task.setProjectId(projectId);
            task.setStage(stage);
            task.setInputHash(DigestUtil.sha256Hex(inputHash + "|" + stage));
            task.setAttempt(0);
            task.setStatus("PENDING");
            task.setCreateBy(actor);
            task.setUpdateBy(actor);
            task.setCreateTime(now);
            task.setUpdateTime(now);
            tasks.insert(task);
        }
        project.setStatus("RUNNING");
        project.setRevision(project.getRevision() == null ? 1 : project.getRevision() + 1);
        project.setUpdateBy(actor);
        project.setUpdateTime(now);
        projects.updateById(project);
        return run;
    }

    public RunView view(long runId, long actor, boolean admin) {
        HeronArticleRun run = requireRun(runId);
        HeronArticleProject project = projects.selectById(run.getProjectId());
        if (project == null || (!admin && project.getCreateBy() != null && project.getCreateBy() != actor)) {
            throw new HeronBusinessException(404, "article_run_not_found", "Run 不存在");
        }
        List<HeronArticleTask> taskRows = tasks.selectList(QueryBuilder.lambda(HeronArticleTask.class)
            .eq(HeronArticleTask::getRunId, runId).orderByAsc(HeronArticleTask::getCreateTime).build());
        return new RunView(run, project, taskRows);
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleTask lease(long runId, long taskId, String owner, int seconds, long actor) {
        HeronArticleTask task = requireTask(runId, taskId);
        if (!List.of("PENDING", "FAILED_RETRYABLE").contains(task.getStatus())) {
            throw new HeronBusinessException(409, "article_task_not_leaseable", "任务当前状态不可领取");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int affected = tasks.lambda()
            .set(HeronArticleTask::getStatus, "RUNNING")
            .set(HeronArticleTask::getLeaseOwner, owner)
            .set(HeronArticleTask::getLeaseUntil, now.plusSeconds(Math.max(30, seconds)))
            .set(HeronArticleTask::getHeartbeatAt, now)
            .set(HeronArticleTask::getAttempt, task.getAttempt() == null ? 1 : task.getAttempt() + 1)
            .set(HeronArticleTask::getStartedAt, task.getStartedAt() == null ? now : task.getStartedAt())
            .set(HeronArticleTask::getUpdateBy, actor)
            .set(HeronArticleTask::getUpdateTime, now)
            .eq(HeronArticleTask::getId, task.getId())
            .in(HeronArticleTask::getStatus, "PENDING", "FAILED_RETRYABLE")
            .updateCount();
        if (affected != 1) {
            // 两个执行器同时读到 PENDING 时，只有一个能把任务置为 RUNNING。
            throw new HeronBusinessException(409, "article_task_lease_conflict", "任务已被其他执行器领取");
        }
        HeronArticleRun run = requireRun(runId);
        run.setStatus(statusForStage(task.getStage()));
        run.setCurrentStage(task.getStage());
        run.setStartedAt(run.getStartedAt() == null ? now : run.getStartedAt());
        run.setUpdateBy(actor);
        run.setUpdateTime(now);
        runs.updateById(run);
        return tasks.selectById(taskId);
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleTask heartbeat(long runId, long taskId, long actor) {
        HeronArticleTask task = requireTask(runId, taskId);
        if (!"RUNNING".equals(task.getStatus())) {
            throw new HeronBusinessException(409, "article_task_not_running", "任务不在运行中");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        task.setHeartbeatAt(now);
        task.setLeaseUntil(now.plusMinutes(5));
        task.setUpdateBy(actor);
        task.setUpdateTime(now);
        tasks.updateById(task);
        return task;
    }

    @Transactional(rollbackFor = Exception.class)
    public RunView completeStage(long runId, String stage, Long outputArtifactId, long actor) {
        return complete(runId, stage, outputArtifactId, actor, true);
    }

    /**
     * 历史投影专用：只为已经完成的旧内容补写阶段账本。
     *
     * <p>新执行路径禁止使用；保留它是为了旧自动槽位在灰度期仍能读取历史记录。
     */
    @Deprecated
    @Transactional(rollbackFor = Exception.class)
    public RunView completeHistoricalStage(long runId, String stage, Long outputArtifactId, long actor) {
        return complete(runId, stage, outputArtifactId, actor, false);
    }

    private RunView complete(long runId, String stage, Long outputArtifactId, long actor, boolean requireLease) {
        HeronArticleRun run = requireRun(runId);
        HeronArticleTask task = requireStageTask(runId, stage);
        if ("SUCCEEDED".equals(task.getStatus())) return view(runId, actor, true);
        if (requireLease && !"RUNNING".equals(task.getStatus())) {
            throw new HeronBusinessException(409, "article_task_not_running", "阶段任务不在运行中，不能直接完成");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var update = tasks.lambda()
            .set(HeronArticleTask::getStatus, "SUCCEEDED")
            .set(HeronArticleTask::getOutputArtifactId, outputArtifactId)
            .set(HeronArticleTask::getFinishedAt, now)
            .set(HeronArticleTask::getLeaseOwner, null)
            .set(HeronArticleTask::getLeaseUntil, null)
            .set(HeronArticleTask::getUpdateBy, actor)
            .set(HeronArticleTask::getUpdateTime, now)
            .eq(HeronArticleTask::getId, task.getId());
        if (requireLease) {
            update.eq(HeronArticleTask::getStatus, "RUNNING");
        }
        if (update.updateCount() != 1) {
            throw new HeronBusinessException(409, "article_task_state_changed", "阶段状态已变化，不能完成");
        }

        int index = STAGES.indexOf(stage);
        String next = index >= 0 && index < STAGES.size() - 1 ? STAGES.get(index + 1) : null;
        run.setCurrentStage(next == null ? stage : next);
        run.setStatus(next == null ? "READY" : statusForStage(next));
        run.setUpdateBy(actor);
        run.setUpdateTime(now);
        if (next == null) run.setFinishedAt(now);
        runs.updateById(run);

        HeronArticleProject project = projects.selectById(run.getProjectId());
        if (project != null) {
            project.setStatus(next == null ? "READY" : "REVIEW".equals(stage) ? "REVIEW" : "RUNNING");
            project.setRevision(project.getRevision() == null ? 1 : project.getRevision() + 1);
            project.setUpdateBy(actor);
            project.setUpdateTime(now);
            projects.updateById(project);
        }
        return view(runId, actor, true);
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleTask failStage(long runId, long taskId, String errorCode, String errorReason,
                                      boolean retryable, long actor) {
        HeronArticleTask task = requireTask(runId, taskId);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        task.setStatus(retryable ? "FAILED_RETRYABLE" : "FAILED_FINAL");
        task.setErrorCode(errorCode);
        task.setErrorReason(truncate(errorReason));
        task.setFinishedAt(now);
        task.setLeaseOwner(null);
        task.setLeaseUntil(null);
        task.setUpdateBy(actor);
        task.setUpdateTime(now);
        tasks.updateById(task);
        if (!retryable) {
            HeronArticleRun run = requireRun(runId);
            run.setStatus("FAILED");
            run.setErrorCode(errorCode);
            run.setErrorReason(truncate(errorReason));
            run.setCurrentStage(task.getStage());
            run.setFinishedAt(now);
            run.setUpdateBy(actor);
            run.setUpdateTime(now);
            runs.updateById(run);
        }
        return task;
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleTask retry(long runId, long taskId, long actor) {
        HeronArticleTask task = requireTask(runId, taskId);
        return retryTask(task, actor);
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleTask retryByTaskId(long taskId, long actor) {
        HeronArticleTask task = tasks.selectById(taskId);
        if (task == null) throw new HeronBusinessException(404, "article_task_not_found", "阶段任务不存在");
        return retryTask(task, actor);
    }

    private HeronArticleTask retryTask(HeronArticleTask task, long actor) {
        long runId = task.getRunId();
        if (!List.of("FAILED_RETRYABLE", "FAILED_FINAL").contains(task.getStatus())) {
            throw new HeronBusinessException(409, "article_task_not_retryable", "只有失败任务可以重试");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        tasks.lambda()
            .set(HeronArticleTask::getStatus, "PENDING")
            .set(HeronArticleTask::getErrorCode, null)
            .set(HeronArticleTask::getErrorReason, null)
            .set(HeronArticleTask::getLeaseOwner, null)
            .set(HeronArticleTask::getLeaseUntil, null)
            .set(HeronArticleTask::getFinishedAt, null)
            .set(HeronArticleTask::getUpdateBy, actor)
            .set(HeronArticleTask::getUpdateTime, now)
            .eq(HeronArticleTask::getId, task.getId())
            .in(HeronArticleTask::getStatus, "FAILED_RETRYABLE", "FAILED_FINAL")
            .update();
        // 重试一个阶段必须让下游重新执行；否则下游仍拿旧输出直接组装。
        int index = STAGES.indexOf(task.getStage());
        if (index >= 0 && index < STAGES.size() - 1) {
            List<String> downstream = STAGES.subList(index + 1, STAGES.size());
            tasks.lambda()
                .set(HeronArticleTask::getStatus, "PENDING")
                .set(HeronArticleTask::getOutputArtifactId, null)
                .set(HeronArticleTask::getErrorCode, null)
                .set(HeronArticleTask::getErrorReason, null)
                .set(HeronArticleTask::getLeaseOwner, null)
                .set(HeronArticleTask::getLeaseUntil, null)
                .set(HeronArticleTask::getFinishedAt, null)
                .set(HeronArticleTask::getUpdateBy, actor)
                .set(HeronArticleTask::getUpdateTime, now)
                .eq(HeronArticleTask::getRunId, runId)
                .in(HeronArticleTask::getStage, downstream)
                .update();
        }
        HeronArticleRun run = requireRun(runId);
        run.setStatus(statusForStage(task.getStage()));
        run.setCurrentStage(task.getStage());
        run.setErrorCode(null);
        run.setErrorReason(null);
        run.setFinishedAt(null);
        run.setUpdateBy(actor);
        run.setUpdateTime(now);
        runs.updateById(run);
        return tasks.selectById(task.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleRun cancel(long runId, long actor) {
        HeronArticleRun run = requireRun(runId);
        if (List.of("READY", "CANCELLED").contains(run.getStatus())) return run;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<HeronArticleTask> pending = tasks.selectList(QueryBuilder.lambda(HeronArticleTask.class)
            .eq(HeronArticleTask::getRunId, runId).in(HeronArticleTask::getStatus,
                List.of("PENDING", "RUNNING", "FAILED_RETRYABLE")).build());
        for (HeronArticleTask task : pending) {
            task.setStatus("CANCELLED");
            task.setUpdateBy(actor);
            task.setUpdateTime(now);
            tasks.updateById(task);
        }
        run.setStatus("CANCELLED");
        run.setFinishedAt(now);
        run.setUpdateBy(actor);
        run.setUpdateTime(now);
        runs.updateById(run);
        return run;
    }

    private HeronArticleTask requireStageTask(long runId, String stage) {
        HeronArticleTask task = tasks.selectOne(QueryBuilder.lambda(HeronArticleTask.class)
            .eq(HeronArticleTask::getRunId, runId).eq(HeronArticleTask::getStage, stage).build());
        if (task == null) throw new HeronBusinessException(404, "article_task_not_found", "阶段任务不存在");
        return task;
    }

    private HeronArticleTask requireTask(long runId, long taskId) {
        HeronArticleTask task = tasks.selectById(taskId);
        if (task == null || task.getRunId() != runId) {
            throw new HeronBusinessException(404, "article_task_not_found", "阶段任务不存在");
        }
        return task;
    }

    private HeronArticleRun requireRun(long runId) {
        HeronArticleRun run = runs.selectById(runId);
        if (run == null) throw new HeronBusinessException(404, "article_run_not_found", "Run 不存在");
        return run;
    }

    private static String statusForStage(String stage) {
        return switch (stage) {
            case "RESEARCH" -> "RESEARCHING";
            case "PLAN" -> "PLANNING";
            case "DRAFT" -> "DRAFTING";
            case "VERIFY" -> "VERIFYING";
            case "VISUAL" -> "VISUALIZING";
            case "REVIEW" -> "REVIEWING";
            case "ASSEMBLE" -> "ASSEMBLING";
            default -> "CREATED";
        };
    }

    private String budgetJson() {
        ObjectNode node = JSON.createObjectNode();
        node.put("maxModelCalls", budget.getMaxModelCalls());
        node.put("maxRepairRounds", budget.getMaxRepairRounds());
        node.put("maxImageGenerations", budget.getMaxImageGenerations());
        node.put("deadlineMinutes", budget.getDeadlineMinutes());
        return node.toString();
    }

    private static String truncate(String value) {
        if (value == null) return null;
        return value.length() <= 2000 ? value : value.substring(0, 2000);
    }

    public record RunView(HeronArticleRun run, HeronArticleProject project, List<HeronArticleTask> tasks) {
    }
}
