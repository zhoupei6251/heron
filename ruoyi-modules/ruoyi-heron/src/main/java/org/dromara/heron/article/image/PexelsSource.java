package org.dromara.heron.article.image;

import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.article.image.ImageSourceHttp.invalid;
import static org.dromara.heron.article.image.ImageSourceHttp.license;
import static org.dromara.heron.article.image.ImageSourceHttp.numericId;
import static org.dromara.heron.article.image.ImageSourceHttp.text;

/**
 * Pexels：官方 API 免费，但新 Key 暂停发放（2026-12-15 官方帮助中心），默认不进图源链。
 *
 * <p>实现保留：拿到 Key 后在配置里把 {@code pexels} 写进链即可启用，不改写作与审核流程。
 */
final class PexelsSource implements ImageSourceProvider {

    private static final String API = "https://api.pexels.com/v1/";
    private static final URI TERMS = URI.create("https://www.pexels.com/license/");
    private static final int LIMIT = 12;

    private final ImageSourceHttp http;
    private final String key;

    PexelsSource(ImageSourceHttp http, String key) {
        this.http = http;
        this.key = key == null ? "" : key.strip();
    }

    @Override
    public String key() {
        return "pexels";
    }

    @Override
    public boolean configured() {
        return !key.isEmpty();
    }

    @Override
    public List<ArticleImageSources.Candidate> search(String query) {
        JsonNode photos = http.fetchJson(API + "search?query=" + ImageSourceHttp.encode(query)
            + "&per_page=" + LIMIT, auth()).path("photos");
        if (!photos.isArray()) throw new HeronBusinessException(502, "article_image_upstream", "图源搜索响应缺少结果列表");
        var results = new ArrayList<ArticleImageSources.Candidate>();
        for (JsonNode node : photos) {
            var item = candidate(node);
            if (item != null) results.add(item);
        }
        return List.copyOf(results);
    }

    @Override
    public ArticleImageSources.VerifiedImage load(String id) {
        if (!numericId(id)) throw invalid("Pexels 图片 ID 不合法");
        JsonNode image = http.fetchJson(API + "photos/" + id, auth());
        var item = candidate(image);
        URI author = ImageSourceHttp.https(text(image, "photographer_url"), "www.pexels.com");
        URI asset = ImageSourceHttp.https(text(image.path("src"), "large"), "images.pexels.com");
        if (item == null || !id.equals(item.id()) || author == null || !author.getPath().startsWith("/@")
            || asset == null || !asset.getPath().startsWith("/photos/" + id + "/")) {
            throw license("Pexels 图片 " + id + " 的来源、摄影师或文件身份无法确认");
        }
        return http.download(item, item.creator(), author, asset, TERMS, item.sourcePage(),
            ImageSourceHttp.creditLine(item.creator(), TERMS));
    }

    private Map<String, String> auth() {
        if (key.isEmpty()) throw new HeronBusinessException(503, "article_pexels_not_configured", "尚未配置 PEXELS_API_KEY");
        return Map.of("Authorization", key);
    }

    private static ArticleImageSources.Candidate candidate(JsonNode node) {
        String id = node.path("id").isIntegralNumber() ? node.path("id").asString() : "";
        String creator = text(node, "photographer");
        URI page = ImageSourceHttp.https(text(node, "url"), "www.pexels.com");
        if (!numericId(id) || creator.isBlank() || page == null || !page.getPath().startsWith("/photo/")
            || !page.getPath().matches("/photo/(?:[^/]+-)?" + id + "/?")) return null;
        return new ArticleImageSources.Candidate("pexels", id, text(node, "alt"), creator, "PEXELS", page);
    }
}
