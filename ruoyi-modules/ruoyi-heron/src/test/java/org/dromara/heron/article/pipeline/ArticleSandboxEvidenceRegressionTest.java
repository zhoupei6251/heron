package org.dromara.heron.article.pipeline;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import cn.hutool.crypto.digest.DigestUtil;
import java.nio.charset.StandardCharsets;
import org.dromara.heron.article.workbench.ArticleArtifactService;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 手工 Run 沙箱来源证据回归：只能登记本项目冻结并校验通过的取证产物，不能靠请求里填 sourceId 放行。
 */
@DisplayName("图文沙箱来源证据：手工 Run 只用冻结取证产物")
class ArticleSandboxEvidenceRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static HeronArticleArtifact artifact(long id, long projectId, String kind, String sha) {
        HeronArticleArtifact artifact = new HeronArticleArtifact();
        artifact.setId(id);
        artifact.setProjectId(projectId);
        artifact.setKind(kind);
        artifact.setSha256(sha);
        artifact.setStatus("AVAILABLE");
        return artifact;
    }

    private static ArticleStageFreeze freeze(ArticleArtifactService artifacts) {
        return new ArticleStageFreeze(null, null, artifacts, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null);
    }

    @Test
    @DisplayName("手工 Run 以冻结取证 RAW_SOURCE 产物 ID 作为来源，忽略请求里随意填的数字")
    void manualRunUsesVerifiedFrozenArtifactIdAsSource() {
        ArticleArtifactService artifacts = mock(ArticleArtifactService.class);
        byte[] raw = "<article>正文</article>".getBytes(StandardCharsets.UTF_8);
        String sha = DigestUtil.sha256Hex(raw);
        when(artifacts.get(101L)).thenReturn(artifact(101L, 2L, "RAW_SOURCE", sha));
        when(artifacts.read(101L)).thenReturn(raw);
        HeronArticleProject project = new HeronArticleProject();
        project.setId(2L);
        project.setTopicId(null);
        project.setTopicReservationId(null);
        String input = "{\"url\":\"https://example.com/a\",\"sourceId\":999}";
        ProductionRunVo run = new ProductionRunVo(9L, ProductionBizType.article_line, 2L, 0L, 1, "token", input);
        JsonNode research = JSON.readTree("{\"sourceType\":\"news\",\"sourceUrl\":\"https://example.com/a\","
            + "\"sourceSha256\":\"content-hash\",\"sourceArtifactId\":101}");

        String evidence = freeze(artifacts).sandboxSourceEvidence(run, project, research);

        assertTrue(evidence != null && evidence.contains("\"sourceId\":101")
            && evidence.contains("\"sourceKind\":\"manual_frozen_artifact\"")
            && evidence.contains("https://example.com/a"), "证据：" + evidence);
    }

    @Test
    @DisplayName("请求 URL 与冻结取证地址不一致时不登记来源")
    void mismatchUrlDoesNotRegisterEvidence() {
        ArticleArtifactService artifacts = mock(ArticleArtifactService.class);
        HeronArticleProject project = new HeronArticleProject();
        project.setId(2L);
        ProductionRunVo run = new ProductionRunVo(9L, ProductionBizType.article_line, 2L, 0L, 1, "token",
            "{\"url\":\"https://evil.example/x\",\"sourceId\":101}");
        JsonNode research = JSON.readTree("{\"sourceType\":\"news\",\"sourceUrl\":\"https://example.com/a\","
            + "\"sourceSha256\":\"content-hash\",\"sourceArtifactId\":101}");

        assertNull(freeze(artifacts).sandboxSourceEvidence(run, project, research));
    }

    @Test
    @DisplayName("冻结取证产物字节被篡改时不登记来源")
    void tamperedArtifactDoesNotRegisterEvidence() {
        ArticleArtifactService artifacts = mock(ArticleArtifactService.class);
        when(artifacts.get(101L)).thenReturn(artifact(101L, 2L, "RAW_SOURCE", "a".repeat(64)));
        when(artifacts.read(101L)).thenReturn("tampered".getBytes(StandardCharsets.UTF_8));
        HeronArticleProject project = new HeronArticleProject();
        project.setId(2L);
        ProductionRunVo run = new ProductionRunVo(9L, ProductionBizType.article_line, 2L, 0L, 1, "token",
            "{\"url\":\"https://example.com/a\",\"sourceId\":101}");
        JsonNode research = JSON.readTree("{\"sourceType\":\"news\",\"sourceUrl\":\"https://example.com/a\","
            + "\"sourceSha256\":\"content-hash\",\"sourceArtifactId\":101}");

        assertNull(freeze(artifacts).sandboxSourceEvidence(run, project, research));
    }
}
