package org.dromara.heron.content.article;

import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.content.profile.AccountProfileService;
import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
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
    private static final String ENDING = "你手里的设备，设置页里出现同步状态了吗？";
    private static final List<String> QUOTES = List.of(
        "从 12 月 8 日起，桌面同步功能开始向 Windows 用户分批开放，首批覆盖 3 个地区。",
        "设置页面会显示“可体验”状态，看不到这个状态，说明这一批还没有轮到。",
        "桌面端的同步顺序是先本机、后合并，离线阶段的修改会先保存在本机，联网后再同步。",
        "平板端仍然要手动打开新选项，功能不会默认启动，没有打开开关就不会自动同步。",
        "设置页面单独显示启用状态，用户可以随时关闭同步，关闭只影响后续同步，不影响本机已经保存的修改。",
        "首批没有出现选项的用户，官方建议保持原有使用习惯，不需要重装程序或删除现有记录。",
        "同步时间取决于网络情况，原文没有承诺固定的到账时间，也没有公布后续地区名单。",
        "不同设备交替处理资料的人，可以把开关状态、联网情况和本机修改分开检查。",
        "公开示例只用来说明设置页状态，不代表所有账号立即生效。",
        "原文没有要求用户重装程序，也没有要求删除本机记录来触发同步。");
    private static final String SOURCE = String.join(" ", QUOTES);
    private static final List<String> PARAGRAPHS = List.of(
        QUOTES.get(0) + "对普通用户来说，判断标准很直接：打开设置页，看有没有桌面同步入口。入口出现，说明这一批已经轮到当前账号；没有出现，先不要用版本号猜。先看设置页，再确认自己是否在首批范围，别在论坛里找版本号。",
        QUOTES.get(1) + "先打开设置页核对状态，再判断自己是否在首批范围。同一批次里，桌面端和平板端的显示也可能不同步。如果设置页一直没有状态，先按官方建议保持原有使用习惯，等下一批开放。这一步不需要新账号，也不需要改系统设置。分批开放只是覆盖顺序不同，并不等于功能出了故障。设置页状态比版本号更直接，先看这里即可。",
        QUOTES.get(2) + "如果你经常在飞机上改资料，这个顺序很重要。断网时不必停下来等同步，先保存本机修改，等联网后再看另一台设备。先本机后合并，也意味着断网期间的修改不会立刻出现在另一台设备上。这也是为什么断网时先保存，等联网后再检查另一台设备。把联网状态和本机修改分开看，更容易判断问题出在哪一步。联网后再对照另一台设备，顺序不会乱。",
        QUOTES.get(3) + "平板端多一步手动开关，少一步检查就可能以为功能坏了。别把两个状态混在一起：桌面端是分批开放，平板端是手动开关。如果平板端没有开关，先确认功能是否已经推到这台设备。两条路径的检查点不一样，先看开关，再看联网状态。设置页里能看到开关，才说明这台设备已经拿到入口。",
        QUOTES.get(4) + "关闭同步和删除本机资料是两件事，官方没有要求用删除来解决问题。如果只是暂时不用同步，关闭开关即可，不必动本机已经保存的内容。关闭之后，本机已经保存的修改仍然在，不会因为关闭同步被清空。清理资料前先确认自己要做的是停止同步，还是删除文件。",
        QUOTES.get(5) + " " + QUOTES.get(6) + "把开关状态、联网情况和本机修改分开看，更容易判断问题出在哪一步。如果设置页一直没有状态，先保持原有使用习惯，等下一批开放。公开说明没有承诺固定的到账时间，也没有公布后续地区名单。",
        "已经看到入口的用户，可以先在一台设备上打开同步，确认另一台设备能看到同一条修改。没有看到入口的用户，不必反复检查，等下一次设置页更新即可。账号登录状态和客户端版本都会影响入口显示。如果身边有人已经看到入口，不必借用对方账号，自己的账号状态要在自己的设置页里确认。先确认登录的是常用账号，再检查设置页有没有新的入口。检查时不要连续点击开关，等页面刷新完成再判断。",
        QUOTES.get(7) + " " + QUOTES.get(8) + " 公开说明没有要求用户重装程序，也没有要求删除本机记录来触发同步。没有看到选项时，先确认登录的是常用账号，再等设置页更新。如果两台设备显示的状态不同，先等同步完成，再重新打开设置页确认。同步过程中不要强制关闭客户端，等状态变为已完成再操作。你手里的设备，设置页里出现同步状态了吗？");
    private static final String TITLE = "12月8日起桌面同步开放，首批用户怎么判断";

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
    void planDraftAndReviewProduceAQualityCheckedArticle() {
        stub(plan(), draft(), review());
        var result = generate();
        assertEquals(8, result.article().path("paragraphs").size());
        assertFalse(result.article().path("paragraphs").path(1).has("image"));
        assertEquals("21", result.picks().get("1").id());
        assertEquals(3, result.picks().values().stream().distinct().count());
        assertEquals("1", result.article().path("cover_asset_id").asString());
        // 图注由渲染层统一加“资料图：”前缀，成稿里不能再带，否则预览页会出现“资料图：资料图：”。
        assertEquals("桌面程序界面", result.article().path("paragraphs").path(0).path("image").path("caption").asString());
        assertEquals(QUOTES.get(0), result.reviewQuote());
        assertEquals("A", result.qualityReport().path("scores").path("grade").asString());
        assertTrue(result.qualityReport().path("scores").path("combined").asInt() >= ArticleQualityGate.THRESHOLD);
        verify(llm).chatWithoutUsage(contains("选题与结构策划"), contains("body"), eq(ArticleAutoContent.MODEL));
        verify(llm).chatWithoutUsage(contains("输出契约"), argThat(payload -> payload.contains("brief") && payload.contains("body")), eq(ArticleAutoContent.MODEL));
        verify(llm).chatWithoutUsage(contains("paragraph_quotes"), argThat(payload -> payload.contains("Tablet setup")
            && payload.contains("Storage sync settings")), eq(ArticleAutoContent.MODEL));
    }

    @Test
    void fallsBackToNextImageQueryWhenFirstSearchIsTransientlyUnavailable() throws Exception {
        when(images.search("pexels", "desktop app"))
            .thenThrow(new HeronBusinessException(502, "article_image_upstream", "图源连接失败"));
        when(images.search("pexels", "smartphone")).thenReturn(List.of(image("20", "Decorative pattern")));
        when(images.search("pexels", "tablet settings")).thenReturn(List.of(image("22", "Tablet setup")));
        when(images.search("pexels", "storage sync")).thenReturn(List.of(image("23", "Storage sync settings")));

        var method = ArticleAutoContent.class.getDeclaredMethod("buildOffers", JsonNode.class, String.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        var offers = (java.util.Map<Integer, List<ArticleImageSources.Candidate>>) method.invoke(content, draft(), "pexels");

        assertEquals("20", offers.get(1).getFirst().id());
        verify(images).search("pexels", "desktop app");
        verify(images).search("pexels", "smartphone");
    }

    @Test
    void refusesAnOverlongLeadBeforeSearchingForPhotos() {
        var draft = draft();
        ((ObjectNode) draft.path("paragraphs").path(0)).put("text", "很长的开头".repeat(41));
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL)))
            .thenReturn(plan().toString(), draft.toString());
        assertEquals("article_auto_contract", assertThrows(HeronBusinessException.class, this::generateNoRepair).getCode());
        verifyNoInteractions(images);
        verify(llm, times(2)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL));
    }

    @Test
    void refusesUnanchoredParagraphEvenWhenTitleEvidenceIsReal() {
        var review = review();
        review.withArray("paragraph_quotes").set(3, "这不是来源中的任何一句话，虽然标题引用了真的证据，也不能用它替代这一段的证据。");
        stub(plan(), draft(), review);
        var error = assertThrows(HeronBusinessException.class, this::generateNoRepair);
        assertEquals("article_auto_review_rejected", error.getCode());
        assertTrue(error.getMessage().contains("第 4 段"));
    }

    @Test
    void rejectsAbsoluteClaimThatExceedsItsEvidenceCardBeforeReview() {
        var draft = draft();
        var part = (ObjectNode) draft.path("paragraphs").path(2);
        part.put("text", "这套设计成立的前提只有一个：所有人都按顺序来。" + part.path("text").asString());
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL)))
            .thenReturn(plan().toString(), draft.toString());

        var error = assertThrows(HeronBusinessException.class, this::generateNoRepair);

        assertEquals("article_auto_contract", error.getCode());
        assertTrue(error.getMessage().contains("只有一个"));
        verify(llm, times(2)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL));
        verifyNoInteractions(images);
    }

    @Test
    void refusesNumericClaimMissingFromItsEvidence() {
        var draft = draft();
        var part = (ObjectNode) draft.path("paragraphs").path(3);
        part.put("text", "用户将在 450 天内陆续收到功能。" + part.path("text").asString());
        stub(plan(), draft, review());
        var error = assertThrows(HeronBusinessException.class, this::generateNoRepair);
        assertEquals("article_auto_review_rejected", error.getCode());
        assertTrue(error.getMessage().contains("第 4 段"));
    }

    @Test
    void refusesImageChoiceOutsideTheOfferedSlot() {
        var review = review();
        ((ObjectNode) review.path("images").path(0)).put("option", 8);
        stub(plan(), draft(), review);
        assertEquals("article_auto_image_review", assertThrows(HeronBusinessException.class, this::generateNoRepair).getCode());
    }

    @Test
    void editorialRejectionIdentifiesTheInputAndReason() {
        stub(plan(), draft(), JSON.createObjectNode().put("pass", false).put("part", "title").put("reason", "misleading_title"));
        var error = assertThrows(HeronBusinessException.class, this::generateNoRepair);
        assertEquals("article_auto_review_rejected", error.getCode());
        assertTrue(error.getMessage().contains("标题"));
        assertTrue(error.getMessage().contains("misleading_title"));
    }

    @Test
    void lowQualityReviewTriggersOneRepairAndThenPasses() {
        var bad = review();
        var quality = (ObjectNode) bad.path("quality");
        quality.put("hook", 2);
        quality.putArray("must_fix").add("开头不够具体，换成原文里的数字或反差");
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL)))
            .thenReturn(plan().toString(), draft().toString(), bad.toString(), draft().toString(), review().toString());
        stubImages();
        var result = generate();
        assertEquals(8, result.article().path("paragraphs").size());
        assertTrue(result.qualityReport().path("scores").path("pass").asBoolean());
        verify(llm, times(5)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL));
        verify(llm).chatWithoutUsage(contains("定向修复"), contains("开头不够具体"), eq(ArticleAutoContent.MODEL));
    }

    @Test
    void frozenProfileSharedAcrossPlanDraftAndRepairStages() throws Exception {
        AccountProfileService profiles = mock(AccountProfileService.class);
        when(profiles.resolveActive("fixture")).thenReturn(frozenProfile());
        injectProfileService(profiles);

        var bad = review();
        var quality = (ObjectNode) bad.path("quality");
        quality.put("hook", 2);
        quality.putArray("must_fix").add("开头不够具体，换成原文里的数字或反差");
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL)))
            .thenReturn(plan().toString(), draft().toString(), bad.toString(), draft().toString(), review().toString());
        stubImages();

        var result = content.generate("同步功能开始开放", body(true), "article", "pexels", "fixture");

        // 一次 Run 只解析一次画像；策划、初稿、修复三个阶段拿到同一冻结版本，审稿系统不带画像块。
        verify(profiles, times(1)).resolveActive("fixture");
        ArgumentCaptor<String> systems = ArgumentCaptor.forClass(String.class);
        verify(llm, times(5)).chatWithoutUsage(systems.capture(), anyString(), eq(ArticleAutoContent.MODEL));
        assertTrue(systems.getAllValues().get(0).contains("v3"));
        assertTrue(systems.getAllValues().get(1).contains("v3"));
        assertTrue(systems.getAllValues().get(3).contains("v3"));
        assertFalse(systems.getAllValues().get(2).contains("v3"));

        assertEquals("v3", result.qualityReport().path("account_profile_version").asString());
        assertEquals("hash-x", result.qualityReport().path("account_profile_hash").asString());
        var planNode = result.qualityReport().path("brief");
        assertEquals("v3", planNode.path("account_profile_version").asString());
        assertEquals("hash-x", planNode.path("account_profile_hash").asString());
        assertEquals("桌面办公读者", planNode.path("audience").asString());
        assertTrue(planNode.path("platforms").toString().contains("toutiao"));
        assertTrue(planNode.path("topics").toString().contains("效率工具"));
    }

    @Test
    void missingProfileKeepsLegacyOutputWithoutProfileKeys() {
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL)))
            .thenReturn(plan().toString(), draft().toString(), review().toString());
        stubImages();

        var result = content.generate("同步功能开始开放", body(true), "article", "pexels", "fixture");

        assertFalse(result.qualityReport().has("account_profile_version"));
        assertFalse(result.qualityReport().has("account_profile_hash"));
        assertFalse(result.qualityReport().path("brief").has("account_profile_version"));
    }

    private AccountProfileSnapshot frozenProfile() {
        return new AccountProfileSnapshot("fixture", "v3", "ACTIVE",
            List.of("toutiao"), "桌面办公读者", List.of("效率工具"),
            "克制、具体", List.of("不编造用户经历"), "扁平信息图", List.of("数字开场"),
            List.of("空泛抒情"), "hash-x", null, null);
    }

    private void injectProfileService(AccountProfileService profiles) throws Exception {
        var field = ArticleAutoContent.class.getDeclaredField("accountProfiles");
        field.setAccessible(true);
        field.set(content, profiles);
    }

    private ArticleAutoContent.Result generate() {
        return content.generate("同步功能开始开放", body(true), "article", "pexels");
    }

    private ArticleAutoContent.Result generateNoRepair() {
        return new ArticleAutoContent(llm, images, 0).generate("同步功能开始开放", body(true), "article", "pexels");
    }

    @Test
    void researchBriefStageKeepsSourceNumbersAndRejectsInventedSources() {
        var brief = JSON.createObjectNode();
        brief.putArray("confirmed_facts").addObject()
            .put("fact", "产品于 12 月 8 日发布").putArray("sources").add(1).add(2);
        brief.putArray("conflicts");
        brief.putArray("new_information").add("新增卫星通信");
        brief.putArray("background").add("上一代发布于去年");
        brief.putArray("inferences").add("可能影响换机节奏");
        brief.putArray("gaps").add("国行价格尚未公布");
        when(llm.chatWithoutUsage(contains("多来源研究简报"), contains("source_count"), eq(ArticleAutoContent.MODEL)))
            .thenReturn(brief.toString());

        var parsed = JSON.readTree(content.researchBriefStage("[来源1]正文 [来源2]正文", 2));
        assertEquals(1, parsed.path("confirmed_facts").size());
        assertEquals(2, parsed.path("confirmed_facts").get(0).path("sources").size());

        var invalid = JSON.createObjectNode();
        invalid.putArray("confirmed_facts").addObject()
            .put("fact", "产品于 12 月 8 日发布").putArray("sources").add(3);
        invalid.putArray("conflicts");
        invalid.putArray("new_information");
        invalid.putArray("background");
        invalid.putArray("inferences");
        invalid.putArray("gaps");
        when(llm.chatWithoutUsage(contains("多来源研究简报"), contains("source_count"), eq(ArticleAutoContent.MODEL)))
            .thenReturn(invalid.toString());
        assertThrows(HeronBusinessException.class,
            () -> content.researchBriefStage("[来源1]正文 [来源2]正文", 2));
    }

    private void stub(ObjectNode plan, ObjectNode draft, ObjectNode review) {
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL)))
            .thenReturn(plan.toString(), draft.toString(), review.toString());
        stubImages();
    }

    private void stubImages() {
        when(images.search("pexels", "desktop app")).thenReturn(List.of(image("20", "Decorative pattern"), image("21", "Desktop app")));
        when(images.search("pexels", "tablet settings")).thenReturn(List.of(image("22", "Tablet setup")));
        when(images.search("pexels", "storage sync")).thenReturn(List.of(image("23", "Storage sync settings")));
    }

    private static ObjectNode plan() {
        var plan = JSON.createObjectNode().put("category", "technology").put("viral_potential", 8)
            .put("skeleton", "清单指南")
            .put("reader", "正在用桌面和平板交替处理资料的普通用户")
            .put("promise", "判断自己这一批能不能用上桌面同步")
            .put("angle", "不是所有账号同时开放，先看设置页状态而不是版本号")
            .put("hook_fact", QUOTES.get(0))
            .put("stakes", "判断错了会白等，也可能把正常的分批开放当成故障")
            .put("counter", "看不到入口不等于功能没上线，只说明这一批还没有轮到")
            .put("ending_question", ENDING);
        var outline = plan.putArray("outline");
        for (String item : List.of("用开放事实开头", "说明分批范围", "拆解先本机后合并", "对比平板端手动开关",
            "给出检查顺序", "说明关闭同步不等于删除", "收束到设置页状态", "用边界和互动收尾")) {
            outline.add(item);
        }
        var cards = plan.putArray("evidence_cards");
        cards.addObject().put("claim", "桌面同步从12月8日起向Windows用户分批开放").put("quote", QUOTES.get(0));
        cards.addObject().put("claim", "设置页显示可体验状态，看不到说明这一批还没有轮到").put("quote", QUOTES.get(1));
        cards.addObject().put("claim", "桌面同步先本机后合并，联网后再同步").put("quote", QUOTES.get(2));
        cards.addObject().put("claim", "平板端仍然要手动打开，功能不会默认启动").put("quote", QUOTES.get(3));
        cards.addObject().put("claim", "关闭同步只影响后续同步，不影响本机已保存的修改").put("quote", QUOTES.get(4));
        cards.addObject().put("claim", "首批没有出现选项的用户不需要重装程序").put("quote", QUOTES.get(5));
        cards.addObject().put("claim", "同步时间取决于网络，原文没有承诺固定到账时间").put("quote", QUOTES.get(6));
        cards.addObject().put("claim", "公开示例不代表所有账号立即生效").put("quote", QUOTES.get(8));
        var titles = plan.putArray("title_candidates");
        titles.addObject().put("formula", "数字清单").put("text", TITLE).put("evidence_quote", QUOTES.get(0));
        titles.addObject().put("formula", "疑问悬念").put("text", "桌面同步开始开放，为什么平板端还要手动开").put("evidence_quote", QUOTES.get(3));
        titles.addObject().put("formula", "实用指南").put("text", "离线改完再联网：桌面同步的正确操作顺序").put("evidence_quote", QUOTES.get(2));
        titles.addObject().put("formula", "反转结论").put("text", "不是所有账号都能用：桌面同步的三个状态").put("evidence_quote", QUOTES.get(1));
        titles.addObject().put("formula", "对比站队").put("text", "桌面同步和平板同步，差的不是一个开关").put("evidence_quote", QUOTES.get(3));
        titles.addObject().put("formula", "情绪共鸣").put("text", "等不到桌面同步入口的人，先别急着重装程序").put("evidence_quote", QUOTES.get(5));
        var intents = plan.putArray("image_intents");
        intents.addObject().put("section", 1).put("role", "scene").put("query", "desktop app").put("caption_hint", "资料图：桌面程序界面");
        intents.addObject().put("section", 3).put("role", "contrast").put("query", "tablet settings").put("caption_hint", "资料图：平板设置页面");
        intents.addObject().put("section", 5).put("role", "data").put("query", "storage sync").put("caption_hint", "资料图：同步设置页面");
        return plan;
    }

    private static ObjectNode draft() {
        var draft = JSON.createObjectNode().put("title", TITLE).put("category", "technology")
            .put("title_formula", "数字清单").put("hook_type", "fact");
        var parts = draft.putArray("paragraphs");
        for (int i = 0; i < PARAGRAPHS.size(); i++) {
            var part = parts.addObject().put("text", PARAGRAPHS.get(i)).put("card", i + 1);
            if (i == 0) part.put("image_query", "desktop app");
            if (i == 2) part.put("image_query", "tablet settings");
            if (i == 4) part.put("image_query", "storage sync");
        }
        return draft;
    }

    private static ObjectNode review() {
        var response = JSON.createObjectNode().put("pass", true).put("title_quote", QUOTES.get(0)).put("cover_paragraph", 1);
        var quotes = response.putArray("paragraph_quotes");
        for (int i = 0; i < PARAGRAPHS.size(); i++) {
            quotes.add(i == PARAGRAPHS.size() - 1
                ? QUOTES.get(7) + " " + QUOTES.get(8)
                : QUOTES.get(i));
        }
        var chosen = response.putArray("images");
        chosen.addObject().put("paragraph", 1).put("option", 2).put("caption", "资料图：桌面程序界面");
        chosen.addObject().put("paragraph", 3).put("option", 1).put("caption", "资料图：平板设置页面");
        chosen.addObject().put("paragraph", 5).put("option", 1).put("caption", "资料图：同步设置页面");
        var quality = response.putObject("quality");
        quality.put("hook", 9).put("clarity", 8).put("specificity", 8).put("insight", 8)
            .put("emotional_pull", 7).put("readability", 9).put("platform_fit", 9).put("ai_smell", 1)
            .put("comment", "信息具体，结构清楚");
        quality.putArray("must_fix");
        return response;
    }

    private static ArticleImageSources.Candidate image(String id, String title) {
        return new ArticleImageSources.Candidate("pexels", id, title, "Author", "PEXELS", URI.create("https://www.pexels.com/photo/" + id + "/"));
    }

    private static NewsArticleBody body(boolean full) {
        return new NewsArticleBody("https://example.test/news", LocalDateTime.now(),
            full ? "<article>" + SOURCE + "</article>" : "<nav>只有标题</nav>", "a".repeat(64));
    }
}
