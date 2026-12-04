package org.dromara.heron.content.article.application;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleRun;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleRunMapper;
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

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleProject create(String title, String accountId, Long topicId, String angle,
                                      Long legacyWorkId, long actor) {
        if (title == null || title.isBlank() || title.length() > 300) {
            throw new HeronBusinessException(400, "article_project_title", "项目标题不能为空且不超过 300 字");
        }
        if (accountId == null || !accountId.matches("[a-z][a-z0-9-]{0,63}")) {
            throw new HeronBusinessException(400, "article_project_account", "账号别名不合法");
        }
        String angleHash = angle == null || angle.isBlank() ? null : DigestUtil.sha256Hex(angle.strip());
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
        HeronArticleProject project = projects.selectById(projectId);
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
        HeronArticleProject project = projects.selectById(projectId);
        if (project == null) throw new HeronBusinessException(404, "article_project_not_found", "图文项目不存在");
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
