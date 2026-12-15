package org.dromara.heron.article.image;

import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.Map;

import static org.dromara.heron.article.image.ImageSourceHttp.ccUrl;
import static org.dromara.heron.article.image.ImageSourceHttp.commonsFilePage;
import static org.dromara.heron.article.image.ImageSourceHttp.commonsPageId;
import static org.dromara.heron.article.image.ImageSourceHttp.encode;
import static org.dromara.heron.article.image.ImageSourceHttp.https;
import static org.dromara.heron.article.image.ImageSourceHttp.license;
import static org.dromara.heron.article.image.ImageSourceHttp.meta;
import static org.dromara.heron.article.image.ImageSourceHttp.plain;
import static org.dromara.heron.article.image.ImageSourceHttp.sameCommonsOriginal;
import static org.dromara.heron.article.image.ImageSourceHttp.samePath;
import static org.dromara.heron.article.image.ImageSourceHttp.text;

/**
 * Wikimedia Commons 原页核验：Openverse 与直连 Commons 共用同一套判据。
 *
 * <p>判据：原页确实是这个文件（页面路径或 curid 一致）、原文件 URL 与索引一致
 * （允许官方统计参数）、许可链接一致且在白名单内、没有 {@code Restrictions} 标记、
 * 指定署名不含 HTML。任一条不满足就按授权闸拒绝，不进发布包。
 */
final class WikimediaCommons {

    private static final String API = "https://commons.wikimedia.org/w/api.php";

    private final ImageSourceHttp http;

    WikimediaCommons(ImageSourceHttp http) {
        this.http = http;
    }

    /** 原页元数据：只取许可、作者、指定署名与限制标记。 */
    record Page(String creator, String customCredit, URI licenseUrl, URI evidence, URI published, JsonNode raw) { }

    /**
     * 按原页查询并核验文件身份与许可。
     *
     * @param sourcePage 索引给出的 Commons 原页
     * @param indexedUrl 索引给出的原文件地址
     * @param hintUrl    索引给出的许可链接；必须与权威记录一致
     * @param label      出错信息里的图片标识，用于定位
     */
    Page verify(URI sourcePage, URI indexedUrl, URI hintUrl, String label) {
        String pageId = commonsPageId(sourcePage);
        String pageParam = pageId != null ? "pageids=" + pageId
            : "titles=" + encode(sourcePage.getPath().substring("/wiki/".length()));
        JsonNode pages = http.fetchJson(API + "?action=query&format=json&formatversion=2&prop=imageinfo"
            + "&iiprop=url%7Cextmetadata&iiextmetadatafilter=LicenseUrl%7CArtist%7CAttribution%7CRestrictions&"
            + pageParam, Map.of()).path("query").path("pages");
        JsonNode page = pages.path(0);
        JsonNode info = page.path("imageinfo").path(0);
        JsonNode metadata = info.path("extmetadata");
        URI published = https(text(info, "url"), "upload.wikimedia.org");
        URI evidence = https(text(info, "descriptionurl"), "commons.wikimedia.org");
        // 旧响应或精简夹具可能缺 descriptionurl：由原文件 URL 还原 canonical 文件页，避免把 curid 链接写进素材档案。
        if (evidence == null && published != null && published.getPath().startsWith("/wikipedia/commons/")) {
            String file = published.getPath().substring(published.getPath().lastIndexOf('/') + 1);
            evidence = https("https://commons.wikimedia.org/wiki/File:" + file, "commons.wikimedia.org");
        }
        URI licenseUrl = ccUrl(meta(metadata, "LicenseUrl"));
        String creator = plain(meta(metadata, "Artist"));
        String customCredit = meta(metadata, "Attribution");
        boolean matchedPage = commonsFilePage(evidence) && (pageId == null ? samePath(evidence, sourcePage)
            : pageId.equals(page.path("pageid").asString("")));
        if (pages.size() != 1 || !matchedPage || !sameCommonsOriginal(published, indexedUrl)
            || licenseUrl == null || !licenseUrl.equals(hintUrl) || !meta(metadata, "Restrictions").isBlank()
            || customCredit.contains("<")) {
            throw license("图片 " + label + " 的 Commons 原页授权或文件与索引不一致，或存在需人工处理的限制");
        }
        return new Page(creator, customCredit, licenseUrl, evidence, published, metadata);
    }

    /**
     * 下载已核验的原文件。
     *
     * <p>署名：原页有指定署名就用它，否则用作者；都空时只留许可行——CC BY-SA 只要求注明许可与链接。
     */
    ArticleImageSources.VerifiedImage download(ArticleImageSources.Candidate item, Page page) {
        String author = page.customCredit().isBlank() ? page.creator() : plain(page.customCredit());
        var canonical = new ArticleImageSources.Candidate(item.provider(), item.id(), item.title(), item.creator(),
            item.license(), page.evidence());
        return http.download(canonical, page.creator(), null, page.published(), page.licenseUrl(), page.evidence(),
            ImageSourceHttp.creditLine(author, page.licenseUrl()));
    }
}
