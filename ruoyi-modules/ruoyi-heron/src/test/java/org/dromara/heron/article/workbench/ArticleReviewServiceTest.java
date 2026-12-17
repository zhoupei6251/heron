package org.dromara.heron.article.workbench;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.domain.HeronArticleReview;
import org.dromara.heron.domain.HeronArticleClaimAudit;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.persistence.mapper.HeronArticleReviewMapper;
import org.dromara.heron.persistence.mapper.HeronArticleClaimAuditMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ArticleReviewServiceTest {

    @Test
    void sameReviewerCannotSatisfyIndependentFactAndEditorial() {
        Fixture fixture = new Fixture();
        when(fixture.reviews.selectList(any())).thenReturn(List.of(
            review(fixture, "FACT", "model:reviewer", "MODEL", true, "PASS"),
            review(fixture, "EDITORIAL", "model:reviewer", "MODEL", true, "PASS")));

        ArticleReviewService.QualityDecision decision = fixture.service.decision(10L);

        assertFalse(decision.allReviewersIndependent());
        assertFalse(decision.publishAllowed());
    }

    @Test
    void distinctReviewersIndependentFromAuthorCanPass() {
        Fixture fixture = new Fixture();
        when(fixture.reviews.selectList(any())).thenReturn(List.of(
            review(fixture, "FACT", "model:fact-reviewer", "MODEL", true, "PASS"),
            review(fixture, "EDITORIAL", "model:editorial-reviewer", "MODEL", true, "PASS")));

        ArticleReviewService.QualityDecision decision = fixture.service.decision(10L);

        assertTrue(decision.allReviewersIndependent());
        assertTrue(decision.publishAllowed());
    }

    @Test
    void legacyIndependentFlagIsNotTrusted() {
        Fixture fixture = new Fixture();
        when(fixture.reviews.selectList(any())).thenReturn(List.of(
            review(fixture, "FACT", "review:spoofed-a", "LEGACY", true, "PASS"),
            review(fixture, "EDITORIAL", "review:spoofed-b", "LEGACY", true, "PASS")));

        assertFalse(fixture.service.decision(10L).publishAllowed());
    }

    @Test
    void humanIdentityComesFromActorAndSecondChainIsNotIndependent() {
        Fixture fixture = new Fixture();
        List<HeronArticleReview> stored = new ArrayList<>();
        when(fixture.reviews.insert(any(HeronArticleReview.class))).thenAnswer(invocation -> {
            stored.add(invocation.getArgument(0));
            return 1;
        });
        when(fixture.reviews.selectList(any())).thenAnswer(invocation -> stored.reversed());

        HeronArticleReview fact = fixture.service.submitHumanReview(10L, "FACT", "PASS", null,
            fixture.version.getContentSha256(), 42L);
        HeronArticleReview editorial = fixture.service.submitHumanReview(10L, "EDITORIAL", "PASS", null,
            fixture.version.getContentSha256(), 42L);

        assertEquals("user:42", fact.getReviewerIdentity());
        assertEquals("HUMAN", fact.getReviewOrigin());
        assertTrue(fact.getIndependent());
        assertFalse(editorial.getIndependent());
    }

    @Test
    void authorModelCannotReviewItsOwnVersion() {
        Fixture fixture = new Fixture();

        HeronArticleReview review = fixture.service.submitModelReview(10L, "FACT", "writer", "PASS", null,
            fixture.version.getContentSha256(), 42L);

        assertEquals("model:writer", review.getReviewerIdentity());
        assertFalse(review.getIndependent());
    }

    private static HeronArticleReview review(Fixture fixture, String type, String identity, String origin,
                                             boolean independent, String decision) {
        HeronArticleReview row = new HeronArticleReview();
        row.setReviewType(type);
        row.setReviewerIdentity(identity);
        row.setReviewOrigin(origin);
        row.setIndependent(independent);
        row.setDecision(decision);
        row.setContentSha256(fixture.version.getContentSha256());
        return row;
    }

    private static final class Fixture {
        private final HeronArticleVersionMapper versions = mock(HeronArticleVersionMapper.class);
        private final HeronArticleReviewMapper reviews = mock(HeronArticleReviewMapper.class);
        private final HeronArticleClaimAuditMapper audits = mock(HeronArticleClaimAuditMapper.class);
        private final ArticleQualityProperties policy = new ArticleQualityProperties();
        private final ArticleReviewService service = new ArticleReviewService(reviews, versions, audits, policy);
        private final HeronArticleVersion version = new HeronArticleVersion();

        private Fixture() {
            version.setId(10L);
            version.setContentSnapshot("{}");
            version.setContentSha256(DigestUtil.sha256Hex("{}"));
            version.setAuthorIdentity("model:writer");
            when(versions.selectById(10L)).thenReturn(version);
            HeronArticleClaimAudit audit = new HeronArticleClaimAudit();
            audit.setStatus("PASS");
            when(audits.selectOne(any())).thenReturn(audit);
            policy.setPublishGateMode("ENFORCE");
        }
    }
}
