package org.dromara.heron.api;

import org.dromara.heron.api.contract.ToutiaoArticleContract;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToutiaoArticleContractTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void acceptsFourBodyImagesAndAllowsCoverReuseAndTextOnlyParagraphs() {
        ObjectNode article = article(200, 4);
        paragraphs(article).addObject().put("text", "看点");
        assertEquals(List.of(), ToutiaoArticleContract.violations(article));
    }

    @Test
    void countsTitleByCodePointRatherThanUtf16Units() {
        ObjectNode article = article(200, 4).put("title", "𠀀".repeat(30));
        assertEquals(List.of(), ToutiaoArticleContract.violations(article));
        article.put("title", "𠀀".repeat(31));
        rejects(article, "title", "30");
    }

    @Test
    void excludesCaptionsAndLeadingSpacesFromBodyLength() {
        ObjectNode article = article(80, 4);
        ObjectNode first = paragraph(article, 0);
        first.put("text", " ".repeat(200) + first.path("text").asString());
        ((ObjectNode) first.path("image")).put("caption", "图".repeat(10));
        rejects(article, "paragraphs", "600");
        assertEquals(List.of(), ToutiaoArticleContract.violations(article(200, 4)));
        rejects(article(401, 8), "paragraphs", "3000");
    }

    @Test
    void checksBodyImageCountIndependentlyOfCover() {
        rejects(article(200, 2), "paragraphs", "3–8");
        rejects(article(200, 9), "paragraphs", "3–8");
        assertEquals(List.of(), ToutiaoArticleContract.violations(article(200, 8)));
    }

    /** 发布出口只兜底：每个格式档案下限的稿件都必须能通过，否则格式闸放行的稿会卡在出口。 */
    @Test
    void envelopeCoversEveryFormatProfileFloor() {
        for (String id : ArticleFormatProfile.ids()) {
            ArticleFormatProfile format = ArticleFormatProfile.resolve(id);
            int paragraphs = Math.max(7, format.minImages());
            int length = (format.minBody() + paragraphs - 1) / paragraphs;
            assertEquals(List.of(), ToutiaoArticleContract.violations(article(length, format.minImages())),
                "格式 " + id + " 的下限稿件被发布契约拒绝");
        }
    }

    @Test
    void locatesDuplicateBodyImage() {
        ObjectNode article = article(200, 4);
        ((ObjectNode) paragraph(article, 2).path("image")).put("asset_id", "9007199254740993");
        rejects(article, "paragraphs[2].image.asset_id", "重复");
    }

    @Test
    void requiresCanonicalStringIdsAndCaptions() {
        ObjectNode article = article(200, 4).put("cover_asset_id", "9223372036854775808");
        ObjectNode image = (ObjectNode) paragraph(article, 0).path("image");
        image.put("asset_id", 9007199254740993L).put("caption", " ");
        rejects(article, "cover_asset_id", "ID");
        rejects(article, "paragraphs[0].image.asset_id", "ID");
        rejects(article, "paragraphs[0].image.caption", "非空");
        article.put("cover_asset_id", "09007199254740993");
        rejects(article, "cover_asset_id", "ID");
    }

    @Test
    void rejectsUnknownFieldsAndNonObjectParagraphs() {
        ObjectNode article = article(200, 4).put("original", true);
        paragraphs(article).add("正文");
        rejects(article, "original", "未知");
        rejects(article, "paragraphs[7]", "对象");
    }

    @Test
    void rejectsMissingOrMalformedContent() {
        rejects(null, "article", "对象");
        ObjectNode article = JSON.createObjectNode().put("paragraphs", "不是数组");
        rejects(article, "paragraphs", "数组");
        rejects(article, "title", "非空");
        rejects(article, "cover_asset_id", "ID");
        article = article(200, 4);
        paragraph(article, 0).put("text", 123);
        paragraph(article, 1).putNull("image");
        rejects(article, "paragraphs[0].text", "非空");
        rejects(article, "paragraphs[1].image", "对象");
    }

    private static ObjectNode article(int paragraphLength, int imageCount) {
        ObjectNode article = JSON.createObjectNode().put("title", "真正的新闻看点").put("cover_asset_id", "9007199254740993");
        ArrayNode paragraphs = article.putArray("paragraphs");
        for (int i = 0; i < Math.max(7, imageCount); i++) {
            ObjectNode paragraph = paragraphs.addObject().put("text", "文".repeat(paragraphLength));
            if (i < imageCount) {
                paragraph.putObject("image").put("asset_id", Long.toString(9007199254740993L + i)).put("caption", "示意图");
            }
        }
        return article;
    }

    private static ArrayNode paragraphs(ObjectNode article) {
        return (ArrayNode) article.path("paragraphs");
    }

    private static ObjectNode paragraph(ObjectNode article, int index) {
        return (ObjectNode) paragraphs(article).get(index);
    }

    private static void rejects(ObjectNode article, String path, String reason) {
        List<String> violations = ToutiaoArticleContract.violations(article);
        assertTrue(violations.stream().anyMatch(message -> message.startsWith(path + "：") && message.contains(reason)),
            violations.toString());
    }
}
