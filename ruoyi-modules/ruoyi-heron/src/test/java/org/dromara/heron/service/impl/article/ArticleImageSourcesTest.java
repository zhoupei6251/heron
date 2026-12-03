package org.dromara.heron.service.impl.article;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.service.impl.shared.source.ApacheNewsTransport;
import org.dromara.heron.service.impl.shared.source.NewsTransport;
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
    private final ApacheNewsTransport transport = mock(ApacheNewsTransport.class);
    private final ArticleImageSources sources = new ArticleImageSources(transport, "fixture-token");

    @BeforeEach
    void publicDns() throws Exception {
        when(transport.resolve(anyString())).thenReturn(List.of(InetAddress.getByAddress(new byte[] {8, 8, 8, 8})));
    }

    @Test
    void pexelsSearchReturnsOnlyCandidatesAndEncodesQuery() throws Exception {
        when(transport.get(any(), eq(Map.of("Authorization", "fixture-token")), anyInt())).thenAnswer(call -> {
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
    void openverseSearchFiltersOutMatureAndUnknownLicense() throws Exception {
        when(transport.get(any(), eq(Map.of()), anyInt())).thenReturn(json("{\"results\":[" + openverse()
            + "," + openverse().replace("false", "true") + "," + openverse().replace("\"by\"", "\"by-nc\"") + "]}"));
        var result = sources.search("openverse", "solar");
        assertEquals(List.of(OPEN_ID), result.stream().map(ArticleImageSources.Candidate::id).toList());
    }

    @Test
    void commonsLicenseMustMatchAuthoritativeFileRecordBeforeAnyDownload() throws Exception {
        when(transport.get(any(), eq(Map.of()), anyInt())).thenAnswer(call -> {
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
        when(transport.get(any(), eq(Map.of()), anyInt())).thenAnswer(call -> {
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
        when(transport.get(any(), eq(Map.of()), anyInt())).thenAnswer(call -> {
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
        when(transport.get(any(), eq(Map.of()), anyInt())).thenAnswer(call -> {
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
        when(transport.get(any(), eq(Map.of()), anyInt())).thenAnswer(call -> {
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
            when(transport.get(any(), eq(Map.of()), anyInt())).thenAnswer(call -> {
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
        when(transport.get(any(), eq(Map.of("Authorization", "fixture-token")), anyInt()))
            .thenReturn(json(photo("https://images.pexels.com/photos/12/pexels-photo-12.jpeg")));
        when(transport.get(any(), eq(Map.of()), anyInt())).thenAnswer(call -> {
            NewsTransport.Request request = call.getArgument(0);
            assertEquals("images.pexels.com", request.url().getHost());
            return new NewsTransport.Response(200, null, null, "image/jpeg", new byte[] {1});
        });
        assertEquals("PEXELS", sources.load("pexels", "12").license());
    }

    @Test
    void rejectsThirdPartyDownloadsAndDoesNotForwardTheApiKey() throws Exception {
        when(transport.get(any(), eq(Map.of("Authorization", "fixture-token")), anyInt()))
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

    private static NewsTransport.Response json(String text) {
        return new NewsTransport.Response(200, null, null, "application/json", text.getBytes(StandardCharsets.UTF_8));
    }

    private static String photo(String image) {
        return "{\"id\":12,\"photographer\":\"Photographer\",\"photographer_url\":\"https://www.pexels.com/@name\","
            + "\"url\":\"https://www.pexels.com/photo/solar-12/\",\"alt\":\"Solar Panels\",\"src\":{\"large\":\"" + image + "\"}}";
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
}
