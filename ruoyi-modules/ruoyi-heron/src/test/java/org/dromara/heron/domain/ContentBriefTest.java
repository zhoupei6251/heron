package org.dromara.heron.domain;

import org.dromara.heron.domain.enums.ProductionBizType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContentBriefTest {

    @Test
    void mapsEveryConcreteSourceToLegacyType() {
        assertThat(LegacyBizTypeAdapter.toLegacy(brief(ContentBrief.Source.news)))
            .isEqualTo(ProductionBizType.news_explainer);
        assertThat(LegacyBizTypeAdapter.toLegacy(brief(ContentBrief.Source.dataset)))
            .isEqualTo(ProductionBizType.data_board);
        assertThat(LegacyBizTypeAdapter.toLegacy(brief(ContentBrief.Source.trend)))
            .isEqualTo(ProductionBizType.trend_insight);
        assertThat(LegacyBizTypeAdapter.toLegacy(brief(ContentBrief.Source.knowledge_pack)))
            .isEqualTo(ProductionBizType.knowledge_explainer);
    }

    @Test
    void refusesToInventSourceForUnifiedQueue() {
        assertThatThrownBy(() -> LegacyBizTypeAdapter.fromLegacy(ProductionBizType.vibe_video))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LegacyBizTypeAdapter.fromLegacy(ProductionBizType.music_video))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsArticleKnowledgePackCombination() {
        assertThatThrownBy(() -> new ContentBrief(ContentBrief.Source.knowledge_pack,
            ContentBrief.Format.article, ContentBrief.Mode.template, ContentBrief.RiskTier.low))
            .isInstanceOf(IllegalArgumentException.class);
    }

    private static ContentBrief brief(ContentBrief.Source source) {
        return new ContentBrief(source, ContentBrief.Format.video, ContentBrief.Mode.template,
            ContentBrief.RiskTier.medium);
    }
}
