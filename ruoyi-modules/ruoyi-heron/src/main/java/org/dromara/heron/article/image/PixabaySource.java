package org.dromara.heron.article.image;

import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.article.image.ImageSourceHttp.encode;
import static org.dromara.heron.article.image.ImageSourceHttp.invalid;
import static org.dromara.heron.article.image.ImageSourceHttp.license;
import static org.dromara.heron.article.image.ImageSourceHttp.numericId;
import static org.dromara.heron.article.image.ImageSourceHttp.pixabayUser;
import static org.dromara.heron.article.image.ImageSourceHttp.text;
import static org.dromara.heron.article.image.ImageSourceHttp.upstream;

/** Pixabay：综合素材与插画主力图源；需要 Key，没有独立详情端点，回查用同一搜索端点的 id 参数。 */
final class PixabaySource implements ImageSourceProvider {

    private static final String API = "https://pixabay.com/api/";
    private static final URI TERMS = URI.create("https://pixabay.com/service/license-summary/");
    /** Pixabay 搜索词上限，和 API 文档一致。 */
    private static final int QUERY_LIMIT = 100;
    private static final int LIMIT = 12;

    private final ImageSourceHttp http;
    private final String key;

    PixabaySource(ImageSourceHttp http, String key) {
        this.http = http;
        this.key = key == null ? "" : key.strip();
    }

    @Override
    public String key() {
        return "pixabay";
    }

    @Override
    public boolean configured() {
        return !key.isEmpty();
    }

    @Override
    public List<ArticleImageSources.Candidate> search(String query) {
        if (query.strip().length() > QUERY_LIMIT) throw invalid("Pixabay 图源关键词不得超过 100 字");
        JsonNode hits = http.fetchJson(API + "?key=" + encode(requireKey()) + "&q=" + encode(query)
            + "&image_type=photo&safesearch=true&per_page=" + LIMIT, Map.of()).path("hits");
        if (!hits.isArray()) throw upstream("图源搜索响应缺少结果列表");
        var results = new ArrayList<ArticleImageSources.Candidate>();
        for (JsonNode node : hits) {
            var item = candidate(node);
            if (item != null) results.add(item);
        }
        return List.copyOf(results);
    }

    @Override
    public ArticleImageSources.VerifiedImage load(String id) {
        if (!numericId(id)) throw invalid("Pixabay 图片 ID 不合法");
        JsonNode hits = http.fetchJson(API + "?key=" + encode(requireKey()) + "&id=" + id, Map.of()).path("hits");
        if (!hits.isArray()) throw upstream("Pixabay 回查响应缺少结果列表");
        if (hits.size() != 1) throw license("Pixabay 图片 " + id + " 的回查结果不唯一");
        JsonNode image = hits.get(0);
        var item = candidate(image);
        String user = text(image, "user");
        String userId = text(image, "user_id");
        if (!pixabayUser(user) || !numericId(userId)) throw license("Pixabay 图片 " + id + " 的作者信息无法确认");
        URI creatorUrl = ImageSourceHttp.https("https://pixabay.com/users/" + user + "-" + userId + "/", "pixabay.com");
        // 文档示例是 pixabay.com/get/…；若现网改用 CDN，只调整这里的主机与路径白名单。
        URI asset = ImageSourceHttp.https(text(image, "largeImageURL"), "pixabay.com");
        if (item == null || !id.equals(item.id()) || creatorUrl == null
            || !creatorUrl.getPath().equals("/users/" + user + "-" + userId + "/")
            || asset == null || !asset.getPath().startsWith("/get/") || asset.getRawQuery() != null) {
            throw license("Pixabay 图片 " + id + " 的来源、作者或文件身份无法确认");
        }
        return http.download(item, item.creator(), creatorUrl, asset, TERMS, item.sourcePage(),
            ImageSourceHttp.creditLine(item.creator(), TERMS));
    }

    private String requireKey() {
        if (key.isEmpty()) throw new HeronBusinessException(503, "article_pixabay_not_configured", "尚未配置 PIXABAY_API_KEY");
        return key;
    }

    private static ArticleImageSources.Candidate candidate(JsonNode node) {
        String id = node.path("id").isIntegralNumber() ? node.path("id").asString() : "";
        String creator = text(node, "user");
        URI page = ImageSourceHttp.https(text(node, "pageURL"), "pixabay.com");
        if (!numericId(id) || !pixabayUser(creator) || page == null || page.getRawQuery() != null
            || !page.getPath().matches("(?:/photos|/illustrations|/vectors|/[a-z]{2,3})?/[^/]+-" + id + "/")) return null;
        return new ArticleImageSources.Candidate("pixabay", id, text(node, "tags"), creator, "PIXABAY", page);
    }
}
