package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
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
}
