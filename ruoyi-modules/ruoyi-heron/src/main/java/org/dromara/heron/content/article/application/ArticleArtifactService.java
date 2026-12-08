package org.dromara.heron.content.article.application;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleArtifactMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 图文产物存储：内容寻址写入本地对象目录，MySQL 只保存元数据。
 *
 * <p>单机部署默认使用 {@code data/article-v2}；后续接 OSS 只需要替换本类写入端，
 * 上层仍按 artifactId、sha256 和 objectKey 读取。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleArtifactService {

    private static final Path ROOT = Path.of("data", "article-v2");
    private final HeronArticleArtifactMapper artifacts;

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleArtifact store(long projectId, Long runId, Long taskId, Long versionId,
                                      String kind, byte[] bytes, String contentType, String metadataJson, long actor) {
        if (bytes == null || bytes.length == 0) {
            throw new HeronBusinessException(400, "article_artifact_empty", "产物不能为空");
        }
        if (kind == null || !kind.matches("[A-Z][A-Z_]{1,47}")) {
            throw new HeronBusinessException(400, "article_artifact_kind", "产物类型不合法");
        }
        String sha = DigestUtil.sha256Hex(bytes);
        String objectKey = "projects/" + projectId + "/" + kind.toLowerCase() + "/" + sha + ".json";
        Path target = ROOT.resolve(objectKey);
        try {
            Files.createDirectories(target.getParent());
            if (!Files.exists(target)) Files.write(target, bytes);
        } catch (IOException e) {
            throw new HeronBusinessException(503, "article_artifact_store_failed", "产物写入失败: " + e.getClass().getSimpleName());
        }
        HeronArticleArtifact existing = artifacts.selectOne(QueryBuilder.lambda(HeronArticleArtifact.class)
            .eq(HeronArticleArtifact::getBucket, "local").eq(HeronArticleArtifact::getObjectKey, objectKey).build());
        if (existing != null) return existing;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticleArtifact artifact = new HeronArticleArtifact();
        artifact.setId(IdUtil.getSnowflakeNextId());
        artifact.setProjectId(projectId);
        artifact.setRunId(runId);
        artifact.setTaskId(taskId);
        artifact.setVersionId(versionId);
        artifact.setKind(kind);
        artifact.setBucket("local");
        artifact.setObjectKey(objectKey);
        artifact.setSha256(sha);
        artifact.setBytes((long) bytes.length);
        artifact.setContentType(contentType == null ? "application/json" : contentType);
        artifact.setMetadataJson(metadataJson);
        artifact.setStatus("AVAILABLE");
        artifact.setCreateBy(actor);
        artifact.setUpdateBy(actor);
        artifact.setCreateTime(now);
        artifact.setUpdateTime(now);
        artifacts.insert(artifact);
        return artifact;
    }

    public HeronArticleArtifact storeText(long projectId, Long runId, Long taskId, Long versionId,
                                          String kind, String text, String metadataJson, long actor) {
        return store(projectId, runId, taskId, versionId, kind,
            text.getBytes(StandardCharsets.UTF_8), "application/json", metadataJson, actor);
    }

    public byte[] read(long artifactId) {
        HeronArticleArtifact artifact = artifacts.selectById(artifactId);
        if (artifact == null || !"AVAILABLE".equals(artifact.getStatus())) {
            throw new HeronBusinessException(404, "article_artifact_not_found", "产物不存在或已过期");
        }
        try {
            Path path = ROOT.resolve(artifact.getObjectKey()).normalize();
            if (!path.startsWith(ROOT.normalize())) {
                throw new HeronBusinessException(400, "article_artifact_path", "产物路径不合法");
            }
            return Files.readAllBytes(path);
        } catch (IOException e) {
            throw new HeronBusinessException(404, "article_artifact_missing", "产物文件缺失");
        }
    }

    public HeronArticleArtifact get(long artifactId) {
        HeronArticleArtifact artifact = artifacts.selectById(artifactId);
        if (artifact == null) throw new HeronBusinessException(404, "article_artifact_not_found", "产物不存在");
        return artifact;
    }

    /** 按版本和产物类型取最新一份；冻结重试恢复已有版本时用来找 RENDER 包。 */
    public HeronArticleArtifact latest(long versionId, String kind) {
        return artifacts.selectOne(QueryBuilder.lambda(HeronArticleArtifact.class)
            .eq(HeronArticleArtifact::getVersionId, versionId)
            .eq(HeronArticleArtifact::getKind, kind)
            .eq(HeronArticleArtifact::getStatus, "AVAILABLE")
            .orderByDesc(HeronArticleArtifact::getId)
            .last("LIMIT 1").build());
    }
}
