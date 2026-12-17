package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.quality.ArticleVisualAudit;
import org.dromara.heron.article.quality.ArticleVisualAudit.ImageMetric;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArticleVisualAuditRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void validSelectedImagesPassAllDeterministicChecks() {
        var metrics = new LinkedHashMap<String, ImageMetric>();
        metrics.put("1", new ImageMetric("1", "pexels", "a", 800, 600, 0x1111_1111_1111_1111L));
        metrics.put("2", new ImageMetric("2", "pexels", "b", 1600, 900, 0x7777_7777_7777_7777L));

        var report = ArticleVisualAudit.inspect(metrics);

        assertTrue(report.pass(), report.findings().toString());
        assertEquals(java.util.List.of("1", "2"), report.checked());
        assertTrue(report.toJson().path("pass").asBoolean());
    }

    @Test
    void lowResolutionIsRejectedWithNamedCode() {
        var report = ArticleVisualAudit.inspect(Map.of("1",
            new ImageMetric("1", "pexels", "a", 320, 240, 1L)));

        assertFalse(report.pass());
        assertEquals("article_visual_audit_resolution", report.findings().getFirst().code());
        assertTrue(report.findings().getFirst().message().contains("320x240"));
    }

    @Test
    void extremeAspectRatioIsRejectedEvenWhenPixelsAreEnough() {
        var report = ArticleVisualAudit.inspect(Map.of("1",
            new ImageMetric("1", "pexels", "a", 3000, 600, 1L)));

        assertFalse(report.pass());
        assertEquals("article_visual_audit_aspect", report.findings().getFirst().code());
    }

    @Test
    void nearDuplicateImagesAreRejectedByDifferenceHash() {
        var metrics = new LinkedHashMap<String, ImageMetric>();
        metrics.put("1", new ImageMetric("1", "pexels", "a", 800, 600, 0b1010L));
        metrics.put("2", new ImageMetric("2", "pexels", "b", 800, 600, 0b1011L));

        var report = ArticleVisualAudit.inspect(metrics);

        assertFalse(report.pass());
        assertEquals("article_visual_audit_duplicate", report.findings().getFirst().code());
    }

    @Test
    void undecodableDimensionsAreRejectedAsDecodeFinding() {
        var report = ArticleVisualAudit.inspect(Map.of("1",
            new ImageMetric("1", "pexels", "a", 0, 0, 1L)));

        assertFalse(report.pass());
        assertEquals("article_visual_audit_decode", report.findings().getFirst().code());
    }

    @Test
    void emptySelectionIsRejectedAsMissing() {
        var report = ArticleVisualAudit.inspect(Map.of());

        assertFalse(report.pass());
        assertEquals("article_visual_audit_missing", report.findings().getFirst().code());
    }

    @Test
    void reviewImageFindingsAreParsedAndInvalidItemsIgnored() {
        var review = JSON.readTree("{\"image_findings\":[{\"paragraph\":3,\"reason\":\"图只是装饰\"},"
            + "{\"paragraph\":0,\"reason\":\"无段号\"},{\"paragraph\":5,\"reason\":\" \"}]}");

        var findings = ArticleVisuals.imageFindings(review);

        assertEquals(1, findings.size());
        assertEquals("图只是装饰", findings.get(3));
    }
}
