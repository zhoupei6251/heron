package org.dromara.heron.article.pipeline;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.strategy.ArticleTopicStrategy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 12 个题材策略的提示词契约：每个题材都进入策划输入与审核 system，且影响推荐格式。
 */
@DisplayName("图文题材策略：12 题材进入策划、审核与格式")
class ArticleTopicPromptContractRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    @DisplayName("每个题材策略都写入策划输入与审核提示词，且互不相同")
    void everyTopicEntersPlanAndReviewPrompts() {
        ArticleFormatProfile format = ArticleFormatProfile.resolve("deep-explainer");
        String plainReview = ArticlePrompts.reviewSystem(format);
        for (ArticleTopicStrategy topic : ArticleTopicStrategy.all()) {
            String plan = ArticlePrompts.planInput("标题", "原文", "简报", null, null, format, topic);
            var strategy = JSON.readTree(plan).path("topic_strategy");
            assertTrue(topic.id().equals(strategy.path("id").asString())
                && topic.editorialGoal().equals(strategy.path("editorial_goal").asString())
                && !strategy.path("forbidden").isEmpty(), topic.id());

            String review = ArticlePrompts.reviewSystem(format, topic);
            assertNotEquals(plainReview, review, topic.id());
            assertTrue(review.contains(topic.id()) && review.contains(topic.label())
                && review.contains(topic.editorialGoal()), topic.id());
            String preferred = ArticleTopicStrategy.preferredFormat(topic.id(), "standard");
            assertTrue(ArticleFormatProfile.isKnown(preferred), topic.id() + " 推荐格式未登记：" + preferred);
        }
    }
}
