package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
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

    /** 主图源能用就不碰回退图源：用户要的是「Pixabay 用不了才用 openverse」。 */
    @Test
    void usablePrimaryNeverAsksFallback() {
        when(images.load("pixabay", "p1")).thenReturn(null);

        var pick = visuals.usablePick(List.of(pixabay("p1")), 1, new HashSet<>(), new ArrayList<>(), 2,
            () -> { throw new AssertionError("主图源可用时不应检索回退图源"); });

        assertEquals("pixabay", pick.selection().provider());
    }

    /** 主候选全因瞬断不可用时顺延到回退图源。 */
    @Test
    void unusablePrimaryFallsBackToNextProvider() {
        visuals.throttleBackoff = Duration.ZERO;
        when(images.load("pixabay", "p1")).thenThrow(
            new HeronBusinessException(502, "article_image_upstream", "图源 pixabay.com 返回 HTTP 503，未跟随重定向"));
        when(images.load("openverse", "abc")).thenReturn(null);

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
}
