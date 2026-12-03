package org.dromara.heron.service.impl.article;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.service.contract.NewsArticleBody;
import org.dromara.heron.service.impl.shared.support.OpenAiModelClient;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ArticleAutoContentTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> QUOTES = List.of(
        "这项同步技术从下周开始向符合条件的桌面用户逐步开放，可以在设置页面查看是否具备体验资格。",
        "在平板设备上，用户现阶段仍然需要先在设置里手动打开这个新选项，功能不会默认启动。",
        "公开说明中的示例表明，有网络连接时才能同步本机的资料，离线阶段的修改会先保存在本机。",
        "如果新选项尚未出现，官方建议先保持原有使用习惯，不要求重新安装程序或删除现有记录。",
        "设置页面单独显示这项功能的启用状态，用户可以在那里关闭同步而不影响本机已经保存的修改。",
        "原文也提示设备之间的同步时间取决于网络情况，没有向读者承诺固定的到账时间或可用日期。");
    private static final String EXTRA = "下面按适用条件核对设置页面。先弄清自己使用的设备，再看这个选项是否已经可用。没有出现时不用急着重装，等设置里显示状态后再决定。尤其是在不同设备上交替处理资料的人，可以把开关状态、有没有联网和本机修改分开看，不必把不同原因当成一个问题。";
    private final OpenAiModelClient llm = mock(OpenAiModelClient.class);
    private final ArticleImageSources images = mock(ArticleImageSources.class);
    private final ArticleAutoContent content = new ArticleAutoContent(llm, images);

    @Test
    void refusesTopicOnlyOrUnapprovedModelBeforeCallingIt() {
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        assertThrows(HeronBusinessException.class, () -> content.generate("题", body(false), "article", "pexels"));
        when(llm.modelName()).thenReturn("different/model");
        assertThrows(HeronBusinessException.class, () -> content.generate("题", body(true), "article", "pexels"));
        verify(llm, never()).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL));
    }

    @Test
    void shortParagraphsDoNotRequireImagesAndEditorialReviewChoosesCoverAndAlternatives() {
        stub(draft(), review());
        var result = generate();
        assertEquals(6, result.article().path("paragraphs").size());
        assertFalse(result.article().path("paragraphs").path(1).has("image"));
        assertEquals("21", result.picks().get("1").id());
        assertEquals(3, result.picks().values().stream().distinct().count());
        assertEquals("5", result.article().path("cover_asset_id").asString());
        assertEquals(QUOTES.getFirst(), result.reviewQuote());
        verify(llm).chatWithoutUsage(contains("手机"), contains("body"), eq(ArticleAutoContent.MODEL));
        verify(llm).chatWithoutUsage(contains("paragraph_quotes"), argThat(payload -> payload.contains("Tablet setup")
            && payload.contains("Storage sync settings")), eq(ArticleAutoContent.MODEL));
    }

    @Test
    void refusesAnOverlongLeadBeforeSearchingForPhotos() {
        var draft = draft();
        ((ObjectNode) draft.path("paragraphs").path(0)).put("text", "很长的开头".repeat(41));
        stub(draft, review());
        assertEquals("article_auto_contract", assertThrows(HeronBusinessException.class, this::generate).getCode());
        verifyNoInteractions(images);
        verify(llm, times(1)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL));
    }

    @Test
    void refusesUnanchoredParagraphEvenWhenTitleEvidenceIsReal() {
        var review = review();
        review.withArray("paragraph_quotes").set(3, "这不是来源中的任何一句话，虽然标题引用了真的证据，也不能用它替代这一段的证据。");
        stub(draft(), review);
        var error = assertThrows(HeronBusinessException.class, this::generate);
        assertEquals("article_auto_review_rejected", error.getCode());
        assertTrue(error.getMessage().contains("第 4 段"));
    }

    @Test
    void refusesNumericClaimMissingFromItsEvidence() {
        var draft = draft();
        var part = (ObjectNode) draft.path("paragraphs").path(3);
        part.put("text", "用户将在 450 天内陆续收到功能。" + part.path("text").asString());
        stub(draft, review());
        var error = assertThrows(HeronBusinessException.class, this::generate);
        assertEquals("article_auto_review_rejected", error.getCode());
        assertTrue(error.getMessage().contains("第 4 段"));
    }

    @Test
    void refusesImageChoiceOutsideTheOfferedSlot() {
        var review = review();
        ((ObjectNode) review.path("images").path(0)).put("option", 8);
        stub(draft(), review);
        assertEquals("article_auto_image_review", assertThrows(HeronBusinessException.class, this::generate).getCode());
    }

    @Test
    void editorialRejectionIdentifiesTheInputAndReason() {
        stub(draft(), JSON.createObjectNode().put("pass", false).put("part", "title").put("reason", "misleading_title"));
        var error = assertThrows(HeronBusinessException.class, this::generate);
        assertEquals("article_auto_review_rejected", error.getCode());
        assertTrue(error.getMessage().contains("标题"));
        assertTrue(error.getMessage().contains("misleading_title"));
    }

    private ArticleAutoContent.Result generate() {
        return content.generate("同步功能开始开放", body(true), "article", "pexels");
    }

    private void stub(ObjectNode draft, ObjectNode review) {
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL)))
            .thenReturn(draft.toString(), review.toString());
        when(images.search("pexels", "desktop app")).thenReturn(List.of(image("20", "Decorative pattern"), image("21", "Desktop app")));
        when(images.search("pexels", "tablet settings")).thenReturn(List.of(image("22", "Tablet setup")));
        when(images.search("pexels", "storage sync")).thenReturn(List.of(image("23", "Storage sync settings")));
    }

    private static ObjectNode draft() {
        var draft = JSON.createObjectNode().put("title", "桌面同步功能开始开放，谁能先用").put("category", "technology");
        var parts = draft.putArray("paragraphs");
        for (int i = 0; i < QUOTES.size(); i++) {
            String text = QUOTES.get(i) + (i == 0 ? EXTRA.substring(0, 85) : EXTRA);
            parts.addObject().put("text", text);
        }
        ((ObjectNode) parts.get(0)).put("image_query", "desktop app");
        ((ObjectNode) parts.get(2)).put("image_query", "tablet settings");
        ((ObjectNode) parts.get(4)).put("image_query", "storage sync");
        return draft;
    }

    private static ObjectNode review() {
        var response = JSON.createObjectNode().put("pass", true).put("title_quote", QUOTES.getFirst()).put("cover_paragraph", 5);
        var quotes = response.putArray("paragraph_quotes");
        QUOTES.forEach(quotes::add);
        var chosen = response.putArray("images");
        chosen.addObject().put("paragraph", 1).put("option", 2).put("caption", "桌面程序界面示意");
        chosen.addObject().put("paragraph", 3).put("option", 1).put("caption", "平板上的设置页面示意");
        chosen.addObject().put("paragraph", 5).put("option", 1).put("caption", "同步设置页面示意");
        return response;
    }

    private static ArticleImageSources.Candidate image(String id, String title) {
        return new ArticleImageSources.Candidate("pexels", id, title, "Author", "PEXELS", URI.create("https://www.pexels.com/photo/" + id + "/"));
    }

    private static NewsArticleBody body(boolean full) {
        return new NewsArticleBody("https://example.test/news", LocalDateTime.now(),
            full ? "<article>" + String.join(" ", QUOTES) + " " + EXTRA + "</article>" : "<nav>只有标题</nav>", "a".repeat(64));
    }
}
