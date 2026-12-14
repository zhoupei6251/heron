package org.dromara.heron.article.workbench;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ArticleMarkdownTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void renderThenParseReturnsTheSameArticle() {
        ObjectNode article = article();
        String markdown = ArticleMarkdown.render(article, references());
        assertEquals(article, ArticleMarkdown.parse(markdown, null));
    }

    @Test
    void escapedPunctuationSurvivesTheRoundTrip() {
        ObjectNode article = article();
        ((ObjectNode) article.path("paragraphs").get(0)).put("text", "3.5% 的 GDP（按现价）- 同比 +0.2pt");
        String markdown = ArticleMarkdown.render(article, references());
        assertEquals(article, ArticleMarkdown.parse(markdown, null));
    }

    @Test
    void attributionLineIsNotTrustedAndNotTurnedIntoAParagraph() {
        String markdown = "# 标题\n\n正文段落。\n\n![资料图：说明](images/2.jpg)\n\n"
            + "资料图：说明 · 某摄影师 · [来源 Pexels](<https://pexels.test/p>) · [Pexels License](<https://pexels.test/l>)\n\n"
            + "第二段。\n";
        JsonNode article = ArticleMarkdown.parse(markdown, null);
        assertEquals(2, article.path("paragraphs").size());
        assertEquals("2", article.path("paragraphs").get(0).path("image").path("asset_id").asString());
        assertEquals("第二段。", article.path("paragraphs").get(1).path("text").asString());
    }

    @Test
    void attributionIsNotRenderedUnderImages() {
        var refs = references();
        refs.put("1", new ArticleMarkdown.AssetRef("images/1.jpg", "pixabay", "标题1", "作者1",
            "https://pixabay.test/u/1", "https://pixabay.test/p/1", "PIXABAY", "https://pixabay.test/license"));
        String markdown = ArticleMarkdown.render(article(), refs);
        assertFalse(markdown.contains("来源 Pixabay"));
        assertFalse(markdown.contains("作者1"));
        assertFalse(markdown.contains("PIXABAY"));
        assertTrue(markdown.contains("![资料图：场景1](images/1.jpg)"));
    }

    @Test
    void paragraphThatStartsLikeAnAttributionLineIsKeptWhenNoImagePrecedesIt() {
        String markdown = "# 标题\n\n资料图：这句话是正文，不是署名行。\n";
        JsonNode article = ArticleMarkdown.parse(markdown, null);
        assertEquals(1, article.path("paragraphs").size());
        assertEquals("资料图：这句话是正文，不是署名行。", article.path("paragraphs").get(0).path("text").asString());
    }

    @Test
    void previousCoverIsKeptAndFirstImageIsOnlyTheLastResort() {
        String markdown = "# 标题\n\n正文。\n\n![资料图：说明](images/7.png)\n";
        assertEquals("99", ArticleMarkdown.parse(markdown, "99").path("cover_asset_id").asString());
        assertEquals("7", ArticleMarkdown.parse(markdown, null).path("cover_asset_id").asString());
    }

    @Test
    void duplicateImagePositionIsRejected() {
        String markdown = "# 标题\n\n正文。\n\n![资料图：一](images/3.png)\n\n![资料图：二](images/3.png)\n";
        assertInvalid(markdown);
    }

    @Test
    void imageBeforeFirstParagraphAndMissingHeadingAreRejected() {
        assertInvalid("# 标题\n\n![资料图：说明](images/2.jpg)\n");
        assertInvalid("正文但缺标题\n");
        assertInvalid("# \n");
        assertInvalid("# 标题\n");
    }

    private static void assertInvalid(String markdown) {
        var error = assertThrows(HeronBusinessException.class, () -> ArticleMarkdown.parse(markdown, null));
        assertEquals("article_markdown_invalid", error.getCode());
    }

    private static ObjectNode article() {
        ObjectNode article = JSON.createObjectNode().put("title", "热点解析").put("cover_asset_id", "1");
        var paragraphs = article.putArray("paragraphs");
        for (int i = 1; i <= 3; i++) {
            paragraphs.addObject().put("text", "第" + i + "段正文，含标点：逗号、分号；以及括号。").putObject("image")
                .put("asset_id", Integer.toString(i)).put("caption", "场景" + i);
        }
        return article;
    }

    private static Map<String, ArticleMarkdown.AssetRef> references() {
        var references = new LinkedHashMap<String, ArticleMarkdown.AssetRef>();
        for (int i = 1; i <= 3; i++) {
            references.put(Integer.toString(i), new ArticleMarkdown.AssetRef("images/" + i + ".jpg", "pexels", "标题" + i,
                "摄影师" + i, "https://www.pexels.test/u/" + i, "https://www.pexels.test/p/" + i,
                "Pexels License", "https://www.pexels.test/license"));
        }
        return references;
    }
}
