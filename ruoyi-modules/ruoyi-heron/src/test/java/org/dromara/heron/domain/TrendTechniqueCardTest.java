package org.dromara.heron.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TrendTechniqueCardTest {

    private static final String CARD = """
        {
          "hookType": "反常识提问",
          "firstShotSeconds": 0.8,
          "avgShotSeconds": 2.4,
          "cutRhythm": "前快后慢",
          "textStyle": "大字号短句",
          "motionTypes": ["数字滚动", "左侧滑入"],
          "infoDensity": "中",
          "reusablePoints": ["先抛结论再给证据", "用排名变化制造反差"],
          "heronTemplateFit": "news-rank-9x16：适合排行反差，需补证据层级"
        }
        """;

    @Test
    void parsesFixedTechniqueCardContract() {
        TrendTechniqueCard card = TrendTechniqueCard.parse(CARD);

        assertEquals("反常识提问", card.hookType());
        assertEquals(0.8, card.firstShotSeconds());
        assertEquals(2.4, card.avgShotSeconds());
        assertEquals("前快后慢", card.cutRhythm());
        assertEquals(List.of("数字滚动", "左侧滑入"), card.motionTypes());
        assertEquals(List.of("先抛结论再给证据", "用排名变化制造反差"), card.reusablePoints());
        assertEquals("news-rank-9x16：适合排行反差，需补证据层级", card.heronTemplateFit());
    }

    @Test
    void acceptsJsonWrappedInMarkdownFence() {
        assertEquals("大字号短句", TrendTechniqueCard.parse("```json\n" + CARD + "\n```").textStyle());
    }

    @Test
    void rejectsCardWithMissingRequiredField() {
        String incomplete = CARD.replace("  \"cutRhythm\": \"前快后慢\",\n", "");
        assertThrows(IllegalArgumentException.class, () -> TrendTechniqueCard.parse(incomplete));
    }

    @Test
    void parsesFourAttentionLayersAndNotReusableBoundary() {
        String layered = CARD.replace("\"heronTemplateFit\"",
            "\"notReusable\": [\"真人手部特写不可复用\"],\n"
                + "  \"hook\": {\"type\":\"number_shock\",\"firstFramePromise\":\"三秒看到翻倍\","
                + "\"curiosityGap\":\"为什么不是线性增长\"},\n"
                + "  \"retention\": {\"beatDensity\":0.4,\"devices\":[\"每两秒加一层\"],"
                + "\"cliffNote\":\"第 8 秒可能划走\"},\n"
                + "  \"payoff\": {\"type\":\"数字落地\",\"atSeconds\":18,"
                + "\"promise\":\"最终层数对上开场数字\"},\n"
                + "  \"share\": {\"trigger\":\"反常识\",\"identityLine\":\"原来不是线性\"},\n"
                + "  \"heronTemplateFit\"");

        TrendTechniqueCard card = TrendTechniqueCard.parse(layered);

        assertEquals("三秒看到翻倍", card.hook().firstFramePromise());
        assertEquals("为什么不是线性增长", card.hook().curiosityGap());
        assertEquals(0.4, card.retention().beatDensity());
        assertEquals(List.of("每两秒加一层"), card.retention().devices());
        assertEquals("数字落地", card.payoff().type());
        assertEquals("最终层数对上开场数字", card.payoff().promise());
        assertEquals("原来不是线性", card.share().identityLine());
        assertEquals(List.of("真人手部特写不可复用"), card.notReusable());
    }

    @Test
    void legacyCardWithoutFourLayersStillParses() {
        TrendTechniqueCard card = TrendTechniqueCard.parse(CARD);

        assertEquals("反常识提问", card.hook().type());
        assertEquals(0.4, card.retention().beatDensity());
        assertEquals("", card.payoff().promise());
        assertEquals(List.of(), card.notReusable());
    }

    @Test
    void rejectsUnknownTemplateClaimWithoutReason() {
        String invalid = CARD.replace("news-rank-9x16：适合排行反差，需补证据层级", "");
        assertThrows(IllegalArgumentException.class, () -> TrendTechniqueCard.parse(invalid));
    }
}
