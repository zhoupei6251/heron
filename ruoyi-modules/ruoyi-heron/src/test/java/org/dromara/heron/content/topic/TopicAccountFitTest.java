package org.dromara.heron.content.topic;

import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronTopic;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 账号适配必须来自真实画像，且同一话题在不同账号上得到不同结果。 */
class TopicAccountFitTest {

    @Test
    void noProfileKeepsNeutralValueAndSaysSo() {
        var fit = TopicFeatureScorer.accountFit(null, topic("国产大模型发布新版本", "technology"));
        assertThat(fit.score()).isEqualTo(TopicFeatureScorer.UNPROFILED_ACCOUNT_FIT);
        assertThat(fit.method()).isEqualTo("unprofiled");
        assertThat(fit.profileVersion()).isEqualTo("unprofiled");
    }

    @Test
    void topicAndPatternMatchesRaiseFit() {
        var profile = profile("tech", List.of("大模型", "芯片"), List.of("发布"), List.of());
        var fit = TopicFeatureScorer.accountFit(profile, topic("国产大模型发布新版本", "technology"));

        assertThat(fit.score()).isGreaterThan(0.70);
        assertThat(fit.matched()).anyMatch(item -> item.contains("大模型"));
        assertThat(fit.matched()).anyMatch(item -> item.contains("发布"));
        assertThat(fit.profileVersion()).isEqualTo("v7");
        assertThat(fit.profileHash()).isEqualTo("a".repeat(64));
    }

    @Test
    void negativeExampleLowersFitBelowHoldThreshold() {
        var profile = profile("tech", List.of("大模型"), List.of(), List.of("发布会"));
        var fit = TopicFeatureScorer.accountFit(profile, topic("某公司发布会取消", "technology"));

        assertThat(fit.score()).isLessThan(0.30);
        assertThat(fit.conflicts()).contains("发布会");
    }

    @Test
    void sameTopicScoresDifferentlyPerAccount() {
        var tech = profile("tech", List.of("芯片"), List.of(), List.of());
        var life = profile("life", List.of("育儿", "健康"), List.of(), List.of());
        var topic = topic("国产芯片量产", "technology");

        assertThat(TopicFeatureScorer.accountFit(tech, topic).score())
            .isGreaterThan(TopicFeatureScorer.accountFit(life, topic).score());
    }

    private static AccountProfileSnapshot profile(String account, List<String> topics, List<String> patterns,
                                                  List<String> negatives) {
        return new AccountProfileSnapshot(account, "v7", "ACTIVE", List.of("toutiao"), "科技读者",
            topics, "克制", List.of(), null, patterns, negatives, "a".repeat(64), null, null);
    }

    private static HeronTopic topic(String title, String category) {
        HeronTopic topic = new HeronTopic();
        topic.setTitle(title);
        topic.setCategory(category);
        return topic;
    }
}
