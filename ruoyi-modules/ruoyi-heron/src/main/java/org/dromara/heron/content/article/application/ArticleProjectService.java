package org.dromara.heron.content.article.application;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.content.topic.TopicNormalizer;
import org.dromara.heron.content.topic.TopicReservationService;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleRun;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleRunMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** 图文项目身份与最新版本指针；不处理段落和图片细节。 */
@Service
@RequiredArgsConstructor
public class ArticleProjectService {

    private final HeronArticleProjectMapper projects;
    private final HeronArticleRunMapper runs;
    private final HeronArticleVersionMapper versions;
    private final TopicReservationService reservations;

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleProject create(String title, String accountId, Long topicId, String angle,
                                      Long legacyWorkId, long actor) {
        return create(title, accountId, topicId, angle, legacyWorkId, null, actor);
    }

    /**
     * 项目创建与认领消费同一事务：认领失败或过期时项目必须回滚，不能留下“有项目没认领”的脏数据。
     */
    @Transactional(rollbackFor = Exception.class)
    public HeronArticleProject create(String title, String accountId, Long topicId, String angle,
                                      Long legacyWorkId, Long reservationId, long actor) {
        if (title == null || title.isBlank() || title.length() > 300) {
            throw new HeronBusinessException(400, "article_project_title", "项目标题不能为空且不超过 300 字");
        }
        if (accountId == null || !accountId.matches("[a-z][a-z0-9-]{0,63}")) {
            throw new HeronBusinessException(400, "article_project_account", "账号别名不合法");
        }
        String angleHash = angle == null || angle.isBlank() ? null : TopicNormalizer.angleHash(angle);
        HeronArticleProject project = new HeronArticleProject();
        project.setId(IdUtil.getSnowflakeNextId());
        project.setLine("ARTICLE");
        project.setTopicId(topicId);
        project.setAccountId(accountId);
        project.setAngleHash(angleHash);
        project.setTitle(title.strip());
        project.setStatus("DRAFT");
        project.setLegacyWorkId(legacyWorkId);
        project.setProjectConfig("{}");
        project.setRevision(0L);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        project.setCreateBy(actor);
        project.setUpdateBy(actor);
        project.setCreateTime(now);
        project.setUpdateTime(now);
        projects.insert(project);
        if (reservationId != null) {
            var reservation = reservations.consume(reservationId, project.getId(), topicId, actor);
            // 项目必须持久化与认领完全一致的 Topic 身份，后续 Run 才能回溯到不可变快照/决策。
            project.setTopicSnapshotId(reservation.getSnapshotId());
            project.setTopicDecisionId(reservation.getDecisionId());
            project.setTopicReservationId(reservation.getId());
            project.setUpdateBy(actor);
            project.setUpdateTime(now);
            projects.updateById(project);
        }
        return project;
    }

    public PageResult<HeronArticleProject> page(PageQuery pageQuery, String status, long actor, boolean admin) {
        var query = QueryBuilder.lambda(HeronArticleProject.class);
        if (!admin) query.eq(HeronArticleProject::getCreateBy, actor);
        if (status != null && !status.isBlank()) query.eq(HeronArticleProject::getStatus, status.strip().toUpperCase());
        var page = projects.selectPage(pageQuery.build(),
            query.orderByDesc(HeronArticleProject::getUpdateTime).build());
        return PageResult.build(page.getRecords(), page.getTotal());
    }

    public HeronArticleProject get(long projectId, long actor, boolean admin) {
        return requireVisible(projects.selectById(projectId), actor, admin);
    }

    /**
     * 启动 Run 前锁住项目行：状态检查与 RUNNING 写入之间不能留给并发请求插队。
     *
     * <p>普通 {@link #get} 是快照读，两个请求可以同时看到 DRAFT；这里的 {@code FOR UPDATE}
     * 让第二个请求等到第一个提交后再读，才会看到 RUNNING 并返回 409。权限在拿到锁后复核，
     * 不能因为换了读取方式绕过原有访问控制。
     */
    @Transactional(rollbackFor = Exception.class)
    public HeronArticleProject lockForRun(long projectId, long actor, boolean admin) {
        return requireVisible(projects.lockById(projectId), actor, admin);
    }

    private static HeronArticleProject requireVisible(HeronArticleProject project, long actor, boolean admin) {
        if (project == null || (!admin && project.getCreateBy() != null && project.getCreateBy() != actor)) {
            throw new HeronBusinessException(404, "article_project_not_found", "图文项目不存在");
        }
        return project;
    }

    public List<HeronArticleRun> runs(long projectId, long actor, boolean admin) {
        get(projectId, actor, admin);
        return runs.selectList(QueryBuilder.lambda(HeronArticleRun.class)
            .eq(HeronArticleRun::getProjectId, projectId)
            .orderByDesc(HeronArticleRun::getRunNo).build());
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleProject attachVersion(long projectId, long versionId, long actor) {
        // 项目行锁 + versionNo 单调：两个 V3 Run 并发收口时，旧 Run 不能把最新指针回退。
        HeronArticleProject project = projects.lockById(projectId);
        if (project == null) throw new HeronBusinessException(404, "article_project_not_found", "图文项目不存在");
        HeronArticleVersion next = versions.selectById(versionId);
        if (next == null) throw new HeronBusinessException(404, "article_version_not_found", "图文版本不存在");
        HeronArticleVersion current = project.getLatestVersionId() == null
            ? null : versions.selectById(project.getLatestVersionId());
        if (current != null && next.getVersionNo() != null && current.getVersionNo() != null
            && next.getVersionNo() < current.getVersionNo()) {
            return project;
        }
        project.setLatestVersionId(versionId);
        project.setStatus("REVIEW");
        project.setRevision(project.getRevision() == null ? 1 : project.getRevision() + 1);
        project.setUpdateBy(actor);
        project.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
        projects.updateById(project);
        return project;
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleProject setStatus(long projectId, String status, long actor) {
        HeronArticleProject project = projects.selectById(projectId);
        if (project == null) throw new HeronBusinessException(404, "article_project_not_found", "图文项目不存在");
        project.setStatus(status);
        project.setRevision(project.getRevision() == null ? 1 : project.getRevision() + 1);
        project.setUpdateBy(actor);
        project.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
        projects.updateById(project);
        return project;
    }
}
