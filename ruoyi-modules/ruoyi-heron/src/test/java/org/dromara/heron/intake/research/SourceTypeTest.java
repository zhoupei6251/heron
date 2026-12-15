package org.dromara.heron.intake.research;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 主题接入/决策里的来源形态要能落到四个研究来源类型，未知值不静默降级成新闻。 */
class SourceTypeTest {

    @Test
    void topicSourceTypesMapToCanonicalResearchTypes() {
        assertThat(SourceType.fromTopicSource("RSS")).isEqualTo("news");
        assertThat(SourceType.fromTopicSource("HOT")).isEqualTo("news");
        assertThat(SourceType.fromTopicSource("NEWS")).isEqualTo("news");
        assertThat(SourceType.fromTopicSource("NEWS_EXPLAINER")).isEqualTo("news");
        assertThat(SourceType.fromTopicSource("DATASET")).isEqualTo("dataset");
        assertThat(SourceType.fromTopicSource("DATA")).isEqualTo("dataset");
        assertThat(SourceType.fromTopicSource("TREND")).isEqualTo("trend");
        assertThat(SourceType.fromTopicSource("KNOWLEDGE_PACK")).isEqualTo("knowledge_pack");
        assertThat(SourceType.fromTopicSource("knowledge")).isEqualTo("knowledge_pack");
        assertThat(SourceType.fromTopicSource(null)).isEqualTo("news");
        assertThatThrownBy(() -> SourceType.fromTopicSource("auto"))
            .hasMessageContaining("未知研究来源类型");
    }
}
