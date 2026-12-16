package org.dromara.heron.article.pipeline;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.IProductionDomain;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.bo.ProductionSubmitBo;
import org.dromara.heron.domain.vo.ProductionReservationVo;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 图文的固定业务接缝。
 *
 * <p>图文不走通用提交入口：版本、证据、Claim、视觉和审稿由
 * {@code bundle.assemble} 在一个事务里落库，因此这里只负责三件事：
 * 锁定项目对象、校验最终版本的归属、释放项目锁。把提交入口保留为显式拒绝，
 * 避免有人从通用 {@code ProductionService} 绕过输入冻结与质量硬门。
 */
@Slf4j
@Service("articleProductionDomain")
@RequiredArgsConstructor
public class ArticleProductionDomain implements IProductionDomain {

    private final HeronArticleProjectMapper projects;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockObject(long projectId) {
        HeronArticleProject project = projects.lockById(projectId);
        if (project == null) {
            throw new HeronBusinessException(404, "article_project_missing", "图文项目不存在：" + projectId);
        }
    }

    @Override
    public ProductionReservationVo reserve(ProductionSubmitBo command, long actorId, long taskId) {
        // 输入在 ArticleLaunchService 创建任务时冻结；通用提交不掌握 source/provider 契约。
        throw new HeronBusinessException(409, "article_dedicated_submit_required",
            "图文只能通过 ArticleProjectController 的 production-runs 入口启动");
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void complete(HeronProductionTask task, ProductionResultVo result) {
        HeronArticleProject project = projects.selectById(task.getBizId());
        if (project == null || project.getLatestVersionId() == null
            || !project.getLatestVersionId().equals(task.getVersionId())) {
            throw new HeronBusinessException(409, "article_completion_conflict",
                "图文项目的最新版本与执行任务不一致");
        }
        // 重试复用已冻结版本时不会再次调用 attachVersion，仍须释放重试对项目的占用。
        if ("RUNNING".equals(project.getStatus())) {
            project.setStatus("REVIEW");
            project.setRevision(project.getRevision() == null ? 1 : project.getRevision() + 1);
            project.setUpdateBy(task.getActorId());
            project.setUpdateTime(java.time.LocalDateTime.now(java.time.ZoneOffset.UTC));
            if (projects.updateById(project) != 1) {
                throw new HeronBusinessException(409, "article_completion_conflict", "图文项目状态已变化");
            }
        }
        log.info("图文执行完成 projectId={} taskId={} versionId={}",
            project.getId(), task.getId(), task.getVersionId());
    }

    @Override
    public void release(HeronProductionTask task) {
        // 失败/取消只释放 RUNNING 的项目，保留已冻结稿件的 REVIEW 状态。
        if ("failed".equals(task.getStatus()) || "cancelled".equals(task.getStatus())) {
            projects.lambda()
                .set(HeronArticleProject::getStatus, "FAILED")
                .set(HeronArticleProject::getUpdateBy, task.getActorId())
                .set(HeronArticleProject::getUpdateTime, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC))
                .eq(HeronArticleProject::getId, task.getBizId())
                .eq(HeronArticleProject::getStatus, "RUNNING")
                .update();
        }
        log.debug("图文释放执行锁 taskId={} projectId={}", task.getId(), task.getBizId());
    }
}
