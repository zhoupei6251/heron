package org.dromara.heron.article.workbench;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronArticleVisual;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVisualMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ArticlePublishAdmissionServiceTest {

    private static final String SNAPSHOT = "{\"title\":\"标题\"}";

    @Test
    void automaticChannelStaysBlockedInShadowEvenWhenQualityLooksPublishable() {
        Fixture fixture = new Fixture("SHADOW");
        fixture.quality(true, false);

        var decision = fixture.service.evaluate(10L, fixture.sha, ArticlePublishAdmissionService.Channel.AUTOMATIC);

        assertFalse(decision.eligible());
        assertFalse(ArticlePublishAdmissionService.Channel.MANUAL.equals(decision.channel()));
        assertTrue("article_publish_gate_not_enforced".equals(decision.wouldBlockReason()));
    }

    @Test
    void automaticChannelRequiresIndependentReviewInEnforce() {
        Fixture fixture = new Fixture("ENFORCE");
        fixture.quality(true, false);

        assertFalse(fixture.service.evaluate(10L, fixture.sha,
            ArticlePublishAdmissionService.Channel.AUTOMATIC).eligible());
    }

    @Test
    void manualChannelMaySubmitOnlyAfterQualityAllows() {
        Fixture fixture = new Fixture("ENFORCE");
        fixture.quality(true, true);

        assertTrue(fixture.service.evaluate(10L, fixture.sha,
            ArticlePublishAdmissionService.Channel.MANUAL).eligible());
    }

    @Test
    void changedContentOrStaleVersionIsRejectedForEveryChannel() {
        Fixture fixture = new Fixture("ENFORCE");
        fixture.quality(true, true);

        assertFalse(fixture.service.evaluate(10L, "b".repeat(64),
            ArticlePublishAdmissionService.Channel.MANUAL).eligible());

        fixture.project.setLatestVersionId(99L);
        assertFalse(fixture.service.evaluate(10L, fixture.sha,
            ArticlePublishAdmissionService.Channel.MANUAL).eligible());
    }

    @Test
    void unknownVisualRightsBlockEveryChannelUntilReplacedOrReconciled() {
        Fixture fixture = new Fixture("ENFORCE");
        fixture.quality(true, true);
        var visual = new HeronArticleVisual();
        visual.setVersionId(10L);
        visual.setSlotId("p1");
        visual.setAssetId("1");
        visual.setRightsStatus("UNKNOWN");
        when(fixture.visuals.selectList(any())).thenReturn(List.of(visual));

        var decision = fixture.service.evaluate(10L, fixture.sha,
            ArticlePublishAdmissionService.Channel.MANUAL);

        assertFalse(decision.eligible());
        assertEquals("article_publish_visual_rights_unknown", decision.wouldBlockReason());
    }

    @Test
    void licensedVisualsDoNotBlockPublish() {
        Fixture fixture = new Fixture("ENFORCE");
        fixture.quality(true, true);
        var visual = new HeronArticleVisual();
        visual.setVersionId(10L);
        visual.setSlotId("p1");
        visual.setAssetId("1");
        visual.setRightsStatus("LICENSED");
        when(fixture.visuals.selectList(any())).thenReturn(List.of(visual));

        assertTrue(fixture.service.evaluate(10L, fixture.sha,
            ArticlePublishAdmissionService.Channel.MANUAL).eligible());
    }

    @Test
    void generatedVisualsDoNotBlockManualPublish() {
        Fixture fixture = new Fixture("ENFORCE");
        fixture.quality(true, true);
        var visual = new HeronArticleVisual();
        visual.setVersionId(10L);
        visual.setSlotId("p1");
        visual.setAssetId("1");
        visual.setRightsStatus("GENERATED");
        when(fixture.visuals.selectList(any())).thenReturn(List.of(visual));

        assertTrue(fixture.service.evaluate(10L, fixture.sha,
            ArticlePublishAdmissionService.Channel.MANUAL).eligible());
    }

    private static final class Fixture {
        private final String sha = DigestUtil.sha256Hex(SNAPSHOT);
        private final ArticleReviewService reviews = mock(ArticleReviewService.class);
        private final HeronArticleVisualMapper visuals = mock(HeronArticleVisualMapper.class);
        private final HeronArticleProject project = new HeronArticleProject();
        private final ArticlePublishAdmissionService service;

        private Fixture(String gateMode) {
            HeronArticleVersionMapper versions = mock(HeronArticleVersionMapper.class);
            HeronArticleProjectMapper projects = mock(HeronArticleProjectMapper.class);
            ArticleQualityProperties policy = new ArticleQualityProperties();
            policy.setPublishGateMode(gateMode);

            HeronArticleVersion version = new HeronArticleVersion();
            version.setId(10L);
            version.setProjectId(20L);
            version.setContentSnapshot(SNAPSHOT);
            version.setContentSha256(sha);
            when(versions.selectById(10L)).thenReturn(version);
            project.setId(20L);
            project.setLatestVersionId(10L);
            when(projects.selectById(20L)).thenReturn(project);
            when(reviews.decision(anyLong())).thenReturn(null);
            when(visuals.selectList(any())).thenReturn(List.of());
            service = new ArticlePublishAdmissionService(versions, projects, reviews, policy, visuals);
        }

        private void quality(boolean publishAllowed, boolean independent) {
            when(reviews.decision(anyLong())).thenReturn(new ArticleReviewService.QualityDecision(
                10L, sha, "PASS", "PASS", "PASS", "MISSING", "MISSING",
                publishAllowed ? "PUBLISH_READY" : "NEEDS_REVIEW", publishAllowed,
                true, independent, "ENFORCE", !independent));
        }
    }
}
