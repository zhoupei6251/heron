package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.article.claim.ArticleClaimCompiler;
import org.dromara.heron.intake.profile.AccountProfileService;
import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.assertj.core.api.Assertions.assertThat;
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
        QUOTES.get(0) + "对普通用户来说，判断标准很直接：打开设置页，看有没有桌面同步入口。先看设置页，再确认自己是否在首批范围，别在论坛里找版本号。",
        QUOTES.get(1) + "先打开设置页核对状态，再判断自己是否在首批范围。同一批次里，桌面端和平板端的显示也可能不同步，所以先以当前设备的设置页为准。如果设置页一直没有状态，先按官方建议保持原有使用习惯，等下一批开放，不必为了试一次去改系统设置。",
        QUOTES.get(2) + "如果你经常在飞机上改资料，这个顺序很重要。断网时不必停下来等同步，先保存本机修改，等联网后再看另一台设备。把联网状态与本机修改分开检查，问题出在哪个环节会更清楚。少一步核对，就容易把先后顺序当成功能故障。联网后再对照另一台设备，顺序不会乱。",
        QUOTES.get(3) + "平板端多一步手动开关，少一步检查就可能以为功能坏了。别把两个状态混在一起：桌面端是分批开放，平板端是手动开关。如果平板端没有开关，先确认功能是否已经推到这台设备。两条路径的检查点不一样，先看开关，再看联网状态，别用桌面端的经验去猜平板端。",
        QUOTES.get(4) + "关闭同步和删除本机资料是两件事，官方没有要求用删除来解决问题。如果只是暂时不用同步，关闭开关即可，不必动本机已经保存的内容，也不必清理缓存。关闭之后，本机已经保存的修改仍然在，不会因为关闭同步被清空。",
        QUOTES.get(5) + "把开关状态、联网情况和本机修改分开看，更容易看出卡在哪一环。这一步不需要新账号，也不需要改系统设置。先做最容易确认的两步，再考虑别的可能，比反复卸载客户端省事得多。换账号不会让开放提前，只会让本机多一份记录。",
        QUOTES.get(6) + "已经在用的人，先在一台设备上打开同步，确认另一台能看到同一条修改。如果设置页一直没有状态，先按原来的用法继续，等下一批再试，别为了碰运气去换账号，也别反复退出重登。",
        QUOTES.get(7) + "没有看到入口的用户，不必反复检查，等下一次设置页更新即可。账号登录状态和客户端版本都会影响入口显示。如果身边有人已经看到入口，也不必借用对方账号。自己的账号状态要在自己的设置页里确认。借来的账号说明不了自己的状态，还会把两边的记录混在一起。",
        QUOTES.get(8) + " 没有看到选项时，先确认登录的是常用账号，再等设置页更新。如果两台设备显示的状态不同，先等同步完成，再重新打开设置页确认，不要在两边来回切换，切换太快只会看到中间状态。",
        "检查的顺序可以先固定下来：先看开关状态，再看联网情况，最后一并对照本机修改。同步过程中不要强制关闭客户端，等状态变为已完成再操作，中途退出会让上传从一半重新开始，之前等的时间也要重新算。",
        "别急着换设备，也别反复卸载客户端或退出账号，先把这三步核对一遍。论坛里流传的开放时间表没有官方来源，按它调整自己的操作只会白等。设置页才是判断批次最直接的入口，看到什么就按什么判断。顺序一旦固定，排查时就不用凭记忆比对，也不容易被别人晒出的截图带偏。",
        "已经保存的修改不会因为换设备消失，先把顺序走完再决定下一步。看到入口的时间有先后，不代表功能坏了，开放名单是按批次推进的。先后顺序本来就不一样，先把自己这一批确认清楚。论坛消息更新快，但开放时间只以设置页显示为准，看到入口再判断自己这一批是否覆盖到。",
        "如果设置页一直停在加载中，先检查网络，再重新打开设置页。连续点击开关不会加快开放，只会让页面停在加载状态。等一会儿再刷新通常就能看到最新状态，也能排除网络本身的问题。如果接收方长时间没有变化，先确认两台设备登录的是同一个常用账号，再看网络是否稳定。",
        "平板端和桌面端的入口显示时间可能不一样，先看当前设备，再去对照另一台设备。两条路径各自核对，比混在一起判断更清楚，也不容易把正常的分批开放当成故障。如果刷新几次仍然没有入口，可以先继续用手头的方式工作，等下一次更新再看，不必反复卸载。",
        "断网期间保存的修改不会丢，联网后按先本机、后合并的顺序处理。如果两台设备同时改同一份内容，合并会多花一轮时间，先把一边处理完再切换到另一边。两边的差异往往来自开放顺序，而不是功能本身，先按各自的页面状态判断会更稳妥。",
        "看到入口之前不用改系统设置，也不用删除本机记录。先确认客户端版本和登录状态，这两项确认过，再判断是不是这一批还没覆盖到你。文件不会因为切换设备被覆盖，前提是先处理完一边再切换，避免同一份内容出现两个版本。",
        "把每一步的结果记下来，再对比就知道差在哪一环。同步状态从同步中变为已完成，才表示上传结束。中途看到的中间状态不能当成最终结果，等状态走完再下判断，也比凭感觉更可靠。客户端版本过低时入口不会显示，登录状态失效时页面也不会更新，这两项优先确认。",
        "状态没更新时不要急着切换设备，等同步完成再重新打开页面确认。先确认入口有没有出现，再看两台设备的结果是否一致，单看一边的状态还看不出全貌。如果状态停在已完成但另一台设备没有内容，先重新打开页面加载一次，再判断是不是同步范围的问题。" + ENDING);
    /** 每段绑定的证据卡序号；一张卡展开一到两段，卡号递增不倒退。 */
    private static final List<Integer> CARDS = List.of(1, 2, 3, 4, 5, 6, 7, 7, 8, 8, 8, 8, 8, 8, 8, 8, 8, 8);
    private static final String TITLE = "12月8日起桌面同步开放，首批用户怎么判断";
    private static final String PLAIN_SENTENCE = "把开关状态、联网情况和本机修改分开看，更容易看出卡在哪一环。";
    private static final String NUMBERED_SENTENCE = "把开关状态、联网情况和本机修改分开看，450 天内更容易看出卡在哪一环。";

    private final OpenAiModelClient llm = mock(OpenAiModelClient.class);
    private final ArticleImageSources images = mock(ArticleImageSources.class);
    private final ArticleAutoContent content = new ArticleAutoContent(llm, images);

    @Test
    void refusesTopicOnlyOrUnapprovedModelBeforeCallingIt() {
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        assertThrows(HeronBusinessException.class, () -> content.generate("题", body(false), "article", "pexels"));
        when(llm.modelName()).thenReturn("different/model");
        assertThrows(HeronBusinessException.class, () -> content.generate("题", body(true), "article", "pexels"));
        verify(llm, never()).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    @Test
    void planDraftAndReviewProduceAQualityCheckedArticle() {
        stub(plan(), draft(), review());
        var result = generate();
        assertEquals(18, result.article().path("paragraphs").size());
        assertFalse(result.article().path("paragraphs").path(1).has("image"));
        assertEquals("21", result.picks().get("1").id());
        assertEquals(6, result.picks().size());
        assertEquals(6, result.picks().values().stream().distinct().count());
        assertEquals("2", result.article().path("cover_asset_id").asString());
        assertNotEquals(result.picks().get("1"), result.picks().get("2"));
        // 图注由渲染层统一加“资料图：”前缀，成稿里不能再带，否则预览页会出现“资料图：资料图：”。
        assertEquals("桌面程序界面", result.article().path("paragraphs").path(0).path("image").path("caption").asString());
        assertEquals(QUOTES.get(0), result.reviewQuote());
        assertEquals("A", result.qualityReport().path("scores").path("grade").asString());
        assertTrue(result.qualityReport().path("scores").path("combined").asInt() >= ArticleQualityGate.THRESHOLD);
        verify(llm).chatWithoutUsage(contains("选题与结构策划"), contains("body"), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(llm).chatWithoutUsage(contains("输出契约"), argThat(payload -> payload.contains("brief") && payload.contains("body")), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(llm).chatWithoutUsage(contains("paragraph_quotes"), argThat(payload -> payload.contains("Tablet setup")
            && payload.contains("Storage sync settings")), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    /** 篇幅由素材决定：策划没给目标时按卡数补一个，并且落在格式区间内。 */
    @Test
    void planFreezesBodyTargetFromEvidenceCardCount() {
        var plan = plan();
        plan.remove("body_target");
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan.toString());

        var planned = content.planStage("同步功能开始开放", SOURCE, null, null, null, null);

        // 8 张卡 × 300 字 = 2400，落在标准档案 1800-3000 内。
        assertEquals(2400, planned.plan().path("body_target").asInt());
    }

    /** 增量必须挂到真实存在、且靠前的证据卡上；挂在后段等于读者看不到。 */
    @Test
    void planRejectsDeltaThatMissesTheOpeningCards() {
        var plan = plan();
        var delta = plan.putArray("delta");
        delta.addObject().put("point", "同题报道只说了开放，没说分批顺序").put("card", 7);
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan.toString(), plan.toString(), plan.toString(), plan.toString());

        var error = assertThrows(HeronBusinessException.class,
            () -> content.planStage("同步功能开始开放", SOURCE, null, null, null, null));

        assertEquals("article_auto_plan", error.getCode());
        assertTrue(error.getMessage().contains("至少一条 delta 要落在前 2 张证据卡上"));
    }

    /** delta 的卡号只认整数或纯数字串；旧字段 claim 仍可读，但填成断言文本时交给闸报错，不从文本里猜。 */
    @Test
    void deltaCardReadsIntegerAndLegacyFieldButNotClaimText() {
        assertEquals(2, ArticlePlanner.deltaCard(JSON.createObjectNode().put("card", 2)));
        assertEquals(3, ArticlePlanner.deltaCard(JSON.createObjectNode().put("card", " 3 ")));
        assertEquals(1, ArticlePlanner.deltaCard(JSON.createObjectNode().put("claim", 1)));
        assertEquals(0, ArticlePlanner.deltaCard(JSON.createObjectNode().put("claim", "同步功能分批开放")));
        assertEquals(0, ArticlePlanner.deltaCard(JSON.createObjectNode().put("card", "第2张")));
    }

    /** 结构修复整篇重写后，段里的数字只属于另一张卡时改绑那张卡；对不上就不动，交给数字闸。 */
    @Test
    void rebindsCardWhenNumbersBelongToAnotherCard() {
        var plan = JSON.createObjectNode();
        var cards = plan.putArray("evidence_cards");
        cards.addObject().put("claim", "额度提高").put("quote", "新套餐额度提升到原来的三倍，按天重置。");
        cards.addObject().put("claim", "持续模式").put("quote", "每道题最多给 24 小时，得分从 67.3% 提升到 78.5%。");

        var draft = JSON.createObjectNode();
        var paragraphs = draft.putArray("paragraphs");
        paragraphs.addObject().put("card", 1).put("text", "套餐额度是三倍，按天重置。");
        // 误绑在卡 1 上，但数字只出现在卡 2。
        paragraphs.addObject().put("card", 1).put("text", "每道题最多给 24 小时，得分从 67.3% 提升到 78.5%。");
        // 两张卡都撑不住的数字保持原绑，交给闸。
        paragraphs.addObject().put("card", 1).put("text", "某处出现了 9999 这个原文没有的数字。");

        ArticleDrafter.rebindCardsByNumbers(draft, plan);

        assertEquals(1, paragraphs.get(0).path("card").asInt());
        assertEquals(2, paragraphs.get(1).path("card").asInt());
        assertEquals(1, paragraphs.get(2).path("card").asInt());
    }

    /** 修复回显请求体时不能当成策划案：连续两轮拿不到案就具名退稿，而不是报「字段全空」。 */
    @Test
    void planRepairThatEchoesTheRequestIsRejectedByName() {
        var invalid = plan();
        invalid.remove("title_candidates");
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(invalid.toString(), "{\"body\":\"x\",\"brief\":{},\"issues\":[]}",
                "{\"body\":\"x\",\"brief\":{},\"issues\":[]}");

        var error = assertThrows(HeronBusinessException.class,
            () -> content.planStage("同步功能开始开放", SOURCE, null, null, null, null));

        assertEquals("article_auto_plan_repair_empty", error.getCode());
        assertTrue(error.getMessage().contains("未返回策划案"));
    }

    /**
     * 整稿结构修复若把正文压到篇幅下限以下，保留原稿按原问题重判：
     * 否则「修结构」会把稿子改短，下一轮的拒绝理由从段落问题变成篇幅问题，修不回原稿。
     */
    @Test
    void wholeDraftShapeRepairShorterThanTheFloorKeepsTheOriginal() {
        ObjectNode tooLong = draft();
        var paragraph = (ObjectNode) tooLong.path("paragraphs").get(2);
        paragraph.put("text", paragraph.path("text").asString() + "补充一句。".repeat(60));
        // 段数变了的整稿重写：落进整稿修复分支，而不是按段号回填。
        ObjectNode shrunken = draft();
        for (var part : shrunken.withArray("paragraphs")) {
            ((ObjectNode) part).put("text", "这一句被压得很短。");
        }
        shrunken.withArray("paragraphs").remove(8);
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan().toString(), tooLong.toString(), shrunken.toString());
        stubImages();

        var planned = content.planStage("同步功能开始开放", SOURCE, null, null, null, null);

        var error = assertThrows(org.dromara.heron.domain.HeronBusinessException.class,
            () -> content.draftStage("同步功能开始开放", body(true), planned));
        // 丢弃压短的整稿后，下一轮读到的仍是原稿的 459 字段落问题；
        // 没有守卫时第二轮报的是被压成 9 字的整篇，这里能区分两条路径。
        assertTrue(error.getMessage().contains("第 3 段长度 459 字"),
            "放弃压短的整稿后应按原段落问题重判：" + error.getMessage());
    }
    /** 修复稿回填的 card 不作依据：只取 text，段卡仍按原文绑定，否则一处回填偏差就整篇退稿。 */
    @Test
    void draftRepairKeepsTheFrozenCardWhenTheRepairEchoesAnotherCard() {
        var draft = draft();
        var paragraph = (ObjectNode) draft.path("paragraphs").get(2);
        paragraph.put("text", paragraph.path("text").asString().replace("这个顺序很重要", "这个顺序必然重要"));
        var repaired = draft();
        ((ObjectNode) repaired.path("paragraphs").get(2)).put("card", 99);
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan().toString(), draft.toString(), repaired.toString());
        stubImages();

        var planned = content.planStage("同步功能开始开放", SOURCE, null, null, null, null);
        var fixedDraft = content.draftStage("同步功能开始开放", body(true), planned);

        var fixed = fixedDraft.path("paragraphs").get(2);
        assertEquals(3, fixed.path("card").asInt());
        assertEquals(PARAGRAPHS.get(2), fixed.path("text").asString());
    }

    @Test
    void visualAcquireDropsCandidatesThatDoNotMentionTheSubject() throws Exception {
        var oneImage = JSON.createObjectNode().put("title", TITLE);
        oneImage.putArray("paragraphs").addObject()
            .put("text", "英伟达确认 RTX Spark 可以用更大的机箱，OEM 厂商自行决定尺寸。")
            .put("card", 1).put("image_query", "desktop computer case");
        when(images.search("pexels", "desktop computer case")).thenReturn(List.of(
            image("99", "File:VIA ARTiGO A1100 Top Open (4533819685).jpg"),
            image("21", "RTX Spark desktop computer case"),
            image("22", "Tuniq Tower 120 Installed")));

        var method = ArticleAutoContent.class.getDeclaredMethod("buildOffers", JsonNode.class, String.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        var offers = (Map<Integer, List<ArticleImageSources.Candidate>>) method.invoke(content, oneImage, "pexels");

        assertEquals(List.of("21"), offers.get(1).stream().map(ArticleImageSources.Candidate::id).toList());
    }

    @Test
    void visualAcquireKeepsGenericCandidatesWhenNothingMentionsTheSubject() throws Exception {
        var oneImage = JSON.createObjectNode().put("title", TITLE);
        oneImage.putArray("paragraphs").addObject()
            .put("text", "英伟达确认 RTX Spark 可以用更大的机箱，OEM 厂商自行决定尺寸。")
            .put("card", 1).put("image_query", "desktop computer case");
        when(images.search("pexels", "desktop computer case")).thenReturn(List.of(
            image("99", "File:VIA ARTiGO A1100 Top Open (4533819685).jpg"),
            image("22", "Tuniq Tower 120 Installed")));

        var method = ArticleAutoContent.class.getDeclaredMethod("buildOffers", JsonNode.class, String.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        var offers = (Map<Integer, List<ArticleImageSources.Candidate>>) method.invoke(content, oneImage, "pexels");

        assertEquals(List.of("99", "22"), offers.get(1).stream().map(ArticleImageSources.Candidate::id).toList());
    }

    @Test
    void visualAcquireAccumulatesCandidatesFromFallbackQueriesWithoutDownloading() throws Exception {
        var oneImage = JSON.createObjectNode().put("title", TITLE);
        oneImage.putArray("paragraphs").addObject()
            .put("text", PARAGRAPHS.get(0)).put("card", 1).put("image_query", "phone certification document");
        when(images.search("pexels", "phone certification document")).thenReturn(List.of(image("99", "Labor delivery")));
        when(images.search("pexels", "office document")).thenReturn(List.of(image("21", "Office document")));

        var method = ArticleAutoContent.class.getDeclaredMethod("buildOffers", JsonNode.class, String.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        var offers = (Map<Integer, List<ArticleImageSources.Candidate>>) method.invoke(content, oneImage, "pexels");

        assertEquals(List.of("99", "21"), offers.get(1).stream().map(ArticleImageSources.Candidate::id).toList());
        // visual 不做下载：Wikimedia 按请求数限流，下载核验留到 audit 选图。
        verify(images, never()).load(anyString(), anyString());
    }

    @Test
    void visualAcquireFallsBackToNextProviderWhenFirstHasNoCandidate() throws Exception {
        var oneImage = JSON.createObjectNode().put("title", TITLE);
        oneImage.putArray("paragraphs").addObject()
            .put("text", "普通用户需要先确认设备状态。").put("card", 1).put("image_query", "desktop computer case");
        when(images.search("pixabay", "desktop computer case")).thenReturn(List.of());
        when(images.search("openverse", "desktop computer case"))
            .thenReturn(List.of(candidate("openverse", "21", "Desktop computer case")));

        var method = ArticleAutoContent.class.getDeclaredMethod("buildOffers", JsonNode.class, String.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        var offers = (Map<Integer, List<ArticleImageSources.Candidate>>) method.invoke(content, oneImage, "pixabay,openverse");

        assertEquals("21", offers.get(1).getFirst().id());
        assertEquals("openverse", offers.get(1).getFirst().provider());
        verify(images).search("pixabay", "desktop computer case");
        verify(images).search("openverse", "desktop computer case");
    }

    @Test
    void visualAcquireStopsAtFirstProviderWithCandidates() throws Exception {
        var oneImage = JSON.createObjectNode().put("title", TITLE);
        oneImage.putArray("paragraphs").addObject()
            .put("text", "普通用户需要先确认设备状态。").put("card", 1).put("image_query", "desktop computer case");
        when(images.search("pixabay", "desktop computer case"))
            .thenReturn(List.of(candidate("pixabay", "21", "Desktop computer case")));
        when(images.search("openverse", "desktop computer case"))
            .thenReturn(List.of(candidate("openverse", "22", "Desktop computer case")));

        var method = ArticleAutoContent.class.getDeclaredMethod("buildOffers", JsonNode.class, String.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        var offers = (Map<Integer, List<ArticleImageSources.Candidate>>) method.invoke(content, oneImage, "pixabay,openverse");

        assertEquals("21", offers.get(1).getFirst().id());
        assertEquals("pixabay", offers.get(1).getFirst().provider());
        verify(images, never()).search("openverse", "desktop computer case");
    }

    @Test
    void visualAcquireDoesNotFallbackWhenPrimaryKeyIsMissing() throws Exception {
        var oneImage = JSON.createObjectNode().put("title", TITLE);
        oneImage.putArray("paragraphs").addObject()
            .put("text", "普通用户需要先确认设备状态。").put("card", 1).put("image_query", "desktop computer case");
        when(images.search("pixabay", "desktop computer case"))
            .thenThrow(new HeronBusinessException(503, "article_pixabay_not_configured", "尚未配置 PIXABAY_API_KEY"));

        var method = ArticleAutoContent.class.getDeclaredMethod("buildOffers", JsonNode.class, String.class);
        method.setAccessible(true);
        var cause = assertThrows(java.lang.reflect.InvocationTargetException.class,
            () -> method.invoke(content, oneImage, "pixabay,openverse")).getCause();

        assertEquals("article_pixabay_not_configured",
            assertInstanceOf(HeronBusinessException.class, cause).getCode());
        verify(images, never()).search(eq("openverse"), anyString());
    }

    @Test
    void providerChainParsingNormalizesAndRejectsUnknownValues() {
        assertEquals(List.of("pixabay", "openverse"), ArticleAutoContent.imageProviders(" Pixabay, OPENVERSE "));
        assertEquals(List.of("pixabay", "openverse"),
            ArticleAutoContent.imageProviders("pixabay,openverse,pixabay"));
        var unknown = assertThrows(HeronBusinessException.class,
            () -> ArticleAutoContent.imageProviders("pixabay,flickr"));
        assertEquals("article_image_input", unknown.getCode());
        assertEquals("article_image_input",
            assertThrows(HeronBusinessException.class, () -> ArticleAutoContent.imageProviders(" ")).getCode());
    }

    @Test
    void pixabayLicenseMapsToLicensedRights() throws Exception {
        var method = ArticleAutoContent.class.getDeclaredMethod("rightsStatus", String.class);
        method.setAccessible(true);
        assertEquals("LICENSED", method.invoke(null, "PIXABAY"));
    }

    @Test
    void unsupportedClaimsBecomeParagraphRepairTargets() throws Exception {
        var document = org.dromara.heron.article.claim.ArticleDocument.fromLegacy(draft());
        var snapshot = new org.dromara.heron.article.claim.EvidenceSnapshot(
            "heron-evidence-snapshot/2", "s", "https://example.test/news", "", SOURCE,
            List.of(new org.dromara.heron.article.claim.EvidenceSnapshot.EvidenceSegment("s1", 0, 0, SOURCE.length(), SOURCE, "")));
        var ledger = new org.dromara.heron.article.claim.ClaimLedger(null, List.of(
            org.dromara.heron.article.claim.ArticleClaim.unsupported("c1", "p3", "NUMBER", "450 天", "NORMAL", "数字无法定位"),
            org.dromara.heron.article.claim.ArticleClaim.unsupported("c2", "p5", "QUOTE", "只换电池", "NORMAL", "引语无法定位"),
            org.dromara.heron.article.claim.ArticleClaim.unsupported("c3", "p2", "BLOCK_COVERAGE", "覆盖不足", "NORMAL", "覆盖"),
            org.dromara.heron.article.claim.ArticleClaim.supported("c4", "p1", "NUMBER", "12", "NORMAL", List.of())),
            List.of(), 1, 3, 1, 8);
        var gate = new org.dromara.heron.article.claim.ArticleClaimGate.Report(false, List.of("x"), List.of(), 1, 3, 1, 8);
        var compiled = new ArticleClaimCompiler.Compiled(document, snapshot, ledger, gate);

        var method = ArticleAutoContent.class.getDeclaredMethod("claimRepairTargets", ArticleClaimCompiler.Compiled.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        var targets = (List<Object>) method.invoke(null, compiled);

        assertEquals(2, targets.size(), "块级覆盖 Claim 不应驱动改写");
        for (int i = 0; i < targets.size(); i++) {
            int expected = i == 0 ? 3 : 5;
            var paragraph = targets.get(i).getClass().getDeclaredMethod("paragraph");
            paragraph.setAccessible(true);
            assertEquals(expected, paragraph.invoke(targets.get(i)));
            var reason = targets.get(i).getClass().getDeclaredMethod("reason");
            reason.setAccessible(true);
            assertTrue(reason.invoke(targets.get(i)).toString().contains("无据 Claim"));
        }
    }

    @Test
    void styleGateSlopOnlyFailureRepairsParagraphsAndReaudits() {
        var original = draftWithStyleSlop();
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(review().toString(),
                JSON.createObjectNode().put("text", PARAGRAPHS.get(1)).toString(),
                JSON.createObjectNode().put("text", PARAGRAPHS.get(2)).toString(),
                JSON.createObjectNode().put("text", PARAGRAPHS.get(3)).toString(),
                review().toString());

        var result = auditContent(original, List.of(SOURCE));

        var reviews = ArgumentCaptor.forClass(String.class);
        verify(llm, times(2)).chatWithoutUsage(contains("paragraph_quotes"), reviews.capture(),
            eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        assertEquals(original, JSON.readTree(reviews.getAllValues().getFirst()).path("draft"));
        assertEquals(draft(), JSON.readTree(reviews.getAllValues().getLast()).path("draft"));
        var payloads = ArgumentCaptor.forClass(String.class);
        verify(llm, times(3)).chatWithoutUsage(contains("单段编辑修订"), payloads.capture(),
            eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        assertEquals(List.of(2, 3, 4), payloads.getAllValues().stream()
            .map(payload -> JSON.readTree(payload).path("paragraph").asInt()).toList());
        assertTrue(payloads.getAllValues().stream()
            .allMatch(payload -> JSON.readTree(payload).path("issue").asString().contains("文体闸命中")));
        var repair = result.qualityReport().path("local_repairs").get(0);
        assertEquals("EDITORIAL", repair.path("kind").asString());
        assertEquals(3, repair.path("paragraphs").size());
        verify(images, never()).search(anyString(), anyString());
    }

    @Test
    void styleGateSlopRepairStopsWhenSameHitsRemain() {
        var original = draftWithStyleSlop();
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(review().toString(),
                JSON.createObjectNode().put("text", "这意味着" + PARAGRAPHS.get(1)).toString(),
                JSON.createObjectNode().put("text", "这意味着" + PARAGRAPHS.get(2)).toString(),
                JSON.createObjectNode().put("text", "这意味着" + PARAGRAPHS.get(3)).toString(),
                review().toString());

        var failure = assertThrows(HeronBusinessException.class, () -> auditContent(original, List.of(SOURCE)));

        assertEquals("article_auto_claim_gate", failure.getCode());
        assertTrue(failure.getMessage().contains("局部修订停止"));
        assertTrue(failure.getMessage().contains("上轮修订的阻断项仍未解除"), failure.getMessage());
        verify(llm, times(2)).chatWithoutUsage(contains("paragraph_quotes"), anyString(),
            eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(llm, times(3)).chatWithoutUsage(contains("单段编辑修订"), anyString(),
            eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(images, never()).search(anyString(), anyString());
    }

    private static ObjectNode draftWithStyleSlop() {
        var draft = draft();
        for (int paragraph : List.of(2, 3, 4)) {
            var part = (ObjectNode) draft.path("paragraphs").get(paragraph - 1);
            part.put("text", "这意味着，" + part.path("text").asString());
        }
        return draft;
    }

    @Test
    void imagePickRetriesOnceAndKeepsUpstreamFailureRetryable() throws Exception {
        when(images.load("pexels", "30"))
            .thenThrow(new HeronBusinessException(502, "article_image_upstream", "图源连接失败"))
            .thenThrow(new HeronBusinessException(502, "article_image_upstream", "图源连接失败"));

        var method = ArticleAutoContent.class.getDeclaredMethod("usablePick",
            List.class, int.class, java.util.Set.class, List.class, int.class);
        method.setAccessible(true);
        var cause = assertThrows(java.lang.reflect.InvocationTargetException.class, () -> method.invoke(
            content, List.of(image("30", "USB C brick")), 1, new java.util.HashSet<String>(), new java.util.ArrayList<Long>(), 4))
            .getCause();

        assertEquals("article_image_upstream",
            assertInstanceOf(HeronBusinessException.class, cause).getCode());
        verify(images, times(2)).load("pexels", "30");
    }

    @Test
    void fallsBackToNextImageQueryWhenFirstSearchIsTransientlyUnavailable() throws Exception {
        when(images.search("pexels", "desktop app"))
            .thenThrow(new HeronBusinessException(502, "article_image_upstream", "图源连接失败"));
        when(images.search("pexels", "smartphone")).thenReturn(List.of(image("20", "Decorative pattern")));
        when(images.search("pexels", "tablet settings")).thenReturn(List.of(image("22", "Tablet setup")));
        when(images.search("pexels", "storage sync")).thenReturn(List.of(image("23", "Storage sync settings")));
        when(images.search("pexels", "sync status")).thenReturn(List.of(image("24", "Sync status panel")));

        var method = ArticleAutoContent.class.getDeclaredMethod("buildOffers", JsonNode.class, String.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        var offers = (java.util.Map<Integer, List<ArticleImageSources.Candidate>>) method.invoke(content, draft(), "pexels");

        assertEquals("20", offers.get(1).getFirst().id());
        verify(images).search("pexels", "desktop app");
        // 短段结构里多段共用同一张检索词，兜底查询会被每段各调用一次。
        verify(images, times(3)).search("pexels", "smartphone");
    }

    @Test
    void refusesAnOverlongLeadBeforeSearchingForPhotos() {
        var draft = draft();
        ((ObjectNode) draft.path("paragraphs").path(0)).put("text", "很长的开头".repeat(41));
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan().toString(), draft.toString());
        assertEquals("article_auto_contract", assertThrows(HeronBusinessException.class, this::generateNoRepair).getCode());
        verifyNoInteractions(images);
        verify(llm, times(2)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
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
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan().toString(), draft.toString());

        var error = assertThrows(HeronBusinessException.class, this::generateNoRepair);

        assertEquals("article_auto_contract", error.getCode());
        assertTrue(error.getMessage().contains("只有一个"));
        verify(llm, times(2)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verifyNoInteractions(images);
    }

    @Test
    void refusesNumericClaimMissingFromItsEvidenceAtDraftStage() {
        var draft = draft();
        var part = (ObjectNode) draft.path("paragraphs").path(3);
        part.put("text", "用户将在 450 天内陆续收到功能。" + part.path("text").asString());
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan().toString(), draft.toString(), draft.toString(), draft.toString(), review().toString());
        var error = assertThrows(HeronBusinessException.class, this::generateNoRepair);
        // 数字闸提前到成稿结构闸：不必等整篇审核再退一轮。
        assertEquals("article_auto_contract", error.getCode());
        assertTrue(error.getMessage().contains("第 4 段"));
        assertTrue(error.getMessage().contains("450"));
        verify(images, never()).search(anyString(), anyString());
    }

    @Test
    void draftRepairsAllFlaggedParagraphsTogetherWithoutAcceptingUnrelatedChanges() {
        var expected = draft();
        var broken = expected.deepCopy();
        var lead = (ObjectNode) broken.path("paragraphs").path(0);
        lead.put("text", lead.path("text").asString() + "这也是同一个判断。".repeat(5));
        for (int paragraph : List.of(2, 4)) {
            var part = (ObjectNode) broken.path("paragraphs").path(paragraph - 1);
            part.put("text", part.path("text").asString() + "需要等待 6,460 小时。");
        }
        var proposed = expected.deepCopy();
        ((ObjectNode) proposed.path("paragraphs").path(2)).put("text", "不应该接受其他段落的改动。");
        var planned = new ArticleAutoContent.PlanStage(plan(), null, "", SOURCE, SOURCE);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), any(Duration.class)))
            .thenReturn(broken.toString(), proposed.toString());

        assertEquals(expected, content.draftStage("桌面同步", body(true), planned));
        var request = ArgumentCaptor.forClass(String.class);
        verify(llm).chatWithoutUsage(contains("头条图文定向修复"), request.capture(), eq(ArticleAutoContent.MODEL),
            argThat(left -> !left.isNegative() && left.compareTo(Duration.ofMinutes(20)) <= 0));
        String issues = JSON.readTree(request.getValue()).path("issues").toString();
        // 段长下限与质量闸同源（30 字），提示词里也是 30-200、首段不超过 120。
        assertTrue(issues.contains("第 1 段") && issues.contains("30-120"));
        assertTrue(issues.contains("第 2 段") && issues.contains("第 4 段") && issues.contains("6,460"));
        assertTrue(issues.contains("正文实测") && issues.contains("已在 1800–3000 字区间"));
        assertFalse(issues.contains("不得短于原文"));
    }

    @Test
    void draftRejectsTitleNumberThatIsNotVerbatimInTheSource() {
        var draft = draft();
        draft.put("title", "桌面同步 450 天后覆盖全部用户吗");
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan().toString(), draft.toString());

        var error = assertThrows(HeronBusinessException.class, this::generateNoRepair);

        assertEquals("article_auto_contract", error.getCode());
        assertTrue(error.getMessage().contains("标题") && error.getMessage().contains("450"));
        verifyNoInteractions(images);
    }

    @Test
    void planRejectsParaphraseWrappedInChineseQuotesBeforeDrafting() {
        // 策划案里的引号会被写稿沿用；plan 阶段的转述引号必须在成稿之前就退掉。
        var plan = plan();
        ((ObjectNode) plan).put("stakes", "你随手转一句没核实的“某车出事”，可能从围观者变成被告。");
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan.toString(), plan.toString(), plan.toString());

        var error = assertThrows(HeronBusinessException.class, this::generateNoRepair);

        assertEquals("article_auto_plan", error.getCode());
        assertTrue(error.getMessage().contains("某车出事") && error.getMessage().contains("转述不要加引号"));
        verifyNoInteractions(images);
    }

    @Test
    void draftRejectsParaphraseWrappedInChineseQuotes() {
        var draft = draft();
        var part = (ObjectNode) draft.path("paragraphs").get(2);
        part.put("text", part.path("text").asString() + "官方渠道里没有“只换电池”这一项。");
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan().toString(), draft.toString());

        var error = assertThrows(HeronBusinessException.class, this::generateNoRepair);

        assertEquals("article_auto_contract", error.getCode());
        assertTrue(error.getMessage().contains("引语闸") && error.getMessage().contains("只换电池"));
        verifyNoInteractions(images);
    }

    @Test
    void titleCandidatesAreRankedByDeterministicScore() {
        var plan = plan();
        var titles = (tools.jackson.databind.node.ArrayNode) plan.path("title_candidates");
        titles.addObject().put("formula", "数字清单").put("text", "桌面同步开放后首批用户要怎么判断入口")
            .put("evidence_quote", "原文里没有这句话");

        ArticleAutoContent.rankTitleCandidates(plan, SOURCE);

        var ranked = plan.path("title_candidates");
        int previous = Integer.MAX_VALUE;
        for (int i = 0; i < ranked.size(); i++) {
            int score = ranked.get(i).path("score").asInt(-1);
            assertTrue(score >= 0, "每条候选都要带分数");
            assertTrue(score <= previous, "候选按分数降序排列");
            previous = score;
        }
        assertEquals(0, ranked.get(ranked.size() - 1).path("score").asInt(),
            "引文无法定位的候选必须是 0 分并沉到末尾");
        assertTrue(ranked.get(0).path("score").asInt() >= 75, "带数字且长度适中的标题应排在最前");
    }

    @Test
    void auditRecordsTheTitleScoreInTheQualityReport() {
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(review().toString());

        var result = auditContent(draft(), List.of(SOURCE));

        assertEquals(ArticleAutoContent.titleScore(TITLE, "数字清单", QUOTES.get(0), SOURCE),
            result.qualityReport().path("title_score").asInt());
        assertTrue(result.qualityReport().path("title_score").asInt() > 0);
    }

    @Test
    void qualityKeepsPolishAsAdviceAndLeavesThePassingArticleUnchanged() {
        var accepted = review();
        ((ObjectNode) accepted.path("quality")).putArray("polish").add("第 2 段：建议调整节奏。");
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(accepted.toString());

        var result = auditContent(draft(), List.of(SOURCE));

        assertEquals(PARAGRAPHS.get(1), result.article().path("paragraphs").get(1).path("text").asString());
        assertFalse(result.qualityReport().path("polish_applied").asBoolean());
        assertEquals("第 2 段：建议调整节奏。", result.qualityReport().at("/review/quality/polish/0").asString());
        assertTrue(result.qualityReport().path("local_repairs").isEmpty());
        verify(llm, times(1)).chatWithoutUsage(anyString(), anyString(),
            eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    @Test
    void qualityRepairsStrengthWordIntroducedByWholeDraftFallback() {
        var draftWithStrength = draft();
        ((ObjectNode) draftWithStrength.path("paragraphs").get(4)).put("text",
            PARAGRAPHS.get(4) + "这种情况下用户只能先关闭开关再处理本机内容。");
        var low = review();
        ((ObjectNode) low.path("quality")).put("readability", 5).put("clarity", 6);
        var repaired = draft();
        ((ObjectNode) repaired.path("paragraphs").get(4)).put("text", PARAGRAPHS.get(4));
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(low.toString(), repaired.toString(), review().toString());

        var result = auditContent(draftWithStrength, List.of(SOURCE));

        assertFalse(result.article().path("paragraphs").get(4).path("text").asString().contains("只能"));
        verify(llm, times(1)).chatWithoutUsage(contains("定向修复"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    @Test
    void qualityFallsBackToWholeDraftRepairOnceWhenOnlyEditorialFails() {
        var low = review();
        ((ObjectNode) low.path("quality")).put("readability", 5).put("clarity", 6);
        var repaired = draft();
        ((ObjectNode) repaired.path("paragraphs").get(0)).put("text",
            PARAGRAPHS.get(0).replace("先看设置页，再确认自己是否在首批范围，别在论坛里找版本号。",
                "先看设置页。确认自己在不在首批范围。别翻论坛找版本号。"));
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(low.toString(), repaired.toString(), review().toString());

        var result = auditContent(draft(), List.of(SOURCE));

        assertEquals(repaired.path("paragraphs").get(0).path("text").asString(),
            result.article().path("paragraphs").get(0).path("text").asString());
        verify(llm).chatWithoutUsage(contains("头条图文定向修复"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(llm, times(2)).chatWithoutUsage(contains("paragraph_quotes"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(images, never()).search(anyString(), anyString());
    }

    @Test
    void discardedRevisionCannotResubmitTheUnchangedArticleForANewScore() {
        var low = review();
        ((ObjectNode) low.path("quality")).put("readability", 5).put("clarity", 6);
        var shrunken = draft();
        for (JsonNode paragraph : shrunken.path("paragraphs")) {
            ((ObjectNode) paragraph).put("text", "太短的一段。");
        }
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(low.toString(), shrunken.toString(), review().toString());

        var error = assertThrows(HeronBusinessException.class, () -> auditContent(draft(), List.of(SOURCE)));

        assertEquals("article_auto_quality", error.getCode());
        assertTrue(error.getMessage().contains("没有有效修改"));
        verify(llm, times(2)).chatWithoutUsage(anyString(), anyString(),
            eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    @Test
    void refusesImageChoiceOutsideTheOfferedSlot() {
        var review = review();
        ((ObjectNode) review.path("images").path(0)).put("option", 8);
        stub(plan(), draft(), review);
        assertEquals("article_auto_image_review", assertThrows(HeronBusinessException.class, this::generateNoRepair).getCode());
    }

    /**
     * 审稿把图选在没有候选的段：丢掉这个选择，按有图段落补齐。
     * 这与越界图号不同——不会发出别的图，不值得为它报废整篇。
     */
    @Test
    void imageChoiceOnAParagraphWithoutOffersIsSkippedNotFatal() {
        var review = review();
        ((ObjectNode) review.path("images").path(1)).put("paragraph", 2);
        stub(plan(), draft(), review);

        var result = generate();

        // 被跳过的那次选择不落到第 3 段；已有的 1/5/8/9 四段配图仍照常成稿。
        assertTrue(result.article().path("paragraphs").get(2).path("image").isMissingNode(),
            "第 3 段没有候选图，不应凭空补一张");
        assertTrue(result.article().path("paragraphs").get(1).path("image").isMissingNode());
        assertFalse(result.article().path("paragraphs").get(0).path("image").isMissingNode());
        assertFalse(result.article().path("paragraphs").get(4).path("image").isMissingNode());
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
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan().toString(), draft().toString(), bad.toString(), draft().toString(), review().toString());
        stubImages();
        var result = generate();
        assertEquals(18, result.article().path("paragraphs").size());
        assertTrue(result.qualityReport().path("scores").path("pass").asBoolean());
        verify(llm, times(5)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(llm).chatWithoutUsage(contains("定向修复"), contains("开头不够具体"), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    @Test
    void qualityEditorialRepairReturnsOnlyTheTargetParagraphAndReauditsTheWholeDraft() {
        var original = draft();
        var rejection = review();
        var scores = (ObjectNode) rejection.path("quality");
        scores.put("hook", 2);
        scores.putObject("repair_target").put("paragraph", 2).put("reason", "第二段没有兑现开头的判断");
        String revised = PARAGRAPHS.get(1).replace("先打开设置页核对状态，再判断自己是否在首批范围。",
            "看完首批范围，再打开设置页确认账号状态。");
        var expected = original.deepCopy();
        ((ObjectNode) expected.path("paragraphs").get(1)).put("text", revised);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(rejection.toString(), JSON.createObjectNode().put("text", revised).toString(), review().toString());

        var result = auditContent(original, List.of(SOURCE));

        var reviews = ArgumentCaptor.forClass(String.class);
        verify(llm, times(2)).chatWithoutUsage(contains("paragraph_quotes"), reviews.capture(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        assertEquals(expected, JSON.readTree(reviews.getAllValues().getLast()).path("draft"));
        verify(llm).chatWithoutUsage(contains("单段编辑修订"), argThat(payload -> !JSON.readTree(payload).has("draft")
            && JSON.readTree(payload).path("paragraph").asInt() == 2), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        assertEquals("EDITORIAL", result.qualityReport().path("local_repairs").get(0).path("kind").asString());
        verify(images, never()).search(anyString(), anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"wrong-paragraph", "duplicate-sentence", "missing-evidence", "duplicate-evidence",
        "overlapping-patches", "no-change", "partial-sentence", "multiple-sentences", "title"})
    void qualityDoesNotInferAnEditorialRepairFromTheWeakestParagraphAlone() {
        var rejection = review();
        ((ObjectNode) rejection.path("quality")).put("hook", 2).put("weakest_paragraph", 2);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class))).thenReturn(rejection.toString());

        var failure = assertThrows(HeronBusinessException.class, () -> auditContent(draft(), List.of(SOURCE)));

        assertEquals("article_auto_quality", failure.getCode());
        assertTrue(failure.getMessage().contains("局部修订停止"));
        verify(llm).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    @Test
    void qualityRepairsAnUnsupportedNumberInOneSentenceAndReauditsTheWholeDraft() {
        var original = draftWithUnsupportedNumber();
        var expected = draft();
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(review().toString(), JSON.createObjectNode().put("text", PLAIN_SENTENCE).toString(), review().toString());

        var result = auditContent(original, List.of(SOURCE));

        var reviews = ArgumentCaptor.forClass(String.class);
        verify(llm, times(2)).chatWithoutUsage(contains("paragraph_quotes"), reviews.capture(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        assertEquals(original, JSON.readTree(reviews.getAllValues().getFirst()).path("draft"));
        assertEquals(expected, JSON.readTree(reviews.getAllValues().getLast()).path("draft"));
        verify(llm).chatWithoutUsage(contains("单句数字修订"), argThat(payload -> {
            var input = JSON.readTree(payload);
            return !input.has("draft") && input.path("paragraph").asInt() == 6
                && input.path("sentence").asString().equals(NUMBERED_SENTENCE)
                && input.path("unsupported_numbers").toString().contains("450");
        }), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        var repair = result.qualityReport().path("local_repairs").get(0);
        assertEquals("NUMBER", repair.path("kind").asString());
        assertEquals(6, repair.path("paragraphs").get(0).asInt());
        assertTrue(result.qualityReport().path("scores").path("pass").asBoolean());
        verify(images, never()).search(anyString(), anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"keeps-number", "multiple-sentences", "no-change"})
    void qualityStopsWhenTheNumberRepairDoesNotRemoveTheUnsupportedNumber(String invalid) {
        String after = switch (invalid) {
            case "keeps-number" -> "把开关状态、联网情况和本机修改分开看，450 天后更容易看出卡在哪一环。";
            case "multiple-sentences" -> "把开关状态、联网情况和本机修改分开看。先看本机修改。";
            case "no-change" -> NUMBERED_SENTENCE;
            default -> throw new AssertionError(invalid);
        };
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(review().toString(), JSON.createObjectNode().put("text", after).toString());

        var failure = assertThrows(HeronBusinessException.class, () -> auditContent(draftWithUnsupportedNumber(), List.of(SOURCE)));

        assertEquals("article_auto_review_rejected", failure.getCode());
        assertTrue(failure.getMessage().contains("局部修订停止"));
        assertTrue(failure.getMessage().contains("第 6 段数字或日期缺少原文支持"));
        verify(llm).chatWithoutUsage(contains("paragraph_quotes"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(llm).chatWithoutUsage(contains("单句数字修订"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verifyNoMoreInteractions(llm);
        verify(images, never()).search(anyString(), anyString());
    }

    @Test
    void qualityRepairsReviewMustFixItemsParagraphByParagraphAndReaudits() {
        var original = draft();
        String revised2 = PARAGRAPHS.get(1).replace("先打开设置页核对状态，再判断自己是否在首批范围。",
            "看完首批范围，再打开设置页确认账号状态。");
        String revised3 = PARAGRAPHS.get(2).replace("把联网状态与本机修改分开检查，问题出在哪个环节会更清楚。",
            "联网状态和本机修改分开看，问题更容易定位。");
        var expected = original.deepCopy();
        ((ObjectNode) expected.path("paragraphs").get(1)).put("text", revised2);
        ((ObjectNode) expected.path("paragraphs").get(2)).put("text", revised3);
        var rejection = reviewRejection(List.of(
            "第 2 段开头与结尾重复，删掉重复判断。",
            "第 3 段把第 6 段才有的电池事实提前用了，删掉这个例子。",
            "通篇路标句太多，改用数字开头。"));
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class))).thenReturn(
            rejection.toString(), JSON.createObjectNode().put("text", revised2).toString(),
            JSON.createObjectNode().put("text", revised3).toString(), review().toString());

        var result = auditContent(original, List.of(SOURCE));

        var reviews = ArgumentCaptor.forClass(String.class);
        verify(llm, times(2)).chatWithoutUsage(contains("paragraph_quotes"), reviews.capture(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        assertEquals(original, JSON.readTree(reviews.getAllValues().getFirst()).path("draft"));
        assertEquals(expected, JSON.readTree(reviews.getAllValues().getLast()).path("draft"));
        var payloads = ArgumentCaptor.forClass(String.class);
        verify(llm, times(2)).chatWithoutUsage(contains("单段编辑修订"), payloads.capture(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        assertTrue(payloads.getAllValues().stream().allMatch(payload ->
            JSON.readTree(payload).path("paragraph").asInt(0) > 0));
        assertEquals(2, payloads.getAllValues().stream()
            .map(payload -> JSON.readTree(payload).path("paragraph").asInt())
            .distinct().count());
        var repair = result.qualityReport().path("local_repairs").get(0);
        assertEquals("EDITORIAL", repair.path("kind").asString());
        assertEquals(2, repair.path("paragraphs").size());
        verify(images, never()).search(anyString(), anyString());
    }

    @Test
    void qualityUsesStructuredRepairTargetsBeforeMustFixProse() {
        var rejection = reviewRejection(List.of("第 3 段范围说得太大，删掉。"));
        ((ObjectNode) rejection.path("quality")).putArray("repair_targets")
            .addObject().put("paragraph", 2).put("reason", "第二段没有兑现开头的判断");
        String revised = PARAGRAPHS.get(1).replace("先打开设置页核对状态，再判断自己是否在首批范围。",
            "看完首批范围，再打开设置页确认账号状态。");
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class))).thenReturn(
            rejection.toString(), JSON.createObjectNode().put("text", revised).toString(), review().toString());

        auditContent(draft(), List.of(SOURCE));

        verify(llm).chatWithoutUsage(contains("单段编辑修订"),
            argThat(payload -> JSON.readTree(payload).path("paragraph").asInt() == 2), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(llm, times(3)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"no-paragraph-target", "bad-paragraph", "no-change"})
    void qualityStopsWhenTheReviewRejectionHasNothingLocallyRepairable(String invalid) {
        var rejection = reviewRejection(List.of("通篇路标句太多，改用数字开头。"));
        String payload = null;
        switch (invalid) {
            case "no-paragraph-target" -> { }
            case "bad-paragraph" -> ((ObjectNode) rejection.path("quality")).putArray("repair_targets")
                .addObject().put("paragraph", 99).put("reason", "段号越界");
            case "no-change" -> {
                ((ObjectNode) rejection.path("quality")).withArray("must_fix")
                    .add("第 2 段开头与结尾重复，删掉重复判断。");
                payload = JSON.createObjectNode().put("text", PARAGRAPHS.get(1)).toString();
            }
            default -> throw new AssertionError(invalid);
        }
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(rejection.toString(), payload == null ? rejection.toString() : payload);

        var failure = assertThrows(HeronBusinessException.class, () -> auditContent(draft(), List.of(SOURCE)));

        assertEquals("article_auto_review_rejected", failure.getCode());
        assertTrue(failure.getMessage().contains("局部修订停止"));
        verify(llm, times(payload == null ? 1 : 2)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(images, never()).search(anyString(), anyString());
    }

    @Test
    void qualityCountsEveryParagraphRequestAgainstTheAuditBudget() {
        var reviews = new java.util.concurrent.atomic.AtomicInteger();
        when(llm.chatWithoutUsage(argThat(s -> s != null && s.contains("局部修订")), anyString(), eq(ArticleAutoContent.MODEL), any(Duration.class)))
            .thenAnswer(call -> {
                int issue = reviews.incrementAndGet();
                var rejection = reviewRejection(java.util.stream.IntStream.rangeClosed(2, 5)
                    .mapToObj(paragraph -> "第 " + paragraph + " 段：修复审稿问题 " + issue).toList());
                ((ObjectNode) rejection.path("quality")).put("readability", 5).put("clarity", 5);
                var targets = ((ObjectNode) rejection.path("quality")).putArray("repair_targets");
                for (int p = 2; p <= 5; p++) {
                    targets.addObject().put("paragraph", p).put("reason", "第 " + p + " 段节奏问题 " + issue);
                }
                return rejection.toString();
            });
        when(llm.chatWithoutUsage(contains("单段编辑修订"), anyString(), eq(ArticleAutoContent.MODEL), any(Duration.class)))
            .thenAnswer(call -> JSON.createObjectNode().put("text",
                JSON.readTree((String) call.getArgument(1)).path("text").asString() + "先核对设置页面。").toString());

        var failure = assertThrows(HeronBusinessException.class, () -> auditContent(draft(), List.of(SOURCE)));
        assertEquals("article_auto_review_rejected", failure.getCode());
        assertTrue(failure.getMessage().contains("发布前闸"));
        // 修补轮数 2：每轮 1 次审核 + 4 次单段修订，第 3 轮审核后到达轮次上限，合计 11 次调用。
        verify(llm, times(11)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL),
            argThat(left -> !left.isNegative() && left.compareTo(Duration.ofMinutes(40)) <= 0));
        assertEquals(3, reviews.get());
    }

    @Test
    void draftValidatesAgainstTheFrozenSourceNotTheClippedModelWindow() {
        String excerpt = QUOTES.getFirst();
        var planned = new ArticleAutoContent.PlanStage(plan(), null, "", SOURCE, excerpt);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class))).thenReturn(draft().toString());

        assertEquals(draft(), new ArticleAutoContent(llm, images, 0).draftStage("桌面同步", body(true), planned));
        verify(llm).chatWithoutUsage(contains("输出契约"), argThat(payload -> JSON.readTree(payload).path("body").asString().equals(excerpt)),
            eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    @Test
    void qualitySwapsToAnotherPlanTitleWhenTheReviewRejectsTheTitle() {
        var rejection = JSON.createObjectNode().put("pass", false).put("part", "title").put("reason", "misleading_title");
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(rejection.toString(), review().toString());

        var result = auditContent(draft(), List.of(SOURCE));

        assertEquals("桌面同步开始开放，为什么平板端还要手动开", result.article().path("title").asString());
        assertEquals("TITLE", result.qualityReport().path("local_repairs").get(0).path("kind").asString());
        verify(llm, times(2)).chatWithoutUsage(contains("paragraph_quotes"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(images, never()).search(anyString(), anyString());
    }

    @Test
    void qualityTriesTheNextTitleInsteadOfReturningToARejectedOne() {
        var rejected = JSON.createObjectNode().put("pass", false).put("part", "title").put("reason", "标题未兑现");
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(rejected.toString(), rejected.toString(), review().toString());

        var result = auditContent(draft(), List.of(SOURCE));
        assertEquals(plan().path("title_candidates").path(2).path("text").asString(), result.article().path("title").asString());
        verify(llm, times(3)).chatWithoutUsage(contains("paragraph_quotes"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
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
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan().toString(), draft().toString(), bad.toString(), draft().toString(), review().toString());
        stubImages();

        var result = content.generate("同步功能开始开放", body(true), "article", "pexels", "fixture");

        // 一次 Run 只解析一次画像；策划、初稿、修复三个阶段拿到同一冻结版本，审稿系统不带画像块。
        verify(profiles, times(1)).resolveActive("fixture");
        ArgumentCaptor<String> systems = ArgumentCaptor.forClass(String.class);
        verify(llm, times(5)).chatWithoutUsage(systems.capture(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        assertTrue(systems.getAllValues().get(0).contains("current"));
        assertTrue(systems.getAllValues().get(1).contains("current"));
        assertTrue(systems.getAllValues().get(3).contains("current"));
        assertFalse(systems.getAllValues().get(2).contains("current"));

        assertEquals("current", result.qualityReport().path("account_profile_version").asString());
        assertEquals("hash-x", result.qualityReport().path("account_profile_hash").asString());
        var planNode = result.qualityReport().path("brief");
        assertEquals("current", planNode.path("account_profile_version").asString());
        assertEquals("hash-x", planNode.path("account_profile_hash").asString());
        assertEquals("桌面办公读者", planNode.path("audience").asString());
        assertTrue(planNode.path("platforms").toString().contains("toutiao"));
        assertTrue(planNode.path("topics").toString().contains("效率工具"));
    }

    @Test
    void planUsesOneJsonObjectAndRepairsUnderTheSameFrozenConstraints() {
        var format = ArticleFormatProfile.resolve("practical-guide");
        var bad = plan().put("skeleton", "机制解释");
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(bad.toString(), plan().toString());

        var result = content.planStage("同步功能开始开放", SOURCE, "简报不替代原文", "fixture", frozenProfile(), format);

        var systems = ArgumentCaptor.forClass(String.class);
        var messages = ArgumentCaptor.forClass(String.class);
        verify(llm, times(2)).chatWithoutUsage(systems.capture(), messages.capture(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        JsonNode input = JSON.readTree(messages.getAllValues().getFirst());
        assertTrue(input.isObject());
        assertEquals("同步功能开始开放", input.path("topic").asString());
        assertEquals(SOURCE, input.path("body").asString());
        assertEquals("简报不替代原文", input.path("research_brief").asString());
        assertEquals("桌面办公读者", input.path("audience").asString());
        assertEquals("practical-guide", input.path("format").path("id").asString());
        for (String system : systems.getAllValues()) {
            assertTrue(system.contains("冻结档案 practical-guide"));
            assertTrue(system.contains("冻结版本 current"));
            assertTrue(system.contains("清单指南、痛点解法、对比拆解"));
        }
        JsonNode repairInput = JSON.readTree(messages.getAllValues().getLast());
        assertEquals("机制解释", repairInput.path("brief").path("skeleton").asString());
        assertTrue(repairInput.path("issues").isArray());
        assertEquals("清单指南", result.plan().path("skeleton").asString());
        assertEquals(format.contentHash(), result.plan().path("format_profile_hash").asString());
    }

    @Test
    void planRepairCannotSilentlyChangeTopicOrViralPotential() {
        var format = ArticleFormatProfile.resolve("practical-guide");
        var bad = plan().put("skeleton", "机制解释");
        // 修复模型顺手把已过闸的题材和潜力分改掉；这类改动不能让整篇从选题闸退稿。
        var repaired = plan().put("category", "life").put("viral_potential", 4);
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(bad.toString(), repaired.toString());

        var result = content.planStage("同步功能开始开放", SOURCE, "简报不替代原文", "fixture", frozenProfile(), format);

        assertEquals("technology", result.plan().path("category").asString());
        assertEquals(8, result.plan().path("viral_potential").asInt());
    }

    @Test
    void missingProfileKeepsLegacyOutputWithoutProfileKeys() {
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan().toString(), draft().toString(), review().toString());
        stubImages();

        var result = content.generate("同步功能开始开放", body(true), "article", "pexels", "fixture");

        assertFalse(result.qualityReport().has("account_profile_version"));
        assertFalse(result.qualityReport().has("account_profile_hash"));
        assertFalse(result.qualityReport().path("brief").has("account_profile_version"));
    }

    private AccountProfileSnapshot frozenProfile() {
        return new AccountProfileSnapshot("fixture", "current", "ACTIVE",
            List.of("toutiao"), "桌面办公读者", List.of("效率工具"),
            "克制、具体", List.of("不编造用户经历"), "扁平信息图", List.of("数字开场"),
            List.of("空泛抒情"), "hash-x", null, null);
    }

    /** 事实判负：先规划、再按证据修订，程序校验后交回全文复审，复审通过才放行。 */
    @Test
    void qualityFactRejectionIsPlannedRepairedAndReauditedBeforePassing() {
        var accepted = draft();
        var rejected = accepted.deepCopy();
        var part = (ObjectNode) rejected.path("paragraphs").get(2);
        String before = "联网后再对照另一台设备，是最能避免顺序混乱的一条办法。";
        part.put("text", part.path("text").asString().replace("联网后再对照另一台设备，顺序不会乱。", before));
        var rejection = factRejection(3, before, QUOTES.get(2), "联网后再对照另一台设备，顺序不会乱。");
        ((ObjectNode) rejection.path("fact_findings").get(0)).put("issue_id", "F1")
            .put("violation_type", "UNSUPPORTED_COMPARISON").put("suggested_repair_strategy", "L1");
        answerFactLoop(rejection, factPlan("F1", 3, "L1"), factRepair(3, PARAGRAPHS.get(2), QUOTES.get(2)), review());

        var result = auditContent(rejected, List.of(SOURCE));

        assertEquals(PARAGRAPHS.get(2), result.article().path("paragraphs").path(2).path("text").asString());
        var payloads = ArgumentCaptor.forClass(String.class);
        verify(llm, times(2)).chatWithoutUsage(contains("paragraph_quotes"), payloads.capture(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        assertEquals(accepted.path("paragraphs").path(2).path("text"),
            JSON.readTree(payloads.getAllValues().getLast()).path("draft").path("paragraphs").path(2).path("text"));
        verify(llm).chatWithoutUsage(contains("事实修复规划"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(llm).chatWithoutUsage(contains("证据定点修复"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        var trace = result.qualityReport().path("fact_repair");
        assertEquals("QUALITY_PASSED", trace.path("state").asString());
        assertEquals(1, trace.path("rounds_used").asInt());
        assertEquals("FACT", result.qualityReport().path("local_repairs").get(0).path("kind").asString());
        verify(images, never()).search(anyString(), anyString());
    }

    @Test
    void qualityRepairsEvidenceInsufficientFindingLocallyWhenReviewGivesParagraphTarget() {
        String before = "联网后再对照另一台设备，是最能避免顺序混乱的一条办法。";
        var rejection = factRejection(3, before, "", "删去无据判断并改回卡内表述");
        var finding = (ObjectNode) rejection.path("fact_findings").get(0);
        finding.put("issue_id", "F1").put("violation_type", "UNSUPPORTED_CLAIM")
            .put("evidence_insufficient", true).put("evidence_quote", "");
        ((ObjectNode) rejection.putObject("quality")).putArray("repair_targets")
            .addObject().put("paragraph", 3).put("reason", "删去无据判断，改回本段证据卡能支持的表述");
        String revised = PARAGRAPHS.get(2).replace(
            "把联网状态与本机修改分开检查，问题出在哪个环节会更清楚。",
            "联网状态和本机修改分开看，问题更容易定位。");
        when(llm.chatWithoutUsage(argThat(argument -> argument != null && argument.contains("局部修订")),
            anyString(), eq(ArticleAutoContent.MODEL), any(Duration.class)))
            .thenReturn(rejection.toString(), review().toString());
        when(llm.chatWithoutUsage(contains("单段编辑修订"), anyString(),
            eq(ArticleAutoContent.MODEL), any(Duration.class)))
            .thenReturn(JSON.createObjectNode().put("text", revised).toString());

        var result = auditContent(draft(), List.of(SOURCE));

        assertEquals(revised, result.article().path("paragraphs").get(2).path("text").asString());
        verify(llm, never()).chatWithoutUsage(contains("事实修复规划"), anyString(),
            eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    @Test
    void qualityDeletesRepetitiveParagraphsWhenReviewNamesThemForDeletion() {
        String repetitive = "删去第 3 段：复述第 2 段同一卡的内容。";
        var rejection = reviewRejection(List.of(repetitive));
        ((ObjectNode) rejection.path("quality")).put("readability", 5).put("clarity", 5);
        ((ObjectNode) rejection.path("quality")).putArray("repair_targets")
            .addObject().put("paragraph", 3).put("reason", "删去第 3 段：复述第 2 段同一卡的内容");
        var accepted = review();
        accepted.putArray("paragraph_quotes");
        for (int card = 1; card <= 8; card++) {
            accepted.withArray("paragraph_quotes").add(QUOTES.get(card - 1));
        }
        when(llm.chatWithoutUsage(argThat(system -> system != null && system.contains("局部修订")),
            anyString(), eq(ArticleAutoContent.MODEL), any(Duration.class)))
            .thenReturn(rejection.toString(), accepted.toString());

        var result = auditContent(draft(), List.of(SOURCE));

        // 18 段删 1 段后 17 段；复审按卡级引文匹配。删段不调模型。
        assertEquals(17, result.article().path("paragraphs").size());
        verify(llm, times(2)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL),
            nullable(Duration.class));
    }

    /** 修订交回原文：NO_EFFECTIVE_CHANGE 立即终止，不再复审，异常带出修复记录。 */
    @Test
    void qualityStopsTheFactLoopWithoutReauditWhenTheRepairChangesNothing() {
        var rejection = factRejection(3, QUOTES.get(2), QUOTES.get(2), "桌面端先保存本机修改，联网后再合并。");
        answerFactLoop(rejection, factPlan("F1", 3, "L1"), factRepair(3, PARAGRAPHS.get(2), QUOTES.get(2)), review());

        var failure = assertThrows(ArticleFactRepairLoop.Terminal.class, () -> auditContent(draft(), List.of(SOURCE)));

        assertEquals("article_auto_review_rejected", failure.getCode());
        assertTrue(failure.getMessage().contains("NO_EFFECTIVE_CHANGE"));
        assertEquals("QUALITY_REJECTED", failure.trace().path("state").asString());
        verify(llm).chatWithoutUsage(contains("paragraph_quotes"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(llm, times(3)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    /** 修订破坏成稿契约（段长）：程序校验拦下，升级粒度重试，用满 3 轮仍不送复审。 */
    @Test
    void qualityKeepsInvalidFactRepairsFromReachingAnotherReview() {
        var rejection = factRejection(3, QUOTES.get(2), QUOTES.get(2), "桌面端先保存本机修改，联网后再合并。");
        answerFactLoop(rejection, factPlan("F1", 3, "L1"),
            factRepair(3, QUOTES.get(2) + "本机数据".repeat(60), QUOTES.get(2)), review());

        var failure = assertThrows(ArticleFactRepairLoop.Terminal.class, () -> auditContent(draft(), List.of(SOURCE)));

        assertEquals("REPAIR_EXHAUSTED", failure.trace().path("state").asString());
        assertTrue(failure.trace().path("rounds").get(0).path("validation").toString().contains("成稿结构闸"));
        verify(llm).chatWithoutUsage(contains("paragraph_quotes"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
        verify(llm, times(7)).chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    /** 复审通过后若在别的闸停下，错误码与原因不变，只补上修复记录。 */
    @Test
    void qualityKeepsTheOriginalFailureButAttachesTheFactRepairTrace() {
        var accepted = draft();
        var rejected = accepted.deepCopy();
        var part = (ObjectNode) rejected.path("paragraphs").get(2);
        String before = "联网后再对照另一台设备，是最能避免顺序混乱的一条办法。";
        part.put("text", part.path("text").asString().replace("联网后再对照另一台设备，顺序不会乱。", before));
        var rejection = factRejection(3, before, QUOTES.get(2), "联网后再对照另一台设备，顺序不会乱。");
        var titleRejected = JSON.createObjectNode().put("pass", false).put("part", "title").put("reason", "标题未兑现");
        var plans = factPlan("F1", 3, "L1");
        var repair = factRepair(3, PARAGRAPHS.get(2), QUOTES.get(2));
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenAnswer(call -> {
                String system = call.getArgument(0);
                if (system.contains("事实修复规划")) return plans.toString();
                if (system.contains("证据定点修复")) return repair.toString();
                return rejection.toString();
            });
        when(llm.chatWithoutUsage(contains("paragraph_quotes"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(rejection.toString(), titleRejected.toString(), titleRejected.toString(),
                titleRejected.toString(), titleRejected.toString(), titleRejected.toString(), titleRejected.toString());

        var failure = assertThrows(ArticleFactRepairLoop.Terminal.class, () -> auditContent(rejected, List.of(SOURCE)));

        assertEquals("article_auto_review_rejected", failure.getCode());
        assertFalse(failure.getMessage().contains("事实修复终态"), failure.getMessage());
        assertEquals("QUALITY_REJECTED", failure.trace().path("state").asString());
        assertEquals("ACCEPTED", failure.trace().path("rounds").get(0).path("result").asString());
    }

    private void answerFactLoop(ObjectNode rejection, ObjectNode plan, ObjectNode repair, ObjectNode pass) {
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenAnswer(call -> {
                String system = call.getArgument(0);
                if (system.contains("事实修复规划")) return plan.toString();
                if (system.contains("证据定点修复")) return repair.toString();
                return pass.toString();
            });
        when(llm.chatWithoutUsage(contains("paragraph_quotes"), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(rejection.toString(), pass.toString());
    }

    private static ObjectNode factPlan(String issue, int paragraph, String strategy) {
        var plan = JSON.createObjectNode();
        var item = plan.putArray("items").addObject().put("issue_id", issue).put("paragraph_id", paragraph)
            .put("strategy", strategy).put("diagnosis", "按本卡口径修").put("action", "DELETE_UNSUPPORTED");
        item.putArray("evidence_quotes");
        plan.putArray("needs_research");
        return plan;
    }

    private static ObjectNode factRepair(int paragraph, String text, String quote) {
        var output = JSON.createObjectNode().put("repair_strategy", "L1").put("changes_summary", "按证据修订")
            .put("no_effective_change", false);
        output.putArray("changed_paragraph_ids").add(paragraph);
        output.putArray("paragraph_patches").addObject().put("paragraph_id", paragraph).put("text", text);
        output.putArray("source_evidence_mapping").addObject().put("paragraph_id", paragraph)
            .put("claim", text).put("evidence_quote", quote);
        output.putArray("unresolved_issues");
        return output;
    }

    private void injectProfileService(AccountProfileService profiles) throws Exception {
        var field = ArticleAutoContent.class.getDeclaredField("accountProfiles");
        field.setAccessible(true);
        field.set(content, profiles);
    }

    private ArticleAutoContent.Result auditContent(ObjectNode draft, List<String> frozenSources) {
        stubImages();
        var planned = new ArticleAutoContent.PlanStage(plan(), null, "", SOURCE, SOURCE, ArticleFormatProfile.standard());
        return content.auditStage("同步功能开始开放", body(true), planned, draft, Map.of(
            1, List.of(image("20", "Decorative pattern"), image("21", "Desktop app")),
            3, List.of(image("22", "Tablet setup")), 5, List.of(image("23", "Storage sync settings")),
            8, List.of(image("24", "Sync status panel")), 9, List.of(image("25", "Smartphone"))),
            "pexels", frozenSources);
    }

    private static ObjectNode reviewRejection(List<String> mustFix) {
        var review = JSON.createObjectNode().put("pass", false).put("part", "paragraph").put("reason", "编辑质量未过");
        var quality = review.putObject("quality");
        var fixes = quality.putArray("must_fix");
        for (String item : mustFix) fixes.add(item);
        quality.put("comment", "路标句与跨段重复把一手好料写成了流程说明。");
        return review;
    }

    private static ObjectNode factRejection(int paragraph, String before, String source, String after) {
        var review = JSON.createObjectNode().put("pass", false).put("part", "paragraph").put("reason", "事实强度超出原文");
        review.putArray("fact_findings").addObject().put("paragraph", paragraph)
            .put("draft", before).put("source", source).put("fix", after);
        return review;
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
        when(llm.chatWithoutUsage(contains("多来源研究简报"), contains("source_count"), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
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
        when(llm.chatWithoutUsage(contains("多来源研究简报"), contains("source_count"), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(invalid.toString());
        assertThrows(HeronBusinessException.class,
            () -> content.researchBriefStage("[来源1]正文 [来源2]正文", 2));
    }

    private void stub(ObjectNode plan, ObjectNode draft, ObjectNode review) {
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan.toString(), draft.toString(), review.toString());
        stubImages();
    }

    private void stubImages() {
        when(images.load(eq("pexels"), anyString())).thenAnswer(call -> {
            int id = Integer.parseInt(call.getArgument(1, String.class));
            return ArticleBundleServiceTest.image(id, id, 600);
        });
        when(images.search("pexels", "desktop app")).thenReturn(List.of(image("20", "Decorative pattern"), image("21", "Desktop app")));
        when(images.search("pexels", "tablet settings")).thenReturn(List.of(image("22", "Tablet setup")));
        when(images.search("pexels", "storage sync")).thenReturn(List.of(image("23", "Storage sync settings")));
        when(images.search("pexels", "sync status")).thenReturn(List.of(image("24", "Sync status panel")));
        when(images.search("pexels", "smartphone")).thenReturn(List.of(image("25", "Smartphone")));
    }

    @Test
    void conceptIntentFreezesBriefAndDraftCannotOverrideIt() {
        var plan = plan();
        var intent = (ObjectNode) plan.path("image_intents").get(0);
        intent.put("image_role", "concept");
        var brief = intent.putObject("illustration_brief");
        brief.put("style_card", "plain-sketch").put("anchor", "桌面与平板之间同步文件")
            .put("structure_type", "流程").put("metaphor", "两台设备经中转箭头连接");
        brief.putArray("elements").add("desktop").add("tablet");
        brief.putArray("labels").add("本机").add("云端");
        var draft = draft();
        var bogus = ((ObjectNode) draft.path("paragraphs").get(0)).putObject("illustration_brief");
        bogus.put("style_card", "plain-sketch").put("anchor", "写稿篡改")
            .put("structure_type", "x").put("metaphor", "x");
        bogus.putArray("elements").add("x");
        bogus.putArray("labels").add("x");
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan.toString(), draft.toString());

        var planned = content.planStage("同步功能开始开放", SOURCE, null, null, null, null);
        var frozenSeed = planned.plan().path("image_intents").get(0).path("illustration_brief").path("seed");
        assertTrue(frozenSeed.isIntegralNumber(), "策划应冻结 brief seed");
        var fixed = content.draftStage("同步功能开始开放", body(true), planned);
        var part = fixed.path("paragraphs").get(0);

        assertEquals("concept", part.path("image_role").asString());
        assertEquals("桌面与平板之间同步文件", part.path("illustration_brief").path("anchor").asString());
        assertEquals(frozenSeed.asLong(), part.path("illustration_brief").path("seed").asLong());
    }

    @Test
    void conceptIntentWithoutIllustrationBriefIsRejected() {
        var plan = plan();
        var intent = (ObjectNode) plan.path("image_intents").get(0);
        intent.put("image_role", "concept");
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(plan.toString());

        var error = assertThrows(HeronBusinessException.class,
            () -> content.planStage("同步功能开始开放", SOURCE, null, null, null, null));

        assertEquals("article_auto_plan", error.getCode());
        assertTrue(error.getMessage().contains("illustration_brief"), error.getMessage());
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
        plan.putArray("delta").addObject()
            .put("point", "先看设置页有没有分批开放标记，再决定能不能用桌面同步")
            .put("card", 1);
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
        var visual = plan.putObject("visual_direction");
        var candidates = visual.putArray("candidates");
        candidates.addObject().put("style_card", "plain-sketch")
            .put("direction", "白底手绘流程示意，把桌面与平板之间的同步顺序画成一条线")
            .put("reason", "本篇是操作顺序类内容，手绘线稿最能讲清先本机后合并的步骤");
        candidates.addObject().put("style_card", "flat-editorial")
            .put("direction", "扁平色块对比桌面与平板两种入口的状态差异")
            .put("reason", "本篇主题是两种设备的开关与状态对比，扁平色块便于并排对照");
        visual.put("selected", "plain-sketch").put("reason", "先本机后合并的顺序是全文主线，线稿流程比色块对比更直接");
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
        intents.addObject().put("section", 7).put("role", "scene").put("query", "sync status").put("caption_hint", "资料图：同步状态页");
        intents.addObject().put("section", 8).put("role", "scene").put("query", "smartphone").put("caption_hint", "资料图：手机端同步页");
        return plan;
    }

    private static ObjectNode draftWithUnsupportedNumber() {
        var draft = draft();
        var part = (ObjectNode) draft.path("paragraphs").get(5);
        part.put("text", part.path("text").asString().replace(PLAIN_SENTENCE, NUMBERED_SENTENCE));
        return draft;
    }

    private static ObjectNode draft() {
        var draft = JSON.createObjectNode().put("title", TITLE).put("category", "technology")
            .put("title_formula", "数字清单").put("hook_type", "fact");
        var parts = draft.putArray("paragraphs");
        for (int i = 0; i < PARAGRAPHS.size(); i++) {
            var part = parts.addObject().put("text", PARAGRAPHS.get(i)).put("card", CARDS.get(i));
            if (i == 0) part.put("image_query", "desktop app");
            if (i == 2) part.put("image_query", "tablet settings");
            if (i == 4) part.put("image_query", "storage sync");
            if (i == 7) part.put("image_query", "sync status");
            if (i == 8) part.put("image_query", "smartphone");
        }
        return draft;
    }

    private static ObjectNode review() {
        var response = JSON.createObjectNode().put("pass", true).put("title_quote", QUOTES.get(0)).put("cover_paragraph", 1);
        var quotes = response.putArray("paragraph_quotes");
        for (int i = 0; i < PARAGRAPHS.size(); i++) {
            quotes.add(QUOTES.get(CARDS.get(i) - 1));
        }
        var chosen = response.putArray("images");
        chosen.addObject().put("paragraph", 1).put("option", 2).put("caption", "资料图：桌面程序界面");
        chosen.addObject().put("paragraph", 3).put("option", 1).put("caption", "资料图：平板设置页面");
        chosen.addObject().put("paragraph", 5).put("option", 1).put("caption", "资料图：同步设置页面");
        chosen.addObject().put("paragraph", 8).put("option", 1).put("caption", "资料图：同步状态页");
        chosen.addObject().put("paragraph", 9).put("option", 1).put("caption", "资料图：手机端同步页");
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

    private static ArticleImageSources.Candidate candidate(String provider, String id, String title) {
        return new ArticleImageSources.Candidate(provider, id, title, "Author", provider.toUpperCase(),
            URI.create("https://" + provider + ".test/" + id + "/"));
    }

    private static NewsArticleBody body(boolean full) {
        return new NewsArticleBody("https://example.test/news", LocalDateTime.now(),
            full ? "<article>" + SOURCE + "</article>" : "<nav>只有标题</nav>", "a".repeat(64));
    }

    @Test
    void auditHooksKeepProvisionalCandidateWhenQualityBelowThreshold() {
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        var low = review();
        var quality = (ObjectNode) low.path("quality");
        quality.put("hook", 2).put("clarity", 3).put("specificity", 3).put("insight", 3)
            .put("emotional_pull", 2).put("readability", 3).put("platform_fit", 3).put("ai_smell", 1);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(low.toString());
        stubImages();
        var strict = new ArticleAutoContent(llm, images, 0);
        var points = new java.util.ArrayList<ArticleAutoContent.AuditCheckpoint>();
        var hooks = new ArticleAutoContent.AuditHooks() {
            @Override
            public void checkpoint(ArticleAutoContent.AuditCheckpoint checkpoint) {
                points.add(checkpoint);
            }
        };
        var planned = new ArticleAutoContent.PlanStage(plan(), null, "", SOURCE, SOURCE, ArticleFormatProfile.standard());

        var result = strict.auditStage("同步功能开始开放", body(true), planned, draft(), auditOffers(), "pexels",
            null, false, List.of(SOURCE), hooks);

        assertTrue(result.qualityReport().path("candidate_only").asBoolean());
        assertEquals("quality_threshold_not_met", result.qualityReport().path("local_repair_stop").asString());
        assertTrue(points.stream().anyMatch(cp -> "provisional_candidate".equals(cp.action()) && cp.eligible()),
            "达到轮次上限也应把最佳候选写成终态检查点");
        assertTrue(points.stream().anyMatch(cp -> cp.review() != null && cp.draft() != null));
    }

    @Test
    void auditHooksReuseCachedReviewWithoutSecondModelCall() {
        when(llm.modelName()).thenReturn(ArticleAutoContent.MODEL);
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), nullable(Duration.class)))
            .thenReturn(review().toString());
        stubImages();
        var strict = new ArticleAutoContent(llm, images, 0);
        var cache = new java.util.HashMap<String, JsonNode>();
        int[] hits = {0};
        var hooks = new ArticleAutoContent.AuditHooks() {
            @Override
            public JsonNode cachedReview(String reviewKey) {
                JsonNode found = cache.get(reviewKey);
                if (found != null) hits[0]++;
                return found;
            }

            @Override
            public void rememberReview(String reviewKey, JsonNode review) {
                cache.put(reviewKey, review);
            }
        };
        var planned = new ArticleAutoContent.PlanStage(plan(), null, "", SOURCE, SOURCE, ArticleFormatProfile.standard());

        strict.auditStage("同步功能开始开放", body(true), planned, draft(), auditOffers(), "pexels",
            null, false, List.of(SOURCE), hooks);
        strict.auditStage("同步功能开始开放", body(true), planned, draft(), auditOffers(), "pexels",
            null, false, List.of(SOURCE), hooks);

        assertEquals(1, hits[0], "同候选同提示词配置第二次审核应命中缓存");
        verify(llm, times(1)).chatWithoutUsage(contains("paragraph_quotes"), anyString(),
            eq(ArticleAutoContent.MODEL), nullable(Duration.class));
    }

    private Map<Integer, List<ArticleImageSources.Candidate>> auditOffers() {
        return Map.of(
            1, List.of(image("20", "Decorative pattern"), image("21", "Desktop app")),
            3, List.of(image("22", "Tablet setup")), 5, List.of(image("23", "Storage sync settings")),
            8, List.of(image("24", "Sync status panel")), 9, List.of(image("25", "Smartphone")));
    }

    @Test
    void reviewPromptComposesTheFrozenFormatRubric() {
        ArticleFormatProfile standard = ArticleFormatProfile.standard();
        ArticleFormatProfile knowledge = ArticleFormatProfile.resolve("knowledge");

        String standardPrompt = ArticleAutoContent.reviewSystem(standard);
        String knowledgePrompt = ArticleAutoContent.reviewSystem(knowledge);
        assertThat(standardPrompt).contains("本次审稿格式：standard");
        assertThat(knowledgePrompt).contains("本次审稿格式：knowledge");
        assertThat(knowledgePrompt).contains("不要求");
        assertThat(knowledgePrompt).isNotEqualTo(standardPrompt);
        assertThat(knowledgePrompt).doesNotContain("<!-- EDITORIAL-RUBRIC -->");
        assertThat(ArticleAutoContent.localReviewSystem(knowledge))
            .contains("局部修订").contains("本次审稿格式：knowledge");
    }
}
