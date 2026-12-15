package org.dromara.heron.article.image;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.intake.source.ApacheNewsTransport;
import org.dromara.heron.intake.source.NewsTransport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ArticleImageSourcesTest {
    private static final String OPEN_ID = "558ea39e-01a4-47e2-9bf5-b7c21178e6f1";
    private static final String COMMONS = "https://commons.wikimedia.org/wiki/File:Solar.jpg";
    private static final String UPLOAD = "https://upload.wikimedia.org/wikipedia/commons/a/ab/Solar.jpg";
    private static final String CC = "https://creativecommons.org/licenses/by/4.0/";
    /** 每个图源请求都带 UA；凭据只出现在发给 Pexels API 的那一组头里，下载主机拿不到。 */
    private static final Map<String, String> UA = Map.of("User-Agent", ArticleImageSources.USER_AGENT);
    private static final Map<String, String> AUTH = Map.of("Authorization", "fixture-token",
        "User-Agent", ArticleImageSources.USER_AGENT);
    private final ApacheNewsTransport transport = mock(ApacheNewsTransport.class);
    private final ArticleImageSources sources = new ArticleImageSources(transport, "fixture-token", "pixabay-token");

    @BeforeEach
    void publicDns() throws Exception {
        when(transport.resolve(anyString())).thenReturn(List.of(InetAddress.getByAddress(new byte[] {8, 8, 8, 8})));
    }

    @Test
    void pexelsSearchReturnsOnlyCandidatesAndEncodesQuery() throws Exception {
        when(transport.get(any(), eq(AUTH), anyInt())).thenAnswer(call -> {
            NewsTransport.Request request = call.getArgument(0);
            assertEquals("api.pexels.com", request.url().getHost());
            assertEquals("/v1/search", request.url().getPath());
            assertTrue(request.url().getRawQuery().contains("%26"));
            return json("{\"photos\":[" + photo("https://images.pexels.com/photos/12/pexels-photo-12.jpeg") + "]}");
        });
        var result = sources.search("pexels", "solar & wind");
        assertEquals("12", result.getFirst().id());
        assertEquals("Photographer", result.getFirst().creator());
    }

    @Test
    void repeatedSearchOfSameQueryIsServedFromCache() throws Exception {
        // Pixabay 文档要求检索结果缓存 24h；同 query 再查一次不能再打上游。
        when(transport.get(any(), eq(UA), anyInt())).thenReturn(json("{\"results\":[" + openverse() + "]}"));
        assertEquals(1, sources.search("openverse", "solar").size());
        assertEquals(1, sources.search("openverse", "solar").size());
        verify(transport, times(1)).get(any(), eq(UA), anyInt());
    }

    @Test
    void upstreamFailureIsCachedBrieflySoTheSameQueryDoesNotHammerTheSource() throws Exception {
        when(transport.get(any(), eq(UA), anyInt())).thenThrow(new java.io.IOException("boom"));
        var first = assertThrows(HeronBusinessException.class, () -> sources.search("openverse", "solar"));
        var second = assertThrows(HeronBusinessException.class, () -> sources.search("openverse", "solar"));
        assertEquals("article_image_upstream", first.getCode());
        assertEquals("article_image_upstream", second.getCode());
        verify(transport, times(1)).get(any(), eq(UA), anyInt());
    }

    @Test
    void proxiedImageHostSkipsLocalAddressPolicyAndPinning() throws Exception {
        // Clash fake-ip 下 pixabay 本地解析会落在 198.18.x；配置走代理后必须由代理侧解析，不再本地钉定。
        when(transport.viaProxy("pixabay.com")).thenReturn(true);
        when(transport.get(any(), eq(UA), anyInt()))
            .thenReturn(json("{\"hits\":[" + pixabay("https://pixabay.com/get/abc_1280.jpg") + "]}"));
        assertEquals(1, sources.search("pixabay", "solar").size());
        verify(transport, never()).resolve("pixabay.com");
        verify(transport).get(argThat((NewsTransport.Request r) -> r.pinned() == null), eq(UA), anyInt());
    }

    @Test
    void openverseSearchFiltersOutMatureAndUnknownLicense() throws Exception {
        when(transport.get(any(), eq(UA), anyInt())).thenReturn(json("{\"results\":[" + openverse()
            + "," + openverse().replace("false", "true") + "," + openverse().replace("\"by\"", "\"by-nc\"") + "]}"));
        var result = sources.search("openverse", "solar");
        assertEquals(List.of(OPEN_ID), result.stream().map(ArticleImageSources.Candidate::id).toList());
    }

    @Test
    void commonsLicenseMustMatchAuthoritativeFileRecordBeforeAnyDownload() throws Exception {
        when(transport.get(any(), eq(UA), anyInt())).thenAnswer(call -> {
            NewsTransport.Request request = call.getArgument(0);
            return switch (request.url().getHost()) {
                case "api.openverse.org" -> json(openverse());
                case "commons.wikimedia.org" -> json(commons(CC.replace("/by/", "/by-nc/")));
                default -> fail("must not download an unverified image");
            };
        });
        assertEquals("article_image_license", assertThrows(HeronBusinessException.class,
            () -> sources.load("openverse", OPEN_ID)).getCode());
    }

    @Test
    void commonsDownloadUsesVerifiedCdnAndKeepsTheCredit() throws Exception {
        when(transport.get(any(), eq(UA), anyInt())).thenAnswer(call -> {
            NewsTransport.Request request = call.getArgument(0);
            return switch (request.url().getHost()) {
                case "api.openverse.org" -> json(openverse());
                case "commons.wikimedia.org" -> json(commons(CC));
                case "upload.wikimedia.org" -> new NewsTransport.Response(200, null, null, "image/jpeg", new byte[] {1});
                default -> fail("unexpected image host");
            };
        });
        var image = sources.load("openverse", OPEN_ID);
        assertEquals("CC-BY", image.license());
        assertEquals("Author", image.creator());
        assertEquals(COMMONS, image.sourcePage().toString());
    }

    @Test
    void resolvesCommonsCuridLinksReturnedByLiveOpenverse() throws Exception {
        String curid = "https://commons.wikimedia.org/w/index.php?curid=152";
        when(transport.get(any(), eq(UA), anyInt())).thenAnswer(call -> {
            NewsTransport.Request request = call.getArgument(0);
            return switch (request.url().getHost()) {
                case "api.openverse.org" -> json(openverse().replace(COMMONS, curid));
                case "commons.wikimedia.org" -> {
                    assertTrue(request.url().getQuery().contains("pageids=152"));
                    yield json(commons(CC).replace("\"title\":", "\"pageid\":152,\"title\":"));
                }
                case "upload.wikimedia.org" -> new NewsTransport.Response(200, null, null, "image/jpeg", new byte[] {1});
                default -> fail("unexpected image host");
            };
        });
        assertEquals(COMMONS, sources.load("openverse", OPEN_ID).sourcePage().toString());
    }

    @Test
    void acceptsOfficialCommonsTrackingWithoutChangingDownloadUrl() throws Exception {
        String tracked = UPLOAD + "?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=original";
        when(transport.get(any(), eq(UA), anyInt())).thenAnswer(call -> {
            NewsTransport.Request request = call.getArgument(0);
            return switch (request.url().getHost()) {
                case "api.openverse.org" -> json(openverse());
                case "commons.wikimedia.org" -> json(commons(CC).replace(UPLOAD, tracked));
                case "upload.wikimedia.org" -> {
                    assertEquals(tracked, request.url().toString());
                    yield new NewsTransport.Response(200, null, null, "image/jpeg", new byte[] {1});
                }
                default -> fail("unexpected image host");
            };
        });
        assertEquals(tracked, sources.load("openverse", OPEN_ID).imageUrl().toString());
    }

    @Test
    void acceptsLocalizedCc0DeedsButKeepsTheCanonicalLicense() throws Exception {
        String zero = "https://creativecommons.org/publicdomain/zero/1.0/";
        when(transport.get(any(), eq(UA), anyInt())).thenAnswer(call -> {
            NewsTransport.Request request = call.getArgument(0);
            return switch (request.url().getHost()) {
                case "api.openverse.org" -> json(openverse().replace("\"by\"", "\"cc0\"").replace(CC, zero + "deed.en/"));
                case "commons.wikimedia.org" -> json(commons(zero.replace("https:", "http:") + "deed.zh-hans"));
                case "upload.wikimedia.org" -> new NewsTransport.Response(200, null, null, "image/jpeg", new byte[] {1});
                default -> fail("unexpected image host");
            };
        });
        var image = sources.load("openverse", OPEN_ID);
        assertEquals("CC0", image.license());
        assertEquals(zero, image.licenseUrl().toString());
    }

    @Test
    void rejectsUnknownImageQueryAndDifferentOriginalEvenWithOfficialTracking() throws Exception {
        for (String url : List.of(UPLOAD + "?width=1200",
            UPLOAD.replace("Solar.jpg", "Different.jpg") + "?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=original")) {
            when(transport.get(any(), eq(UA), anyInt())).thenAnswer(call -> {
                NewsTransport.Request request = call.getArgument(0);
                return switch (request.url().getHost()) {
                    case "api.openverse.org" -> json(openverse());
                    case "commons.wikimedia.org" -> json(commons(CC).replace(UPLOAD, url));
                    default -> fail("must not download a different or altered image");
                };
            });
            assertEquals("article_image_license", assertThrows(HeronBusinessException.class,
                () -> sources.load("openverse", OPEN_ID)).getCode());
        }
    }

    @Test
    void pexelsDownloadUsesCdnWithoutAuthorization() throws Exception {
        when(transport.get(any(), eq(AUTH), anyInt()))
            .thenReturn(json(photo("https://images.pexels.com/photos/12/pexels-photo-12.jpeg")));
        when(transport.get(any(), eq(UA), anyInt())).thenAnswer(call -> {
            NewsTransport.Request request = call.getArgument(0);
            assertEquals("images.pexels.com", request.url().getHost());
            return new NewsTransport.Response(200, null, null, "image/jpeg", new byte[] {1});
        });
        assertEquals("PEXELS", sources.load("pexels", "12").license());
    }

    @Test
    void pixabaySearchMapsCandidateAndEncodesQuery() throws Exception {
        when(transport.get(any(), eq(UA), anyInt())).thenAnswer(call -> {
            NewsTransport.Request request = call.getArgument(0);
            assertEquals("pixabay.com", request.url().getHost());
            assertEquals("/api/", request.url().getPath());
            String query = request.url().getRawQuery();
            assertTrue(query.contains("key=pixabay-token"));
            assertTrue(query.contains("q=solar+%26+wind"));
            assertTrue(query.contains("image_type=photo"));
            assertTrue(query.contains("safesearch=true"));
            assertTrue(query.contains("per_page=12"));
            return json("{\"hits\":[" + pixabay("https://pixabay.com/get/abc_1280.jpg") + "]}");
        });
        var result = sources.search("pixabay", "solar & wind");
        assertEquals("195893", result.getFirst().id());
        assertEquals("Josch13", result.getFirst().creator());
        assertEquals("PIXABAY", result.getFirst().license());
        assertEquals("blossom, bloom, flower", result.getFirst().title());
        assertEquals("https://pixabay.com/photos/blossom-bloom-flower-195893/", result.getFirst().sourcePage().toString());
    }

    @Test
    void pixabayLoadUsesIdLookupAndDownloadsWithoutKey() throws Exception {
        when(transport.get(any(), eq(UA), anyInt())).thenAnswer(call -> {
            NewsTransport.Request request = call.getArgument(0);
            assertEquals("pixabay.com", request.url().getHost());
            if ("/api/".equals(request.url().getPath())) {
                assertTrue(request.url().getRawQuery().contains("id=195893"));
                return json("{\"hits\":[" + pixabay("https://pixabay.com/get/abc_1280.jpg") + "]}");
            }
            assertEquals("/get/abc_1280.jpg", request.url().getPath());
            assertNull(request.url().getRawQuery());
            return new NewsTransport.Response(200, null, null, "image/jpeg", new byte[] {1});
        });
        var image = sources.load("pixabay", "195893");
        assertEquals("PIXABAY", image.license());
        assertEquals("Josch13", image.creator());
        assertEquals("https://pixabay.com/photos/blossom-bloom-flower-195893/", image.sourcePage().toString());
    }

    @Test
    void pixabayLoadRejectsThirdPartyFileHost() throws Exception {
        when(transport.get(any(), eq(UA), anyInt()))
            .thenReturn(json("{\"hits\":[" + pixabay("https://evil.test/get/abc_1280.jpg") + "]}"));
        var error = assertThrows(HeronBusinessException.class, () -> sources.load("pixabay", "195893"));
        assertEquals("article_image_license", error.getCode());
        verify(transport, never()).resolve("evil.test");
    }

    @Test
    void pixabayLoadRejectsMismatchedPageId() throws Exception {
        when(transport.get(any(), eq(UA), anyInt()))
            .thenReturn(json("{\"hits\":[" + pixabay("https://pixabay.com/get/abc_1280.jpg")
                .replace("-195893/", "-999999/") + "]}"));
        var error = assertThrows(HeronBusinessException.class, () -> sources.load("pixabay", "195893"));
        assertEquals("article_image_license", error.getCode());
    }

    @Test
    void pixabayWithoutKeyFailsBeforeContact() throws Exception {
        var noKey = new ArticleImageSources(transport, "", "");
        var error = assertThrows(HeronBusinessException.class, () -> noKey.search("pixabay", "solar"));
        assertEquals("article_pixabay_not_configured", error.getCode());
        verify(transport, never()).resolve("pixabay.com");
    }

    @Test
    void pixabayRejectsQueriesOverHundredCharacters() {
        var error = assertThrows(HeronBusinessException.class, () -> sources.search("pixabay", "x".repeat(101)));
        assertEquals("article_image_input", error.getCode());
    }

    @Test
    void sourceLabelsCoverAllProviders() {
        assertEquals("Pexels", ArticleImageSources.sourceLabel("pexels"));
        assertEquals("Pixabay", ArticleImageSources.sourceLabel("pixabay"));
        assertEquals("Wikimedia Commons", ArticleImageSources.sourceLabel("openverse"));
    }

    @Test
    void rejectsThirdPartyDownloadsAndDoesNotForwardTheApiKey() throws Exception {
        when(transport.get(any(), eq(AUTH), anyInt()))
            .thenReturn(json(photo("https://images.pexels.com.evil.test/photos/12/pexels-photo-12.jpeg")));
        assertThrows(HeronBusinessException.class, () -> sources.load("pexels", "12"));
        verify(transport, never()).resolve("images.pexels.com.evil.test");
        verify(transport, times(1)).get(any(), anyMap(), anyInt());
    }

    @Test
    void rejectsPrivateDnsBeforeContactAndRefusesRedirect() throws Exception {
        when(transport.resolve("api.openverse.org")).thenReturn(List.of(InetAddress.getLoopbackAddress()));
        assertThrows(HeronBusinessException.class, () -> sources.search("openverse", "solar"));
        verify(transport, never()).get(any(), anyMap(), anyInt());
        when(transport.get(any(), anyMap(), anyInt())).thenReturn(new NewsTransport.Response(302, "https://private.test", null, null, new byte[0]));
        assertThrows(HeronBusinessException.class, () -> sources.search("pexels", "solar"));
        verify(transport, never()).resolve("private.test");
    }

    @Test
    void commonsDirectSearchAndBySaCreditLineWithoutArtist() throws Exception {
        String bySa = "https://creativecommons.org/licenses/by-sa/4.0/";
        when(transport.get(any(), eq(UA), anyInt())).thenAnswer(call -> {
            NewsTransport.Request request = call.getArgument(0);
            return switch (request.url().getHost()) {
                case "commons.wikimedia.org" -> {
                    if (request.url().getQuery().contains("generator=search")) {
                        assertTrue(request.url().getQuery().contains("gsrnamespace=6"));
                        assertTrue(request.url().getRawQuery().contains("filetype%3Abitmap"));
                    } else {
                        assertTrue(request.url().getRawQuery().contains("titles=File%3AGreat_Wall.jpg")
                            || request.url().getQuery().contains("pageids=42"));
                    }
                    yield json(commonsDirect(42, bySa, null, ""));
                }
                case "upload.wikimedia.org" -> new NewsTransport.Response(200, null, null, "image/jpeg", new byte[] {1});
                default -> fail("unexpected host " + request.url().getHost());
            };
        });
        var results = sources.search("commons", "great wall history");
        assertEquals("42", results.getFirst().id());
        assertEquals("CC-BY-SA", results.getFirst().license());
        var image = sources.load("commons", "42");
        assertEquals("CC-BY-SA", image.license());
        assertEquals("CC BY-SA 4.0（" + bySa + "）", image.credit());
        assertEquals("https://commons.wikimedia.org/wiki/File:Great_Wall.jpg", image.sourcePage().toString());
    }

    @Test
    void commonsRejectsRestrictionsAndByNc() throws Exception {
        String nc = "https://creativecommons.org/licenses/by-nc/4.0/";
        when(transport.get(any(), eq(UA), anyInt())).thenAnswer(call -> json(commonsDirect(42,
            "https://creativecommons.org/licenses/by/4.0/", "Artist", "trademark")));
        assertEquals("article_image_license", assertThrows(HeronBusinessException.class,
            () -> sources.load("commons", "42")).getCode());
        when(transport.get(any(), eq(UA), anyInt())).thenAnswer(call -> json(commonsDirect(42, nc, "Artist", "")));
        assertEquals("article_image_license", assertThrows(HeronBusinessException.class,
            () -> sources.load("commons", "42")).getCode());
        verify(transport, never()).get(argThat((NewsTransport.Request r) -> "upload.wikimedia.org".equals(r.url().getHost())),
            anyMap(), anyInt());
    }

    @Test
    void licenseGateAcceptsOnlyCc0ByAndBySa() {
        for (String ok : List.of("https://creativecommons.org/publicdomain/zero/1.0/",
            "https://creativecommons.org/licenses/by/2.0/", "https://creativecommons.org/licenses/by/2.5/",
            "https://creativecommons.org/licenses/by/3.0/", "https://creativecommons.org/licenses/by/4.0/",
            "https://creativecommons.org/licenses/by-sa/2.0/", "https://creativecommons.org/licenses/by-sa/2.5/",
            "https://creativecommons.org/licenses/by-sa/3.0/", "https://creativecommons.org/licenses/by-sa/4.0/")) {
            assertNotNull(ImageSourceHttp.ccUrl(ok), ok);
        }
        for (String no : List.of("https://creativecommons.org/licenses/by-nc/4.0/",
            "https://creativecommons.org/licenses/by-nd/4.0/", "https://creativecommons.org/licenses/by-nc-sa/4.0/",
            "https://creativecommons.org/licenses/by/1.0/", "https://example.test/licenses/by/4.0/",
            "https://creativecommons.org/licenses/by/4.0/?x=1")) {
            assertNull(ImageSourceHttp.ccUrl(no), no);
        }
        assertEquals("Author / CC BY 4.0（https://creativecommons.org/licenses/by/4.0/）",
            ImageSourceHttp.creditLine("Author", ImageSourceHttp.ccUrl("https://creativecommons.org/licenses/by/4.0/")));
        assertEquals("CC BY-SA 3.0（https://creativecommons.org/licenses/by-sa/3.0/）",
            ImageSourceHttp.creditLine("", ImageSourceHttp.ccUrl("https://creativecommons.org/licenses/by-sa/3.0/")));
    }

    @Test
    void commonsBusyErrorResponseIsUpstreamNotEmpty() throws Exception {
        when(transport.get(any(), eq(UA), anyInt())).thenReturn(json(
            "{\"error\":{\"code\":\"cirrussearch-too-busy-error\",\"info\":\"Search is currently too busy.\"}}"));
        var error = assertThrows(HeronBusinessException.class, () -> sources.search("commons", "eiffel tower"));
        assertEquals("article_image_upstream", error.getCode());
        assertTrue(error.getMessage().contains("cirrussearch-too-busy-error"));
    }

    @Test
    void requireChainRejectsUnknownAndKeyNeedingProviderWithoutKey() {
        var noKeys = new ArticleImageSources(transport, "", "");
        assertEquals(List.of("commons", "openverse"), noKeys.requireChain("commons,openverse", "test"));
        var unknown = assertThrows(IllegalArgumentException.class, () -> noKeys.requireChain("commons,cc0cn", "test"));
        assertTrue(unknown.getMessage().contains("cc0cn"));
        var missingKey = assertThrows(IllegalStateException.class, () -> noKeys.requireChain("pixabay,commons", "test"));
        assertTrue(missingKey.getMessage().contains("pixabay"));
        assertEquals(java.util.Set.of("commons", "openverse"), noKeys.availableProviders());
        assertEquals(List.of("pexels"), sources.requireChain("pexels", "test"));
    }

    private static String commonsDirect(long pageId, String licenseUrl, String artist, String restrictions) {
        return "{\"query\":{\"pages\":[{\"pageid\":" + pageId + ",\"title\":\"File:Great_Wall.jpg\",\"imageinfo\":[{"
            + "\"url\":\"" + UPLOAD + "\",\"descriptionurl\":\"https://commons.wikimedia.org/wiki/File:Great_Wall.jpg\","
            + "\"extmetadata\":{\"LicenseUrl\":{\"value\":\"" + licenseUrl + "\"}"
            + (artist == null ? "" : ",\"Artist\":{\"value\":\"" + artist + "\"}")
            + ",\"Restrictions\":{\"value\":\"" + restrictions + "\"}}}]}]}}";
    }

    private static NewsTransport.Response json(String text) {
        return new NewsTransport.Response(200, null, null, "application/json", text.getBytes(StandardCharsets.UTF_8));
    }

    private static String photo(String image) {
        return "{\"id\":12,\"photographer\":\"Photographer\",\"photographer_url\":\"https://www.pexels.com/@name\","
            + "\"url\":\"https://www.pexels.com/photo/solar-12/\",\"alt\":\"Solar Panels\",\"src\":{\"large\":\"" + image + "\"}}";
    }

    private static String pixabay(String image) {
        return "{\"id\":195893,\"pageURL\":\"https://pixabay.com/photos/blossom-bloom-flower-195893/\","
            + "\"tags\":\"blossom, bloom, flower\",\"user\":\"Josch13\",\"user_id\":48777,"
            + "\"largeImageURL\":\"" + image + "\"}";
    }

    private static String openverse() {
        return "{\"id\":\"" + OPEN_ID + "\",\"title\":\"Solar\",\"mature\":false,\"creator\":\"Author\",\"license\":\"by\","
            + "\"license_url\":\"" + CC + "\",\"foreign_landing_url\":\"" + COMMONS + "\",\"url\":\"" + UPLOAD + "\"}";
    }

    private static String commons(String licenseUrl) {
        return "{\"query\":{\"pages\":[{\"title\":\"File:Solar.jpg\",\"imageinfo\":[{\"url\":\"" + UPLOAD
            + "\",\"descriptionurl\":\"" + COMMONS + "\",\"extmetadata\":{\"LicenseUrl\":{\"value\":\"" + licenseUrl
            + "\"},\"Artist\":{\"value\":\"<a href='https://example.test'>Author</a>\"}}}]}]}}";
    }

    /** UA 按 Wikimedia 政策带联系方式；只收单行短文本，防止经配置注入请求头。 */
    @Test
    void userAgentCarriesContactAndRejectsHeaderInjection() {
        assertEquals("heron-article/1.0", ArticleImageSources.userAgent("  "));
        assertEquals("heron-article/1.0 (ops@example.com)", ArticleImageSources.userAgent(" ops@example.com "));
        assertThrows(IllegalArgumentException.class, () -> ArticleImageSources.userAgent("ops@example.com\r\nX-Evil: 1"));
        assertThrows(IllegalArgumentException.class, () -> ArticleImageSources.userAgent("a".repeat(121)));
    }
}
