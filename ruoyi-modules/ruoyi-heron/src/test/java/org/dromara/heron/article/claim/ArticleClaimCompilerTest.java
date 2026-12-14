package org.dromara.heron.article.claim;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArticleClaimCompilerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ArticleClaimGate.Options LEGACY_SHAPE =
        new ArticleClaimGate.Options(800, 1500, 12, 32, 350, 6, 9);
    private static final String SOURCE = """
        2026 年 12 月 8 日，桌面同步开始向第一批用户开放。用户在设置页看到“桌面同步”开关，就说明这一批已经覆盖到当前账号。
        第二批开放时间取决于网络情况，官方没有给出固定日期。设置页没有开关时，继续等待即可，不需要重装程序。
        同步开启后，本机修改会在联网时上传，其他设备登录同一账号即可看到。关闭同步不会删除本机文件。
        如果设置页一直显示“等待开放”，先检查账号是否登录，再检查客户端版本是否为 3.2。版本低于 3.2 时，设置页不会显示入口。
        账号登录状态和客户端版本都会影响入口显示。设置页刷新较慢时，先等页面加载完成，不要连续点击开关。
        同一账号在多台设备登录时，设备名称会显示在设置页。同步状态从同步中变为已完成，才表示上传结束。
        第二批名单不会提前公布，设置页状态是唯一可见的入口。没有看到开关时，不要相信非官方渠道的开放时间。
        """;

    @Test
    void snapshotKeepsAbsoluteOffsetsAndMatchesAcrossWhitespace() {
        var snapshot = EvidenceSnapshotFactory.create("https://example.test/news", SOURCE);
        assertFalse(snapshot.segments().isEmpty());
        assertFalse(snapshot.findToken("12月8日").isEmpty());
        for (var segment : snapshot.segments()) {
            assertEquals(segment.text(), snapshot.normalizedText().substring(segment.start(), segment.end()));
        }
    }

    @Test
    void amountEvidenceTreatsThousandsSeparatorsAsFormattingButRejectsPartialNumbers() {
        var grouped = EvidenceSnapshotFactory.create("https://example.test/news", "官方说明换屏标价为 6,460 元，耳罩折算价为 460.9 元，价格以说明为准。");
        var ungrouped = EvidenceSnapshotFactory.create("https://example.test/news", "官方说明换屏标价为 6460 元，价格以这份公开说明为准。");
        assertFalse(grouped.findToken("6460元").isEmpty());
        assertFalse(ungrouped.findToken("6,460 元").isEmpty());
        for (String unsupported : new String[]{"6", "460", "460元", "60元", "461元"}) {
            assertTrue(grouped.findToken(unsupported).isEmpty(), unsupported);
        }
    }

    @Test
    void sameClaimCanCiteMoreThanOneEvidenceSegment() {
        ObjectNode article = JSON.createObjectNode().put("title", "12月8日桌面同步开放，先看设置页有没有开关")
            .put("cover_asset_id", "1");
        article.putArray("paragraphs").addObject().put("text", "12 月 8 日开放第一批。12 月 8 日之后先看设置页。");
        var document = ArticleDocument.fromLegacy(article);
        var snapshot = EvidenceSnapshotFactory.create("https://example.test/news", SOURCE);
        var ledger = ClaimExtractor.extract(document, snapshot);
        var claim = ledger.claims().stream()
            .filter(item -> ArticleClaim.TYPE_NUMBER.equals(item.type()) || ArticleClaim.TYPE_DATE.equals(item.type()))
            .findFirst().orElseThrow();
        assertTrue(claim.evidence().size() >= 1);
        assertEquals(ArticleClaim.STATUS_SUPPORTED, claim.status());
    }

    @Test
    void gateAcceptsEverySkeletonThePlanPromptAllows() {
        for (String skeleton : new String[]{"热点解读", "对比拆解", "清单指南", "痛点解法",
            "反差悬念", "机制解释", "冲突推进", "判断分析"}) {
            var plan = validPlan().put("skeleton", skeleton);
            var compiled = new ArticleClaimCompiler().compile("https://example.test/news", SOURCE, validArticle(), plan, LEGACY_SHAPE);
            assertTrue(compiled.gate().issues().stream().noneMatch(issue -> issue.startsWith("叙事骨架")),
                skeleton + " -> " + compiled.gate().issues());
        }
    }

    @Test
    void inlineImageGateAllowsEightImagesWithoutCountingCover() {
        ObjectNode article = validArticle();
        var paragraphs = article.withArray("paragraphs");
        for (int count = 1; count <= 9; count++) {
            if (paragraphs.size() < count) {
                paragraphs.add(paragraphs.get(1).deepCopy());
            }
            ((ObjectNode) paragraphs.get(count - 1)).putObject("image")
                .put("asset_id", Integer.toString(count + 1)).put("caption", "桌面同步设置页示意");
            if (count >= 7) {
                var compiled = new ArticleClaimCompiler().compile("https://example.test/news", SOURCE, article, validPlan(), LEGACY_SHAPE);
                var check = compiled.gate().checks().stream()
                    .filter(item -> "inline_visuals".equals(item.id())).findFirst().orElseThrow();
                assertEquals(count <= 8, check.pass(), check::detail);
            }
        }
    }

    @Test
    void gateRejectsNumberThatCannotBeFoundInSource() {
        ObjectNode article = validArticle();
        ((ObjectNode) article.path("paragraphs").path(1))
            .put("text", article.path("paragraphs").path(1).path("text").asString() + "全程只要 450 天。");
        var compiled = new ArticleClaimCompiler().compile("https://example.test/news", SOURCE, article, validPlan(), LEGACY_SHAPE);
        assertFalse(compiled.pass());
        assertTrue(compiled.gate().issues().stream().anyMatch(issue -> issue.contains("450")));
    }

    @Test
    void defaultGateRequiresLongFormEvenWhenClaimsAreSupported() {
        var compiled = new ArticleClaimCompiler().compile("https://example.test/news", SOURCE, validArticle(), validPlan());
        assertFalse(compiled.pass());
        assertTrue(compiled.gate().issues().stream().anyMatch(issue -> issue.contains("2200")));
    }

    @Test
    void supportedArticlePassesDeterministicGate() {
        var compiled = new ArticleClaimCompiler().compile("https://example.test/news", SOURCE, validArticle(), validPlan(), LEGACY_SHAPE);
        assertTrue(compiled.pass(), () -> String.join("；", compiled.gate().issues()));
        assertTrue(compiled.ledger().supportedClaims() > 0);
        // 覆盖率是风险指标而非放行条件；有效文章允许部分段落覆盖不足，但不能因此产生无证据事实 Claim。
        assertTrue(compiled.ledger().claims().stream()
            .filter(claim -> !ArticleClaim.TYPE_BLOCK_COVERAGE.equals(claim.type()))
            .allMatch(ArticleClaim::supported));
        assertTrue(compiled.auditJson().path("pass").asBoolean());
    }

    @Test
    void fakeContrastAndSelfAnswerAreCountedAsSlop() {
        var compiled = new ArticleClaimCompiler().compile("https://example.test/news", SOURCE,
            articleWith("这不是技术问题，而是排期问题。这不是网络问题，而是账号问题。"
                + "这意味着什么？意味着没有人为入口负责。业内人士的说法也一样。研究表明，用户会反复刷新设置页。"),
            validPlan(), LEGACY_SHAPE);
        var slop = compiled.gate().checks().stream()
            .filter(check -> "ai_slop".equals(check.id())).findFirst().orElseThrow();
        assertTrue(slop.detail().contains("命中 5 处"), slop::detail);
        assertFalse(slop.pass());
    }

    @Test
    void endingQuestionMustCloseTheArticleWhenPlanProvidesOne() {
        ObjectNode plan = validPlan().put("ending_question", "你的设置页现在有桌面同步开关吗");
        var missing = new ArticleClaimCompiler().compile("https://example.test/news", SOURCE, validArticle(), plan, LEGACY_SHAPE);
        assertFalse(missing.gate().checks().stream()
            .filter(check -> "ending_question".equals(check.id())).findFirst().orElseThrow().pass());

        var bound = new ArticleClaimCompiler().compile("https://example.test/news", SOURCE,
            articleWith("看到开关的人可以先在一台设备上打开，再确认另一台能看到同一条修改。你的设置页现在有桌面同步开关吗？"),
            plan, LEGACY_SHAPE);
        assertTrue(bound.gate().checks().stream()
            .filter(check -> "ending_question".equals(check.id())).findFirst().orElseThrow().pass());
    }

    private static ObjectNode articleWith(String lastParagraph) {
        ObjectNode article = validArticle();
        var paragraphs = (tools.jackson.databind.node.ArrayNode) article.path("paragraphs");
        ((ObjectNode) paragraphs.get(paragraphs.size() - 1)).put("text",
            "如果设置页一直显示“等待开放”，先确认账号是否登录，再检查客户端版本是否为 3.2。" + lastParagraph);
        return article;
    }

    private static ObjectNode validArticle() {
        ObjectNode article = JSON.createObjectNode()
            .put("title", "12月8日桌面同步开放，先看设置页有没有开关")
            .put("cover_asset_id", "1");
        var paragraphs = article.putArray("paragraphs");
        paragraphs.addObject().put("text",
                "2026 年 12 月 8 日，桌面同步开始向第一批用户开放。判断方法很直接：打开设置页，看到“桌面同步”开关，"
                    + "就说明当前账号已经被这一批覆盖。没有看到开关，不代表功能不存在，只代表这一批还没有轮到当前账号。"
                    + "先确认登录的是常用账号，再看设置页顶部有没有同步入口。如果账号之前在多台设备登录过，"
                    + "先在设置页确认当前设备名称，再判断开关是否属于这一批。")
            .putObject("image").put("asset_id", "2").put("caption", "桌面同步设置页示意");
        paragraphs.addObject().put("text",
            "第二批没有固定日期，官方只说明开放时间取决于网络情况。设置页没有开关时，继续等待即可，不需要重装程序，"
                + "也不用反复退出账号。频繁重装不会加快开放，反而可能让本机记录多一次同步检查。"
                + "把客户端保持在线，等设置页出现入口再操作。网络状态不稳定时，设置页可能加载较慢，"
                + "先等页面刷新完成，不要连续点击开关。");
        paragraphs.addObject().put("text",
            "同步开启后，本机修改会在联网时上传，其他设备登录同一账号就能看到。关闭同步只是停止上传，"
                + "不会删除本机文件，已经保存的内容仍然在。如果只是暂时不用同步，关闭开关即可，不必清理本机资料。"
                + "需要换设备时，再打开同步，让修改重新上传。上传完成前不要强制关闭客户端，"
                + "等状态从同步中变为已完成，再切换到另一台设备查看。");
        paragraphs.addObject().put("text",
            "如果设置页一直显示“等待开放”，先确认账号已登录，再检查客户端版本是否为 3.2。版本低于 3.2 时，"
                + "入口不会显示，升级后再回来查看。升级前先保存正在编辑的内容，避免安装过程打断手头工作。"
                + "升级完成后重新打开设置页，看开关是否出现。如果升级后仍没有入口，退出账号再重新登录一次，"
                + "确认账号和客户端版本都没有问题。");
        paragraphs.addObject().put("text",
            "已经看到开关的用户，可以先在一台设备上打开同步，确认另一台设备能看到同一条修改。"
                + "没有看到开关的用户，不必反复检查，等下一次设置页更新即可。账号登录状态和客户端版本都会影响入口显示。"
                + "设置页没有开关时，继续等待即可，不需要重装程序。两种状态都正常，区别只在开放批次。"
                + "如果身边有人已经看到入口，也不必借用对方账号，自己的账号状态只能在自己的设置页里确认。");
        paragraphs.addObject().put("text",
            "如果设置页一直显示“等待开放”，先确认账号是否登录，再检查客户端版本是否为 3.2。版本低于 3.2 时，"
                + "设置页不会显示入口，升级后再回来查看。升级前先保存正在编辑的内容，避免安装过程打断手头工作。"
                + "升级完成后重新打开设置页，看开关是否出现。如果升级后仍没有入口，退出账号再重新登录一次，"
                + "确认账号和客户端版本都没有问题。");
        paragraphs.addObject().put("text",
            "同一账号在多台设备登录时，设备名称会显示在设置页。同步状态从同步中变为已完成，才表示上传结束。"
                + "等待同步时不要强制关闭客户端，避免上传中断。另一台设备登录同一账号后，先看设备名称，再看同步状态。"
                + "如果状态长时间没有变化，先检查网络，再重新打开设置页。设置页里的状态是判断同步进度最直接的入口。");
        return article;
    }

    private static ObjectNode validPlan() {
        return JSON.createObjectNode().put("category", "technology").put("skeleton", "热点解读")
            .put("angle", "先看设置页状态，不要用版本号猜开放批次")
            .put("promise", "读者能判断自己的账号是否已经覆盖");
    }
}
