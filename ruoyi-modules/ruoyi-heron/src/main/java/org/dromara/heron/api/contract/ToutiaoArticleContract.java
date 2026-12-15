package org.dromara.heron.api.contract;

import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 头条号文章成稿的结构闸；不核验事实、图片授权或发布状态。 */
public final class ToutiaoArticleContract {

    private static final Set<String> ARTICLE_FIELDS = Set.of("title", "paragraphs", "cover_asset_id",
        "cover_rights_status");
    private static final Set<String> PARAGRAPH_FIELDS = Set.of("text", "image");
    private static final Set<String> IMAGE_FIELDS = Set.of("asset_id", "caption", "rights_status");
    private static final int MAX_TITLE = 30;
    // 发布侧只兜底区间：逐格式的精细区间由 ArticleFormatProfile 与 ArticleQualityGate 负责。
    // 兜底必须包住所有格式档案（快讯最短 600 字、短稿最少 3 张图），否则格式闸放行的稿件会卡在发布出口。
    private static final int MIN_BODY = 600;
    private static final int MAX_BODY = 3000;
    private static final int MIN_IMAGES = 3;
    private static final int MAX_IMAGES = 8;

    private ToutiaoArticleContract() { }

    /** 返回带字段路径的全部结构问题，不改动文章；空列表仅表示结构合规。 */
    public static List<String> violations(JsonNode article) {
        if (article == null || !article.isObject()) {
            return List.of("article：成稿必须是对象");
        }
        List<String> issues = new ArrayList<>();
        rejectUnknown(issues, article, "", ARTICLE_FIELDS);
        String title = requiredText(issues, article.path("title"), "title");
        if (title.codePointCount(0, title.length()) > MAX_TITLE) {
            issues.add("title：标题不能超过 " + MAX_TITLE + " 字");
        }
        assetId(issues, article.path("cover_asset_id"), "cover_asset_id");
        JsonNode paragraphs = article.path("paragraphs");
        if (!paragraphs.isArray()) {
            issues.add("paragraphs：正文必须是段落数组");
            return issues;
        }

        long bodyLength = 0;
        Set<String> imageIds = new HashSet<>();
        for (int i = 0; i < paragraphs.size(); i++) {
            JsonNode paragraph = paragraphs.get(i);
            String path = "paragraphs[" + i + "]";
            if (!paragraph.isObject()) {
                issues.add(path + "：段落必须是对象");
                continue;
            }
            rejectUnknown(issues, paragraph, path + ".", PARAGRAPH_FIELDS);
            String text = requiredText(issues, paragraph.path("text"), path + ".text");
            bodyLength += text.codePointCount(0, text.length());
            if (paragraph.has("image")) {
                checkImage(issues, paragraph.path("image"), path + ".image", imageIds);
            }
        }
        if (bodyLength < MIN_BODY || bodyLength > MAX_BODY) {
            issues.add("paragraphs：正文 " + bodyLength + " 字，要求 " + MIN_BODY + "–" + MAX_BODY + " 字");
        }
        if (imageIds.size() < MIN_IMAGES || imageIds.size() > MAX_IMAGES) {
            issues.add("paragraphs：正文有 " + imageIds.size() + " 张不同图片，要求 " + MIN_IMAGES + "–" + MAX_IMAGES + " 张（不含封面）");
        }
        return issues;
    }

    private static void checkImage(List<String> issues, JsonNode image, String path, Set<String> imageIds) {
        if (!image.isObject()) {
            issues.add(path + "：配图必须是对象");
            return;
        }
        rejectUnknown(issues, image, path + ".", IMAGE_FIELDS);
        String id = assetId(issues, image.path("asset_id"), path + ".asset_id");
        if (id != null && !imageIds.add(id)) {
            issues.add(path + ".asset_id：正文重复使用同一张图片");
        }
        requiredText(issues, image.path("caption"), path + ".caption");
    }

    private static void rejectUnknown(List<String> issues, JsonNode object, String prefix, Set<String> fields) {
        for (String name : object.propertyNames()) {
            if (!fields.contains(name)) {
                issues.add(prefix + name + "：未知字段");
            }
        }
    }

    private static String requiredText(List<String> issues, JsonNode node, String path) {
        String value = node.isString() ? node.asString().strip() : "";
        if (value.isEmpty()) {
            issues.add(path + "：必须是非空文本");
        }
        return value;
    }

    /** 雪花 ID 跨 Java 和浏览器传递时必须保留十进制字符串。 */
    private static String assetId(List<String> issues, JsonNode node, String path) {
        if (node.isString()) {
            String value = node.asString();
            if (value.matches("[1-9][0-9]{0,18}")) {
                try {
                    Long.parseLong(value);
                    return value;
                } catch (NumberFormatException ignored) {
                    // 溢出与其他非法 ID 一样，按字段报告。
                }
            }
        }
        issues.add(path + "：图片 ID 必须是正整数的十进制字符串，且不能超出 long 范围");
        return null;
    }
}
