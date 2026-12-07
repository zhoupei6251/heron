package org.dromara.heron.content.article.application;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.content.article.v2.ArticleDocument;
import org.dromara.heron.content.article.v2.ArticlePlan;
import org.dromara.heron.content.article.v2.ArticleV2Compiler;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleRun;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 自动图文槽位落 V2 账本：项目、Run、阶段、产物、证据、视觉与审稿一次写齐。
 *
 * <p>这里只做投影，不重新生成内容；V2 门禁已经在写稿阶段通过，任何一步写失败都让本次槽位失败，
 * 避免出现“稿子发了但工作台没有项目”的半套数据。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleV2ProjectionService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ArticleProjectService projects;
    private final ArticleRunService runs;
    private final ArticleEvidenceService evidence;
    private final ArticleVisualService visuals;
    private final ArticleReviewService reviews;
    private final ArticleArtifactService artifacts;
    private final ArticleVoiceService voices;
    private final HeronArticleVersionMapper versions;

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleProject project(long workId, long versionId, String accountId, String title,
                                       ArticleDocument document, JsonNode legacyPlan,
                                       ArticleV2Compiler.Compiled compiled, boolean editorialPass, long actor) {
        if (document == null || compiled == null) {
            throw new HeronBusinessException(409, "article_v2_projection", "缺少 V2 文档或编译结果");
        }
        String projectTitle = title == null ? "" : title.strip();
        if (projectTitle.length() > 300) projectTitle = projectTitle.substring(0, 300);
        HeronArticleProject project = projects.create(projectTitle, accountId, null, null, workId, actor);
        ArticlePlan plan = ArticlePlan.fromLegacy(legacyPlan);
        HeronArticleArtifact planArtifact = artifacts.storeText(project.getId(), null, null, versionId,
            "PLAN", plan.toJson().toString(), "{\"schema\":\"" + ArticlePlan.SCHEMA + "\"}", actor);
        HeronArticleArtifact documentArtifact = artifacts.storeText(project.getId(), null, null, versionId,
            "DOCUMENT", document.canonicalJson(), "{\"schema\":\"" + ArticleDocument.SCHEMA + "\"}", actor);

        HeronArticleVersion version = versions.selectById(versionId);
        if (version == null) throw new HeronBusinessException(404, "article_version_not_found", "稿件版本不存在");
        version.setProjectId(project.getId());
        version.setPlanArtifactId(planArtifact.getId());
        version.setDocumentArtifactId(documentArtifact.getId());
        var activeVoice = voices.active(accountId);
        version.setVoiceProfileVersion(activeVoice == null ? null : activeVoice.getVersion());
        version.setAccountProfileVersion(blankToNull(plan.accountProfileVersion()));
        version.setAccountProfileHash(blankToNull(plan.accountProfileHash()));
        version.setUpdateBy(actor);
        version.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
        versions.updateById(version);

        HeronArticleRun run = runs.create(project.getId(), "SCHEDULED",
            DigestUtil.sha256Hex(document.canonicalJson().getBytes(StandardCharsets.UTF_8)), actor);
        // 历史投影：内容在写稿阶段已经完成，这里只补账本，不能伪装成真实阶段执行。
        log.warn("使用历史投影补写图文阶段 projectId={} versionId={}；新路径应改用 article_v3", project.getId(), versionId);
        for (String stage : ArticleRunService.STAGES) {
            runs.completeHistoricalStage(run.getId(), stage, null, actor);
        }
        evidence.record(project.getId(), versionId, actor, compiled);
        visuals.plan(project.getId(), versionId, document, plan, compiled.ledger(), actor);
        reviews.submitSystemReview(versionId, "FACT", "system:deterministic-v2", "PASS",
            JSON.createObjectNode().put("source", "article-v2").set("gate", compiled.qualitySummary()), version.getContentSha256(), actor);
        reviews.submitSystemReview(versionId, "EDITORIAL", "system:model-editorial",
            editorialPass ? "PASS" : "CHANGES_REQUESTED",
            JSON.createObjectNode().put("source", "article-auto-content").put("editorialPass", editorialPass),
            version.getContentSha256(), actor);
        projects.attachVersion(project.getId(), versionId, actor);
        log.info("图文 V2 投影完成 projectId={} runId={} versionId={}", project.getId(), run.getId(), versionId);
        return project;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
