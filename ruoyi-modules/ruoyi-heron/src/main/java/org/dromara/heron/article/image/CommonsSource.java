package org.dromara.heron.article.image;

import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.article.image.ImageSourceHttp.ccUrl;
import static org.dromara.heron.article.image.ImageSourceHttp.encode;
import static org.dromara.heron.article.image.ImageSourceHttp.https;
import static org.dromara.heron.article.image.ImageSourceHttp.invalid;
import static org.dromara.heron.article.image.ImageSourceHttp.license;
import static org.dromara.heron.article.image.ImageSourceHttp.numericId;
import static org.dromara.heron.article.image.ImageSourceHttp.plain;
import static org.dromara.heron.article.image.ImageSourceHttp.raster;
import static org.dromara.heron.article.image.ImageSourceHttp.text;

/**
 * Wikimedia Commons 直连：历史、科学、人物、地图类选题的主力图源，免 Key。
 *
 * <p>比走 Openverse 覆盖更全、核验少一跳：MediaWiki 搜索响应自带作者与许可，
 * 选用时按 pageid 精确回查同一份 {@code imageinfo}。许可只收 CC0、CC BY、CC BY-SA（2.0–4.0）。
 *
 * <p>Wikimedia 要求 UA 带联系方式；未配置 {@code ARTICLE_IMAGE_CONTACT} 时会有启动告警。
 */
final class CommonsSource implements ImageSourceProvider {

    private static final String API = "https://commons.wikimedia.org/w/api.php";
    /** File 命名空间；只在这个命名空间里找可发布的图片。 */
    private static final int FILE_NAMESPACE = 6;
    private static final int LIMIT = 12;
    private static final String INFO_PROPS = "&iiprop=url%7Cextmetadata"
        + "&iiextmetadatafilter=LicenseUrl%7CArtist%7CAttribution%7CRestrictions";

    private final ImageSourceHttp http;
    private final WikimediaCommons commons;

    CommonsSource(ImageSourceHttp http, WikimediaCommons commons) {
        this.http = http;
        this.commons = commons;
    }

    @Override
    public String key() {
        return "commons";
    }

    @Override
    public boolean configured() {
        return true;
    }

    @Override
    public List<ArticleImageSources.Candidate> search(String query) {
        JsonNode root = http.fetchJson(API + "?action=query&format=json&formatversion=2&prop=imageinfo"
            + INFO_PROPS + "&gsrnamespace=" + FILE_NAMESPACE + "&gsrlimit=" + LIMIT
            + "&generator=search&gsrsearch=" + encode(searchTerm(query)), Map.of());
        // Wikimedia 繁忙时仍返回 HTTP 200 的错误 JSON；不能当成“无候选”，否则回退日志只剩空结果。
        if (root.has("error")) {
            throw ImageSourceHttp.upstream("Commons 搜索失败："
                + root.path("error").path("code").asString("") + " " + root.path("error").path("info").asString(""));
        }
        JsonNode pages = root.path("query").path("pages");
        if (!pages.isArray()) return List.of();
        var results = new ArrayList<ArticleImageSources.Candidate>();
        for (JsonNode page : pages) {
            var item = candidate(page);
            if (item != null) results.add(item);
        }
        return List.copyOf(results);
    }

    @Override
    public ArticleImageSources.VerifiedImage load(String id) {
        if (!numericId(id)) throw invalid("Commons 图片 ID 不合法");
        JsonNode pages = http.fetchJson(API + "?action=query&format=json&formatversion=2&prop=imageinfo"
            + INFO_PROPS + "&pageids=" + id, Map.of()).path("query").path("pages");
        if (!pages.isArray() || pages.size() != 1) throw license("Commons 图片 " + id + " 的回查结果不唯一");
        var item = candidate(pages.get(0));
        if (item == null || !id.equals(item.id())) throw license("Commons 图片 " + id + " 没有可核验的来源或许可");
        JsonNode info = pages.get(0).path("imageinfo").path(0);
        return commons.download(item, commons.verify(item.sourcePage(),
            https(text(info, "url"), "upload.wikimedia.org"),
            ccUrl(ImageSourceHttp.meta(info.path("extmetadata"), "LicenseUrl")), "Commons " + id));
    }

    /**
     * 按文件扩展名限定，避免把 PDF、音频、视频拉进候选。
     * MediaWiki 的 {@code filetype:bitmap} 只认位图，够用且不依赖具体格式白名单。
     */
    private static String searchTerm(String query) {
        return query.strip() + " filetype:bitmap";
    }

    private static ArticleImageSources.Candidate candidate(JsonNode page) {
        JsonNode info = page.path("imageinfo").path(0);
        String id = page.path("pageid").isIntegralNumber() ? page.path("pageid").asString() : "";
        URI published = https(text(info, "url"), "upload.wikimedia.org");
        URI evidence = https(text(info, "descriptionurl"), "commons.wikimedia.org");
        URI terms = ccUrl(ImageSourceHttp.meta(info.path("extmetadata"), "LicenseUrl"));
        if (!numericId(id) || published == null || evidence == null || terms == null
            || !published.getPath().startsWith("/wikipedia/commons/") || !raster(published)) return null;
        String file = page.path("title").asString("").replaceFirst("^File:", "");
        String title = file.replaceFirst("\\.[a-zA-Z0-9]+$", "").replace('_', ' ');
        String creator = plain(ImageSourceHttp.meta(info.path("extmetadata"), "Artist"));
        return new ArticleImageSources.Candidate("commons", id, title.isBlank() ? text(page, "title") : title,
            creator, licenseCode(terms), evidence);
    }

    /** 由规范许可链接得出候选上的许可标记；不在白名单内返回 null。 */
    private static String licenseCode(URI terms) {
        String path = terms.getPath();
        if (path.startsWith("/publicdomain/zero/1.0")) return "CC0";
        if (path.startsWith("/licenses/by-sa/")) return "CC-BY-SA";
        return path.startsWith("/licenses/by/") ? "CC-BY" : null;
    }
}
