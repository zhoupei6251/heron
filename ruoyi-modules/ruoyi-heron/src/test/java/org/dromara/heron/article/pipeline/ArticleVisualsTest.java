package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.image.IllustrationSource;
import org.dromara.heron.kernel.illustration.IllustrationBrief;
import org.dromara.heron.kernel.illustration.IllustrationProvenance;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.*;

class ArticleVisualsTest {

    private final ArticleImageSources images = mock(ArticleImageSources.class);
    private final ArticleVisuals visuals = new ArticleVisuals(images);
    private final ArticleImageSources.Candidate candidate = new ArticleImageSources.Candidate("openverse", "abc",
        "price list", "someone", "CC_BY", URI.create("https://commons.wikimedia.org/wiki/File:A.jpg"));

    private static HeronBusinessException throttled() {
        return new HeronBusinessException(429, "article_image_upstream",
            "图源 upload.wikimedia.org 返回 HTTP 429，未跟随重定向");
    }

    /** 限流先退避再试：立刻重打只会延长限流窗口。 */
    @Test
    void throttledLoadBacksOffThenRetriesOnce() {
        visuals.throttleBackoff = Duration.ofMillis(40);
        when(images.load("openverse", "abc")).thenThrow(throttled()).thenReturn(null);

        long started = System.nanoTime();
        assertNull(visuals.loadWithRetry(candidate));

        assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() >= 40);
        verify(images, times(2)).load("openverse", "abc");
    }

    /** 退避后仍限流就按图源失败上抛，保留可重试语义，不降级成「这一段没有图」。 */
    @Test
    void throttledTwiceStillFailsAsUpstream() {
        visuals.throttleBackoff = Duration.ZERO;
        when(images.load("openverse", "abc")).thenThrow(throttled(), throttled());

        var error = assertThrows(HeronBusinessException.class, () -> visuals.loadWithRetry(candidate));

        assertEquals("article_image_upstream", error.getCode());
        assertEquals(429, error.getStatus());
        verify(images, times(2)).load("openverse", "abc");
    }

    /** 版权、身份等确定性拒绝不重试。 */
    @Test
    void deterministicRejectionIsNotRetried() {
        when(images.load("openverse", "abc")).thenThrow(
            new HeronBusinessException(422, "article_image_rights", "图片版权闸：授权与索引不一致"));

        assertThrows(HeronBusinessException.class, () -> visuals.loadWithRetry(candidate));

        verify(images, times(1)).load("openverse", "abc");
    }

    private static ArticleImageSources.Candidate pixabay(String id) {
        return new ArticleImageSources.Candidate("pixabay", id, "charging station", "someone", "PIXABAY",
            URI.create("https://pixabay.com/photos/" + id + "/"));
    }

    private static ArticleImageSources.VerifiedImage verified(ArticleImageSources.Candidate c) throws Exception {
        return new ArticleImageSources.VerifiedImage(c.provider(), c.id(), c.title(), c.creator(), null, c.sourcePage(),
            c.sourcePage(), c.license(), c.sourcePage(), c.sourcePage(), c.creator(), "image/png", png());
    }

    /** 主图源能用就不碰回退图源：用户要的是「Pixabay 用不了才用 openverse」。 */
    @Test
    void usablePrimaryNeverAsksFallback() throws Exception {
        when(images.load("pixabay", "p1")).thenReturn(verified(pixabay("p1")));

        var pick = visuals.usablePick(List.of(pixabay("p1")), 1, new HashSet<>(), new ArrayList<>(), 2,
            () -> { throw new AssertionError("主图源可用时不应检索回退图源"); });

        assertEquals("pixabay", pick.selection().provider());
    }

    /** 主候选全因瞬断不可用时顺延到回退图源。 */
    @Test
    void unusablePrimaryFallsBackToNextProvider() throws Exception {
        visuals.throttleBackoff = Duration.ZERO;
        when(images.load("pixabay", "p1")).thenThrow(
            new HeronBusinessException(502, "article_image_upstream", "图源 pixabay.com 返回 HTTP 503，未跟随重定向"));
        when(images.load("openverse", "abc")).thenReturn(verified(candidate));

        var pick = visuals.usablePick(List.of(pixabay("p1")), 1, new HashSet<>(), new ArrayList<>(), 2,
            () -> List.of(candidate));

        assertEquals(new ArticleBundleService.Selection("openverse", "abc"), pick.selection());
    }

    /** 回退也救不回来时，仍按主图源的瞬断上抛，保留可重试语义。 */
    @Test
    void exhaustedFallbackKeepsUpstreamFailure() {
        visuals.throttleBackoff = Duration.ZERO;
        when(images.load("pixabay", "p1")).thenThrow(throttled());
        when(images.load("openverse", "abc")).thenThrow(
            new HeronBusinessException(422, "article_image_rights", "图片版权闸：授权与索引不一致"));

        var error = assertThrows(HeronBusinessException.class, () -> visuals.usablePick(List.of(pixabay("p1")),
            1, new HashSet<>(), new ArrayList<>(), 2, () -> List.of(candidate)));

        assertEquals("article_image_upstream", error.getCode());
    }

    /** 回退检索只打链上排在后面、这一段还没用过的图源，用同一检索词。 */
    @Test
    void fallbackOffersSearchOnlyProvidersMissingFromSlot() {
        var paragraphs = tools.jackson.databind.json.JsonMapper.builder().build().createArrayNode();
        paragraphs.addObject().put("text", "首段");
        paragraphs.addObject().put("text", "充电站排队").put("image_query", "charging station");
        when(images.search("openverse", "charging station")).thenReturn(List.of(candidate));

        var offers = visuals.fallbackOffers(paragraphs, 2, List.of(pixabay("p1")), "pixabay,openverse").get();

        assertEquals(List.of(candidate), offers);
        verify(images, never()).search(eq("pixabay"), anyString());
    }

    @Test
    void imageRoleSelectsKnowledgeChainAndExplicitSceneOverridesWholeArticleDefault() {
        assertEquals("commons,openverse", ArticleVisuals.providerFor("pixabay,openverse", "commons,openverse", "history"));
        assertEquals("commons,openverse", ArticleVisuals.providerFor("pixabay,openverse", "commons,openverse", "science"));
        assertEquals("pixabay,openverse", ArticleVisuals.providerFor("pixabay,openverse", "commons,openverse", "scene"));
        assertEquals("commons,openverse", ArticleVisuals.providerFor("pixabay,openverse", "commons,openverse", "scene", true));
        // 空知识链时退回通用链，不把段落判成无图源。
        assertEquals("pixabay,openverse", ArticleVisuals.providerFor("pixabay,openverse", " ", "history"));

        var draft = tools.jackson.databind.json.JsonMapper.builder().build().createObjectNode();
        var paragraphs = draft.putArray("paragraphs");
        paragraphs.addObject().put("text", "长城修建于明代").put("image_query", "qi").put("image_role", "history");
        paragraphs.addObject().put("text", "城里周末排队").put("image_query", "qs").put("image_role", "scene");
        paragraphs.addObject().put("text", "没有写用途的场景段").put("image_query", "qd");
        when(images.search(anyString(), anyString())).thenAnswer(call -> {
            String provider = call.getArgument(0);
            return List.of(candidate(provider, "1"), candidate(provider, "2"), candidate(provider, "3"));
        });

        visuals.buildOffers(draft, "pixabay,openverse", "commons,openverse", true);

        verify(images).search("commons", "qi");
        verify(images).search("pixabay", "qs");
        verify(images).search("commons", "qd");
        verify(images, never()).search("pixabay", "qi");
    }

    private static ArticleImageSources.Candidate candidate(String provider, String id) {
        return new ArticleImageSources.Candidate(provider, id + provider, "title", "someone", "CC_BY",
            URI.create("https://commons.wikimedia.org/wiki/File:A.jpg"));
    }

    private static final String BRIEF_JSON = "{\"style_card\":\"plain-sketch\",\"anchor\":\"同步结构\","
        + "\"structure_type\":\"流程\",\"metaphor\":\"两台设备经中转箭头连接\","
        + "\"elements\":[\"desktop\",\"tablet\"],\"labels\":[\"本机\",\"云端\"],\"seed\":7}";

    @Test
    void conceptParagraphUsesGeneratedOfferAndOtherRolesKeepRetrieval() {
        var illustrations = mock(IllustrationSource.class);
        var visualsWithIllustration = new ArticleVisuals(images, illustrations);
        var draft = tools.jackson.databind.json.JsonMapper.builder().build().createObjectNode();
        var paragraphs = draft.putArray("paragraphs");
        var concept = paragraphs.addObject().put("text", "抽象的结构对比")
            .put("image_query", "sync flow").put("image_role", "concept");
        concept.set("illustration_brief", tools.jackson.databind.json.JsonMapper.builder().build().readTree(BRIEF_JSON));
        paragraphs.addObject().put("text", "真实场景").put("image_query", "scene photo").put("image_role", "scene");
        var provenance = new IllustrationProvenance("cloudflare-workers-ai@flux-1-schnell", "cloudflare-workers-ai",
            "plain-sketch", "1", "prompt", 7L, "2026-12-15T00:00:00Z");
        var generated = new IllustrationSource.GeneratedIllustration("gen-1", "同步结构", new byte[] {9}, 1920, 1080,
            List.of("本机"), provenance);
        when(illustrations.openBudget(1)).thenReturn(null);
        when(illustrations.generate(any(IllustrationBrief.class), eq("第 1 段"),
            nullable(IllustrationSource.ArticleBudget.class))).thenReturn(generated);
        when(illustrations.candidate(generated)).thenReturn(new ArticleImageSources.Candidate("illustration", "gen-1",
            "同步结构", "AI", "GENERATED", URI.create("urn:test:gen-1")));
        when(images.search("pexels", "scene photo")).thenReturn(List.of(
            new ArticleImageSources.Candidate("pexels", "p1", "scene", "Author", "PEXELS",
                URI.create("https://www.pexels.com/photo/p1/"))));

        var offers = visualsWithIllustration.buildOffers(draft, "pexels");

        assertEquals("illustration", offers.get(1).getFirst().provider());
        assertEquals("gen-1", offers.get(1).getFirst().id());
        assertEquals("pexels", offers.get(2).getFirst().provider());
        verify(illustrations).generate(argThat(brief -> "同步结构".equals(brief.anchor())
            && brief.labels().equals(List.of("本机", "云端")) && brief.seed() == 7L), eq("第 1 段"),
            nullable(IllustrationSource.ArticleBudget.class));
        verify(images, never()).search(anyString(), eq("sync flow"));
        verify(images).search("pexels", "scene photo");
    }

    @Test
    void conceptGenerationFailureFallsBackToRetrievalChain() {
        var illustrations = mock(IllustrationSource.class);
        var visualsWithIllustration = new ArticleVisuals(images, illustrations);
        var draft = tools.jackson.databind.json.JsonMapper.builder().build().createObjectNode();
        var concept = draft.putArray("paragraphs").addObject().put("text", "抽象的结构对比")
            .put("image_query", "sync flow").put("image_role", "concept");
        concept.set("illustration_brief", tools.jackson.databind.json.JsonMapper.builder().build()
            .readTree(BRIEF_JSON));
        when(illustrations.openBudget(1)).thenReturn(null);
        when(illustrations.generate(any(IllustrationBrief.class), eq("第 1 段"),
            nullable(IllustrationSource.ArticleBudget.class))).thenThrow(
                new HeronBusinessException(503, "illustration_model_failed", "缺少 CF 凭据"));
        when(images.search("pixabay", "sync flow")).thenReturn(List.of(pixabay("p1")));

        var offers = visualsWithIllustration.buildOffers(draft, "pixabay,commons");

        assertEquals("pixabay", offers.get(1).getFirst().provider());
        verify(images).search("pixabay", "sync flow");
    }

    @Test
    void generatedCandidateLoadsFromIllustrationSourceWithGeneratedRights() throws Exception {
        var illustrations = mock(IllustrationSource.class);
        var visualsWithIllustration = new ArticleVisuals(images, illustrations);
        var provenance = new IllustrationProvenance("cloudflare-workers-ai@flux-1-schnell", "cloudflare-workers-ai",
            "plain-sketch", "1", "prompt", 7L, "2026-12-15T00:00:00Z");
        when(illustrations.load("gen-1")).thenReturn(new ArticleImageSources.VerifiedImage("illustration", "gen-1",
            "同步结构", "AI", null, URI.create("urn:x"), URI.create("urn:x"), "GENERATED",
            URI.create("urn:l"), URI.create("urn:e"), "AI 生成", "image/png", png(), provenance));

        var pick = visualsWithIllustration.usablePick(List.of(new ArticleImageSources.Candidate("illustration", "gen-1",
            "同步结构", "AI", "GENERATED", URI.create("urn:x"))), 1, new HashSet<>(), new ArrayList<>(), 2, List::of);

        assertEquals("illustration", pick.selection().provider());
        assertEquals("GENERATED", pick.rightsStatus());
        verify(illustrations).load("gen-1");
        verify(images, never()).load(anyString(), anyString());
    }

    @Test
    void conceptRoleAndFrozenBriefAreRecognized() throws Exception {
        assertEquals("concept", ArticleVisuals.imageRole(
            tools.jackson.databind.json.JsonMapper.builder().build().createObjectNode().put("image_role", "concept")));
        assertEquals("GENERATED", ArticleVisuals.rightsStatus("GENERATED"));
        var plan = tools.jackson.databind.json.JsonMapper.builder().build().createObjectNode();
        var intent = plan.putArray("image_intents").addObject().put("section", 2).put("image_role", "concept");
        intent.set("illustration_brief", tools.jackson.databind.json.JsonMapper.builder().build().readTree(BRIEF_JSON));

        assertEquals("concept", ArticleVisuals.plannedImageRole(plan, 2));
        assertEquals("同步结构", ArticleVisuals.plannedIllustrationBrief(plan, 2).path("anchor").asString());
        assertEquals("同步结构", ArticleVisuals.illustrationBrief(intent).anchor());
    }

    private static byte[] png() throws Exception {
        BufferedImage image = new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, 40, 30);
            g.setColor(Color.BLACK);
            g.fillRect(10, 10, 12, 10);
        } finally {
            g.dispose();
        }
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
