package org.dromara.heron.article.workbench;

import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.persistence.mapper.HeronArticleArtifactMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 近期视觉方向摘要：按 PLAN 元数据统计，旧产物与坏元数据忽略。 */
class ArticleArtifactServiceRegressionTest {

    @Test
    void recentPlanStyleCardsCountsPlansAndIgnoresLegacyOrBrokenMetadata() {
        HeronArticleArtifactMapper mapper = mock(HeronArticleArtifactMapper.class);
        when(mapper.selectList(any())).thenReturn(new ArrayList<>(List.of(
            artifact(3L, "{\"visualStyleCard\":\"flat-editorial\"}"),
            artifact(2L, "{\"visualStyleCard\":\"flat-editorial\"}"),
            artifact(1L, "{\"visualStyleCard\":\"plain-sketch\"}"),
            artifact(0L, "{\"schema\":\"article-plan/1\"}"),
            artifact(-1L, "not-json"))));

        Map<String, Integer> counts = new ArticleArtifactService(mapper).recentPlanStyleCards(20);

        assertEquals(2, counts.get("flat-editorial"));
        assertEquals(1, counts.get("plain-sketch"));
        assertEquals(2, counts.size());
    }

    private static HeronArticleArtifact artifact(long id, String metadata) {
        var artifact = new HeronArticleArtifact();
        artifact.setId(id);
        artifact.setMetadataJson(metadata);
        return artifact;
    }
}
