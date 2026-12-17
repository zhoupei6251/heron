package org.dromara.heron.kernel.run;

import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

/**
 * 图文项目访问解析：图文项目用创建人作为归属人，权限前缀固定为 {@code heron:articleProject:*}。
 */
@Component
@RequiredArgsConstructor
public class ArticleRunProjectAccessResolver implements RunProjectAccessResolver {

    private final HeronArticleProjectMapper projects;
    private final HeronAccessService access;
    private final HeronProductionTaskMapper runs;

    @Override
    public boolean supports(ProductionBizType type) {
        return type == ProductionBizType.article_line;
    }

    @Override
    public void require(long projectId, String permission) {
        authorize(projects.selectById(projectId), permission);
    }

    @Override
    public void requireForRetry(HeronProductionTask run, String permission) {
        HeronArticleProject project = projects.lockById(run.getProjectId());
        authorize(project, permission);
        // 与新建共用项目行锁。READ_COMMITTED 下锁后读取最新 Run，避免用等待锁之前的旧快照。
        HeronProductionTask latest = runs.selectOne(QueryBuilder.lambda(HeronProductionTask.class)
            .eq(HeronProductionTask::getProjectType, "ARTICLE")
            .eq(HeronProductionTask::getProjectId, project.getId())
            .orderByDesc(HeronProductionTask::getCreateTime, HeronProductionTask::getId)
            .last("LIMIT 1").build());
        if (latest == null || !run.getId().equals(latest.getId()) || !project.getId().equals(latest.getBizId())
            || !versionMatches(project, latest)) {
            throw new HeronBusinessException(409, "article_retry_superseded", "项目已有其他执行或新版本，请查看最新记录");
        }
        if (!("failed".equals(latest.getStatus()) || "cancelled".equals(latest.getStatus()))
            || "external_outcome_unknown".equals(latest.getErrorCode())) {
            throw new HeronBusinessException(409, "run_task_run_not_retryable", "执行尚未结束或外部结果未知，不能重试");
        }
        project.setStatus("RUNNING");
        project.setRevision(project.getRevision() == null ? 1 : project.getRevision() + 1);
        project.setUpdateBy(access.requireActor());
        project.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
        if (projects.updateById(project) != 1) {
            throw new HeronBusinessException(409, "article_retry_conflict", "项目状态已变化，不能重试");
        }
    }

    private boolean versionMatches(HeronArticleProject project, HeronProductionTask run) {
        // 冻结前 versionId 是 Run ID 占位。旧失败可能遗留 RUNNING，只有最新 Run 已终结才允许接管。
        boolean frozen = run.getVersionId() != null && !Objects.equals(run.getId(), run.getVersionId());
        if (frozen && !run.getVersionId().equals(project.getLatestVersionId())) {
            return false;
        }
        return "FAILED".equals(project.getStatus()) || "RUNNING".equals(project.getStatus())
            || (frozen && "REVIEW".equals(project.getStatus()));
    }

    private void authorize(HeronArticleProject project, String permission) {
        if (project == null) {
            throw new HeronAccessException();
        }
        access.requireObject(project.getCreateBy(), ProductionBizType.article_line, permission);
    }
}
