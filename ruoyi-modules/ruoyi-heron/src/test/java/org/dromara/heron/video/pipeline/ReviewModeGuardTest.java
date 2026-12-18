package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.creative.QualityReport;
import org.dromara.heron.domain.creative.Verdict;
import org.dromara.heron.video.quality.QualityReviewer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** HUMAN_REVIEW 模式的硬边界：不调用视觉模型、不伪造 PASS、缺联络表不静默跳过。 */
class ReviewModeGuardTest {

    @TempDir Path temp;

    @Test
    void parsesKnownModesAndRejectsUnknown() {
        assertEquals(ReviewMode.AI_VISION, ReviewMode.parse(""));
        assertEquals(ReviewMode.AI_VISION, ReviewMode.parse(null));
        assertEquals(ReviewMode.HUMAN_REVIEW, ReviewMode.parse(" HUMAN_REVIEW "));
        var error = assertThrows(HeronBusinessException.class, () -> ReviewMode.parse("SKIP_REVIEW"));
        assertEquals("review_mode_invalid", error.getCode());
    }

    @Test
    void humanReviewNeverCallsVisionReviewerAndKeepsPendingVerdict() throws Exception {
        Path sheet = Files.writeString(temp.resolve("sheet.png"), "contact");
        QualityReviewer reviewer = mock(QualityReviewer.class);
        var sceneReview = new CreativeSceneReview(reviewer, null, ReviewMode.HUMAN_REVIEW);
        var samples = List.of(new DirectorVisualRework.Sample(0, 0, "s1"));

        QualityReport report = sceneReview.review(null, "full-film", "film", null, List.of(), sheet, samples,
            Map.of(), null);

        assertEquals(Verdict.HUMAN_REVIEW, report.verdict());
        assertEquals("full-film", report.qualityType());
        assertNull(report.score());
        assertEquals(1, report.samples().size());
        verifyNoInteractions(reviewer);
    }

    @Test
    void humanReviewRequiresExistingNonEmptySheet() throws Exception {
        Path sheet = Files.writeString(temp.resolve("empty.png"), "");
        var sceneReview = new CreativeSceneReview(mock(QualityReviewer.class), null, ReviewMode.HUMAN_REVIEW);
        var error = assertThrows(HeronBusinessException.class,
            () -> sceneReview.review(null, "opening", "film", null, List.of(), sheet, List.of(), Map.of(), null));
        assertEquals("creative_review_unavailable", error.getCode());
    }
}
