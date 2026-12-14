package org.dromara.heron.article.workbench;

import org.dromara.heron.content.topic.TopicSourceRef;
import org.dromara.heron.content.topic.TopicFrozenSourceResolver;
import org.dromara.heron.config.properties.TopicConsumerProperties;
import org.dromara.heron.article.workbench.ArticleArtifactService;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TopicArticleConsumerTest {

    @Test
    void shadowDispatchStartsOnlySameSourceAndKeepsLegacyEditorialTitle() {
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
        when(launch.launchShadow(anyLong(), any(), anyLong()))
            .thenReturn(new TopicArticleLaunchService.Launch(700L, 800L, 900L, false));

        var consumer = consumer(policy, decisions, topics, frozen, launch);

        var dispatch = consumer.dispatchShadow(expectation("https://example.com/same", "article .body",
            "LEGACY 编辑标题"), 1L, Map.of(3L, "article .body"));

        assertThat(dispatch).isNotNull();
        assertThat(dispatch.decisionId()).isEqualTo(22L);
        assertThat(dispatch.matchStatus()).isEqualTo("FULL");
        assertThat(dispatch.mismatches()).isEmpty();
        assertThat(dispatch.title()).isEqualTo("LEGACY 编辑标题");
        ArgumentCaptor<TopicArticleLaunchService.Command> command =
            ArgumentCaptor.forClass(TopicArticleLaunchService.Command.class);
        verify(launch).launchShadow(org.mockito.ArgumentMatchers.eq(22L), command.capture(),
            org.mockito.ArgumentMatchers.eq(1L));
        // V3 Run 用 LEGACY 的标题作为编辑输入；项目身份仍是 Topic，两者不在这里混用。
        assertThat(command.getValue().title()).isEqualTo("LEGACY 编辑标题");
        assertThat(command.getValue().expectedSourceSha256()).isEqualTo("a".repeat(64));
        assertThat(command.getValue().url()).isEqualTo("https://example.com/same");
    }

    @Test
    void shadowDispatchSkipsDecisionWithDifferentSelector() {
        var policy = mock(TopicConsumerProperties.class);
        when(policy.articleShadowEnabled("fixture")).thenReturn(true);
        var decisions = mock(HeronTopicDecisionMapper.class);
        var topics = mock(HeronTopicMapper.class);
        var frozen = mock(TopicFrozenSourceResolver.class);
        var launch = mock(TopicArticleLaunchService.class);
        when(decisions.selectList(any())).thenReturn(List.of(decision(22L, 202L, 222L)));
        when(topics.selectById(202L)).thenReturn(topic(202L, "同一主题"));
        when(frozen.refs(202L, 222L)).thenReturn(List.of(
            new TopicSourceRef("NEWS", "b", "publisher", "https://example.com/same", 3L)));

        var dispatch = consumer(policy, decisions, topics, frozen, launch)
            .dispatchShadow(expectation("https://example.com/same", "article .other", "标题"),
                1L, Map.of(3L, "article .body"));

        assertThat(dispatch).isNull();
        verify(launch, never()).launchShadow(anyLong(), any(), anyLong());
    }

    @Test
    void shadowDispatchMarksPartialWhenFormatContractDiffers() {
        var policy = mock(TopicConsumerProperties.class);
        when(policy.articleShadowEnabled("fixture")).thenReturn(true);
        var decisions = mock(HeronTopicDecisionMapper.class);
        var topics = mock(HeronTopicMapper.class);
        var frozen = mock(TopicFrozenSourceResolver.class);
        var launch = mock(TopicArticleLaunchService.class);
        when(decisions.selectList(any())).thenReturn(List.of(decision(22L, 202L, 222L)));
        when(topics.selectById(202L)).thenReturn(topic(202L, "同一主题"));
        when(frozen.refs(202L, 222L)).thenReturn(List.of(
            new TopicSourceRef("NEWS", "b", "publisher", "https://example.com/same", 3L)));
        when(launch.launchShadow(anyLong(), any(), anyLong()))
            .thenReturn(new TopicArticleLaunchService.Launch(700L, 800L, 900L, false));
        var expectation = new TopicArticleConsumer.ShadowExpectation("fixture", "https://example.com/same",
            "a".repeat(64), "article .body", "标题", "openverse", "deep-explainer-v1", 3L);

        var dispatch = consumer(policy, decisions, topics, frozen, launch)
            .dispatchShadow(expectation, 1L, Map.of(3L, "article .body"));

        assertThat(dispatch).isNotNull();
        assertThat(dispatch.matchStatus()).isEqualTo("PARTIALLY_MATCHED");
        assertThat(dispatch.mismatches()).containsExactly("formatProfile");
    }

    private static TopicArticleConsumer consumer(TopicConsumerProperties policy,
                                                 HeronTopicDecisionMapper decisions, HeronTopicMapper topics,
                                                 TopicFrozenSourceResolver frozen, TopicArticleLaunchService launch) {
        return new TopicArticleConsumer(policy, decisions, topics, frozen, launch,
            mock(HeronProductionTaskMapper.class), mock(HeronArticleVersionMapper.class),
            mock(HeronArticleArtifactMapper.class), mock(ArticleArtifactService.class));
    }

    private static TopicArticleConsumer.ShadowExpectation expectation(String url, String selector, String title) {
        return new TopicArticleConsumer.ShadowExpectation("fixture", url, "a".repeat(64), selector, title,
            "openverse", TopicArticleConsumer.DEFAULT_FORMAT_PROFILE, 3L);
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
