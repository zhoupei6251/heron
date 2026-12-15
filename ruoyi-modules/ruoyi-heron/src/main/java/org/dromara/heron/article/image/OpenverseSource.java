package org.dromara.heron.article.image;

import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.article.image.ImageSourceHttp.https;
import static org.dromara.heron.article.image.ImageSourceHttp.invalid;
import static org.dromara.heron.article.image.ImageSourceHttp.license;
import static org.dromara.heron.article.image.ImageSourceHttp.openverseId;
import static org.dromara.heron.article.image.ImageSourceHttp.upstream;

/**
 * Openverse：开放版权聚合搜索，本线只取其中的 Wikimedia Commons 来源，选用时回原页再核一遍。
 *
 * <p>免 Key。它的索引只是 Commons 的一个子集，所以知识类选题优先走 {@link CommonsSource} 直连，
 * 这条源作补充入口。许可只收 CC0、CC BY、CC BY-SA（2.0–4.0）。
 */
final class OpenverseSource implements ImageSourceProvider {

    private static final String API = "https://api.openverse.org/v1/images/";
    private static final int LIMIT = 12;

    private final ImageSourceHttp http;
    private final WikimediaCommons commons;

    OpenverseSource(ImageSourceHttp http, WikimediaCommons commons) {
        this.http = http;
        this.commons = commons;
    }

    @Override
    public String key() {
        return "openverse";
    }

    @Override
    public boolean configured() {
        return true;
    }

    @Override
    public List<ArticleImageSources.Candidate> search(String query) {
        JsonNode rows = http.fetchJson(API + "?q=" + ImageSourceHttp.encode(query)
            + "&license=by,cc0,by-sa&source=wikimedia&page_size=" + LIMIT, Map.of()).path("results");
        if (!rows.isArray()) throw upstream("图源搜索响应缺少结果列表");
        var results = new ArrayList<ArticleImageSources.Candidate>();
        for (JsonNode node : rows) {
            var item = candidate(node);
            if (item != null) results.add(item);
        }
        return List.copyOf(results);
    }

    @Override
    public ArticleImageSources.VerifiedImage load(String id) {
        if (!openverseId(id)) throw invalid("Openverse 图片 ID 不合法");
        JsonNode result = http.fetchJson(API + id + "/", Map.of());
        var item = candidate(result);
        if (item == null || !id.equals(item.id())) throw license("Openverse 图片 " + id + " 没有可核验的 Commons 来源或许可");
        URI indexed = https(ImageSourceHttp.text(result, "url"), "upload.wikimedia.org");
        URI hinted = ImageSourceHttp.ccUrl(ImageSourceHttp.text(result, "license_url"));
        return commons.download(item, commons.verify(item.sourcePage(), indexed, hinted, "Openverse " + id));
    }

    private static ArticleImageSources.Candidate candidate(JsonNode node) {
        String id = ImageSourceHttp.text(node, "id");
        URI page = https(ImageSourceHttp.text(node, "foreign_landing_url"), "commons.wikimedia.org");
        URI asset = https(ImageSourceHttp.text(node, "url"), "upload.wikimedia.org");
        URI terms = ImageSourceHttp.ccUrl(ImageSourceHttp.text(node, "license_url"));
        if (!openverseId(id) || !node.path("mature").isBoolean() || node.path("mature").asBoolean()
            || (!ImageSourceHttp.commonsFilePage(page) && ImageSourceHttp.commonsPageId(page) == null) || asset == null
            || !asset.getPath().startsWith("/wikipedia/commons/") || terms == null || !ImageSourceHttp.raster(asset)) return null;
        // Openverse 索引里的标题偶尔夹带 HTML（如 <div class='fn'>…</div>），署名行必须用纯文本。
        String title = ImageSourceHttp.plain(ImageSourceHttp.text(node, "title"));
        String creator = ImageSourceHttp.plain(ImageSourceHttp.text(node, "creator"));
        String license = licenseCode(terms);
        // 声明许可与许可链接必须一致：防索引字段被改或混入 NC/ND 却带着白名单链接。
        String declared = ImageSourceHttp.text(node, "license").toLowerCase(java.util.Locale.ROOT);
        if (license == null || !declared.equals(switch (license) {
            case "CC0" -> "cc0";
            case "CC-BY-SA" -> "by-sa";
            default -> "by";
        })) return null;
        return new ArticleImageSources.Candidate("openverse", id, title, creator, license, page);
    }

    /** 由规范许可链接得出候选上的许可标记；不在白名单内返回 null。 */
    private static String licenseCode(URI terms) {
        String path = terms.getPath();
        if (path.startsWith("/publicdomain/zero/1.0")) return "CC0";
        if (path.startsWith("/licenses/by-sa/")) return "CC-BY-SA";
        return path.startsWith("/licenses/by/") ? "CC-BY" : null;
    }
}
