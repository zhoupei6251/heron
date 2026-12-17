package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.image.VisualImageSource;
import org.dromara.heron.article.quality.ArticleVisualAudit;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 回归：真实 run 的 5 张结构化图全是程序化绘图，版式天然相近；第 6 段被选图 dHash 去重当成「近似重复」顺延，
 * 单候选无下一张，整篇以 article_auto_image_missing 失败。程序化图以 PNG 摘要为 id 区分，只做同 id 去重，
 * 不参与照片式 dHash 近似去重；封面在单候选程序化图已被正文使用时复用同一张。
 */
class ArticleProgrammaticVisualDedupeRegressionTest {

    @Test
    void programmaticVisualsWithSimilarLayoutAreNotNearDuplicates() throws Exception {
        var images = mock(ArticleImageSources.class);
        var visualSource = mock(VisualImageSource.class);
        var visuals = new ArticleVisuals(images, null, visualSource);
        var first = programmatic("a");
        var second = programmatic("b");
        byte[] png = png();
        when(visualSource.load("a")).thenReturn(verified(first, png));
        when(visualSource.load("b")).thenReturn(verified(second, png));

        var used = new HashSet<String>();
        var hashes = new ArrayList<Long>();
        var one = visuals.usablePick(List.of(first), 1, used, hashes, 2, List::of);
        var two = visuals.usablePick(List.of(second), 1, used, hashes, 6, List::of);

        assertEquals("a", one.selection().id());
        assertEquals("b", two.selection().id());
        assertEquals(0, hashes.size(), "程序化图不进入照片式近似去重集合");
    }

    @Test
    void coverMayReuseSingleProgrammaticCandidateButBodyCannot() throws Exception {
        var images = mock(ArticleImageSources.class);
        var visualSource = mock(VisualImageSource.class);
        var visuals = new ArticleVisuals(images, null, visualSource);
        var candidate = programmatic("a");
        when(visualSource.load("a")).thenReturn(verified(candidate, png()));
        var used = new HashSet<String>();
        var hashes = new ArrayList<Long>();
        visuals.usablePick(List.of(candidate), 1, used, hashes, 2, List::of);

        var cover = visuals.usablePick(List.of(candidate), 1, used, hashes, 2, List::of, true);

        assertEquals("a", cover.selection().id());
        assertThrows(HeronBusinessException.class,
            () -> visuals.usablePick(List.of(candidate), 1, used, hashes, 2, List::of));
    }

    @Test
    void visualAuditIgnoresProgrammaticPairNearDuplicate() {
        var metrics = new LinkedHashMap<String, ArticleVisualAudit.ImageMetric>();
        metrics.put("2", new ArticleVisualAudit.ImageMetric("2", "programmatic", "a", 800, 600, 0b1010L,
            "code", "process-v1", "isometric-diagram", "hash-a"));
        metrics.put("6", new ArticleVisualAudit.ImageMetric("6", "programmatic", "b", 800, 600, 0b1011L,
            "code", "comparison-v1", "isometric-diagram", "hash-b"));

        assertDoesNotThrow(() -> ArticleVisualAudit.inspect(metrics));
    }

    @Test
    void visualAuditStillRejectsNearDuplicatePhotos() {
        var metrics = new LinkedHashMap<String, ArticleVisualAudit.ImageMetric>();
        metrics.put("2", new ArticleVisualAudit.ImageMetric("2", "pexels", "a", 800, 600, 0b1010L));
        metrics.put("3", new ArticleVisualAudit.ImageMetric("3", "pexels", "b", 800, 600, 0b1011L));

        var report = ArticleVisualAudit.inspect(metrics);

        assertEquals("article_visual_audit_duplicate", report.findings().getFirst().code());
    }

    private static ArticleImageSources.Candidate programmatic(String id) {
        return new ArticleImageSources.Candidate(VisualImageSource.PROVIDER, id, "示意图：" + id, "Heron",
            "OWNED", VisualImageSource.sourcePage(id));
    }

    private static ArticleImageSources.VerifiedImage verified(ArticleImageSources.Candidate candidate, byte[] png) {
        return new ArticleImageSources.VerifiedImage(candidate.provider(), candidate.id(), candidate.title(),
            candidate.creator(), null, candidate.sourcePage(), candidate.sourcePage(), candidate.license(),
            candidate.sourcePage(), candidate.sourcePage(), candidate.creator(), "image/png", png);
    }

    private static byte[] png() throws Exception {
        var image = new BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, 800, 600);
            g.setColor(Color.BLACK);
            g.fillRect(400, 200, 80, 60);
        } finally {
            g.dispose();
        }
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
