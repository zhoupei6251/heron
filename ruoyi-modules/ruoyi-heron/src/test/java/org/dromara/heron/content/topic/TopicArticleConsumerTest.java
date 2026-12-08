package org.dromara.heron.content.topic;

import org.dromara.heron.config.properties.TopicConsumerProperties;
import org.dromara.heron.content.article.application.ArticleArtifactService;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.persistence.mapper.HeronArticleArtifactMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTopicDecisionMapper;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TopicArticleConsumerTest {

    @Test
    void shadowDispatchOnlyStartsDecisionWithLegacySourceUrlAndHash() {
        var policy = mock(TopicConsumerProperties.class);
        when(policy.articleShadowEnabled("fixture")).thenReturn(true);
        var decisions = mock(HeronTopicDecisionMapper.class);
        var topics = mock(HeronTopicMapper.class);
        var frozen = mock(TopicFrozenSourceResolver.class);
        var launch = mock(TopicArticleLaunchService.class);

        HeronTopicDecision other = decision(11L, 101L, 111L);
        HeronTopicDecision same = decision(22L, 202L, 222L);
        when(decisions.selectList(any())).thenReturn(List.of(other, same));
        when(topics.selectById(101L)).thenReturn(topic(101L, "别的主题"));
        when(topics.selectById(202L)).thenReturn(topic(202L, "同一主题"));
        when(frozen.refs(101L, 111L)).thenReturn(List.of(
            new TopicSourceRef("NEWS", "a", "publisher", "https://example.com/other", 3L)));
        when(frozen.refs(202L, 222L)).thenReturn(List.of(
            new TopicSourceRef("NEWS", "b", "publisher", "https://example.com/same", 3L)));
        when(launch.launch(anyLong(), any(), anyLong()))
            .thenReturn(new TopicArticleLaunchService.Launch(700L, 800L, 900L, false));

        var consumer = new TopicArticleConsumer(policy, decisions, topics, frozen, launch,
            mock(HeronProductionTaskMapper.class), mock(HeronArticleVersionMapper.class),
            mock(HeronArticleArtifactMapper.class), mock(ArticleArtifactService.class));

        var dispatch = consumer.dispatchShadow("fixture", 1L, "openverse",
            Map.of(3L, "article .body"), "https://example.com/same", "a".repeat(64));

        assertThat(dispatch).isNotNull();
        assertThat(dispatch.decisionId()).isEqualTo(22L);
        assertThat(dispatch.snapshotItemId()).isEqualTo(222L);
        ArgumentCaptor<TopicArticleLaunchService.Command> command =
            ArgumentCaptor.forClass(TopicArticleLaunchService.Command.class);
        verify(launch).launch(org.mockito.ArgumentMatchers.eq(22L), command.capture(),
            org.mockito.ArgumentMatchers.eq(1L));
        assertThat(command.getValue().expectedSourceSha256()).isEqualTo("a".repeat(64));
        assertThat(command.getValue().url()).isEqualTo("https://example.com/same");
    }

    private static HeronTopicDecision decision(long id, long topicId, long snapshotItemId) {
        HeronTopicDecision decision = new HeronTopicDecision();
        decision.setId(id);
        decision.setTopicId(topicId);
        decision.setSnapshotItemId(snapshotItemId);
        decision.setAccountId("fixture");
        decision.setLine("ARTICLE");
        decision.setDecision("ELIGIBLE");
        return decision;
    }

    private static HeronTopic topic(long id, String title) {
        HeronTopic topic = new HeronTopic();
        topic.setId(id);
        topic.setTitle(title);
        return topic;
    }
}
