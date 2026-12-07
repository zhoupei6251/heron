package org.dromara.heron.content.article.application;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.content.article.v2.ArticleDocument;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronArticleWork;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronArticleWorkMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 不可变版本与人工修订；任何改稿都生成新版本并保留 previousVersionId。 */
@Service
@RequiredArgsConstructor
public class ArticleVersionService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_DRAFT_BYTES = 64 * 1024;
    private final HeronArticleVersionMapper versions;
    private final HeronArticleWorkMapper works;
    private final HeronArticleProjectMapper projects;

    public HeronArticleVersion get(long versionId) {
        HeronArticleVersion version = versions.selectById(versionId);
        if (version == null) throw new HeronBusinessException(404, "article_version_not_found", "稿件版本不存在");
        return version;
    }

    public List<HeronArticleVersion> list(long projectId) {
        return versions.selectList(QueryBuilder.lambda(HeronArticleVersion.class)
            .eq(HeronArticleVersion::getProjectId, projectId)
            .orderByDesc(HeronArticleVersion::getVersionNo).build());
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleVersion revise(long versionId, JsonNode article, String reason, long actor) {
        if (article == null || !article.isObject()) {
            throw new HeronBusinessException(400, "article_revision_invalid", "修订稿必须是 JSON 对象");
        }
        HeronArticleVersion base = get(versionId);
        HeronArticleWork work = works.lockById(base.getWorkId());
        if (work == null) throw new HeronBusinessException(404, "article_work_not_found", "工作单不存在");
        if (!Objects.equals(work.getLatestVersionId(), versionId)) {
            throw new HeronBusinessException(409, "article_revision_conflict", "只能基于最新版本修订");
        }
        String snapshot = article.toString();
        byte[] bytes = snapshot.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_DRAFT_BYTES) {
            throw new HeronBusinessException(413, "article_revision_too_large", "修订稿不得超过 64 KiB");
        }
        int versionNo = base.getVersionNo() + 1;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticleVersion version = new HeronArticleVersion();
        version.setId(IdUtil.getSnowflakeNextId());
        version.setWorkId(base.getWorkId());
        version.setVersionNo(versionNo);
        version.setContentSnapshot(snapshot);
        version.setContentSha256(DigestUtil.sha256Hex(bytes));
        version.setAuthorIdentity("user:" + actor);
        version.setReviewStatus("pending");
        version.setProjectId(base.getProjectId());
        version.setPlanArtifactId(base.getPlanArtifactId());
        version.setDocumentArtifactId(null);
        version.setPreviousVersionId(versionId);
        version.setVoiceProfileVersion(base.getVoiceProfileVersion());
        version.setCreateBy(actor);
        version.setUpdateBy(actor);
        version.setCreateTime(now);
        version.setUpdateTime(now);
        versions.insert(version);

        HeronArticleWork patch = new HeronArticleWork();
        patch.setId(work.getId());
        patch.setLatestVersionId(version.getId());
        patch.setUpdateBy(actor);
        patch.setUpdateTime(now);
        works.updateById(patch);
        if (base.getProjectId() != null) {
            HeronArticleProject project = projects.selectById(base.getProjectId());
            if (project != null) {
                project.setLatestVersionId(version.getId());
                project.setStatus("REVIEW");
                project.setRevision(project.getRevision() == null ? 1 : project.getRevision() + 1);
                project.setUpdateBy(actor);
                project.setUpdateTime(now);
                projects.updateById(project);
            }
        }
        return version;
    }

    public VersionDiff diff(long leftVersionId, long rightVersionId) {
        HeronArticleVersion left = get(leftVersionId);
        HeronArticleVersion right = get(rightVersionId);
        ArticleDocument leftDoc = ArticleDocument.fromLegacy(JSON.readTree(left.getContentSnapshot()));
        ArticleDocument rightDoc = ArticleDocument.fromLegacy(JSON.readTree(right.getContentSnapshot()));
        Map<String, ArticleDocument.ArticleBlock> leftBlocks = new LinkedHashMap<>();
        leftDoc.blocks().forEach(block -> leftBlocks.put(block.blockId(), block));
        Map<String, ArticleDocument.ArticleBlock> rightBlocks = new LinkedHashMap<>();
        rightDoc.blocks().forEach(block -> rightBlocks.put(block.blockId(), block));
        List<BlockChange> changes = new ArrayList<>();
        for (var entry : leftBlocks.entrySet()) {
            ArticleDocument.ArticleBlock other = rightBlocks.get(entry.getKey());
            if (other == null) {
                changes.add(new BlockChange(entry.getKey(), "REMOVED", entry.getValue().text(), ""));
            } else if (!entry.getValue().text().equals(other.text())) {
                changes.add(new BlockChange(entry.getKey(), "CHANGED", entry.getValue().text(), other.text()));
            }
        }
        for (var entry : rightBlocks.entrySet()) {
            if (!leftBlocks.containsKey(entry.getKey())) {
                changes.add(new BlockChange(entry.getKey(), "ADDED", "", entry.getValue().text()));
            }
        }
        return new VersionDiff(leftVersionId, rightVersionId, left.getContentSha256(), right.getContentSha256(),
            leftDoc.title(), rightDoc.title(), changes);
    }

    public record BlockChange(String blockId, String type, String before, String after) {
    }

    public record VersionDiff(long leftVersionId, long rightVersionId, String leftSha256, String rightSha256,
                              String leftTitle, String rightTitle, List<BlockChange> changes) {
    }
}
