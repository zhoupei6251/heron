package org.dromara.heron.intake.research;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 研究简报只接受可追溯来源编号，冲突必须真的有两个来源。 */
class ArticleResearchBriefTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void parsesConfirmedFactsAndConflict() {
        ArticleResearchBrief brief = ArticleResearchBrief.from(JSON.readTree("""
            {
              "confirmed_facts": [{"fact": "产品于 12 月 8 日发布", "sources": [1, 2]}],
              "conflicts": [{"topic": "价格是否上调", "positions": [
                {"source": 1, "claim": "标准版维持原价"},
                {"source": 2, "claim": "标准版上调 200 元"}], "handling": "正文标注两方说法并说明待官方确认"}],
              "new_information": ["新增了卫星通信"],
              "background": ["上一代发布于去年"],
              "inferences": ["可能影响换机节奏"],
              "gaps": ["国行价格尚未公布"]
            }
            """), 2);

        assertThat(brief.confirmedFacts()).hasSize(1);
        assertThat(brief.conflicts()).hasSize(1);
        assertThat(brief.conflicts().getFirst().positions()).hasSize(2);
        assertThat(brief.contentHash()).hasSize(64);
        assertThat(brief.promptText()).contains("确认事实").contains("来源1").contains("冲突");
    }

    @Test
    void rejectsSourceOutsideCorpus() {
        assertThatThrownBy(() -> ArticleResearchBrief.from(JSON.readTree("""
            {"confirmed_facts": [{"fact": "某事实已经被多个来源确认", "sources": [3]}],
             "conflicts": [], "new_information": [], "background": [], "inferences": [], "gaps": []}
            """), 2))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("来源编号越界");
    }

    @Test
    void rejectsConflictWithOneSide() {
        assertThatThrownBy(() -> ArticleResearchBrief.from(JSON.readTree("""
            {"confirmed_facts": [], "conflicts": [{"topic": "价格是否上调", "positions": [
              {"source": 1, "claim": "标准版涨价二百元"}], "handling": "标注待确认"}],
             "new_information": [], "background": [], "inferences": [], "gaps": []}
            """), 2))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("两个来源");
    }

    /** 同题共识是信息增量的判断基线；旧简报没有这个字段，按空处理，不因此退稿。 */
    @Test
    void consensusIsOptionalAndRoundTrips() {
        ArticleResearchBrief legacy = ArticleResearchBrief.from(JSON.readTree("""
            {"confirmed_facts": [], "conflicts": [], "new_information": [], "background": [],
             "inferences": [], "gaps": []}
            """), 1);
        assertThat(legacy.consensus()).isEmpty();

        ArticleResearchBrief brief = ArticleResearchBrief.from(JSON.readTree("""
            {"confirmed_facts": [], "conflicts": [], "new_information": [], "background": [],
             "inferences": [], "gaps": [], "consensus": ["各来源都提到 12 月 8 日开放"]}
            """), 1);
        assertThat(brief.promptText()).contains("同题共识");
        assertThat(ArticleResearchBrief.read(brief.toJson(), 1).consensus())
            .containsExactly("各来源都提到 12 月 8 日开放");
    }

    @Test
    void hashIsStableAcrossRoundTrip() {
        String json = """
            {"confirmed_facts": [{"fact": "同一事实被多个来源确认", "sources": [1]}], "conflicts": [],
             "new_information": ["新信息"], "background": ["背景"], "inferences": ["推断"], "gaps": ["缺口"]}
            """;
        ArticleResearchBrief first = ArticleResearchBrief.from(JSON.readTree(json), 1);
        ArticleResearchBrief second = ArticleResearchBrief.read(first.toJson(), 1);
        assertThat(second.contentHash()).isEqualTo(first.contentHash());
    }
}
