package org.dromara.heron.article.pipeline;

import org.dromara.heron.api.contract.NewsArticleBody;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 多来源语料：单来源逐字不变；补充来源带出处；失败来源不冒充证据。 */
class ArticleSourceCorpusTest {

    private static final NewsArticleBody PRIMARY =
        new NewsArticleBody("https://a.example.com/news/1", LocalDateTime.of(2026, 12, 8, 1, 0),
            "<html/>", "a".repeat(64));

    @Test
    void singleSourceTextStaysByteIdentical() {
        var corpus = ArticleSourceCorpus.single(PRIMARY, "主来源正文");
        assertThat(corpus.text()).isEqualTo("主来源正文");
        assertThat(corpus.sourceCount()).isEqualTo(1);
        assertThat(corpus.publisherCount()).isEqualTo(1);
    }

    @Test
    void fetchedSupplementIsLabeledAndCountedByPublisher() {
        var corpus = new ArticleSourceCorpus(PRIMARY, "主来源正文", List.of(
            new ArticleSourceCorpus.Source("https://b.example.com/p/2", "B媒体", "article",
                "b".repeat(64), "42", "补充事实：参数与时间线", "FETCHED", ""),
            new ArticleSourceCorpus.Source("https://c.example.com/p/3", "C媒体", "article",
                "", null, "", "FAILED", "news_source_unreachable")), null);

        assertThat(corpus.text()).contains("主来源正文").contains("【来源 2｜B媒体｜https://b.example.com/p/2】")
            .contains("补充事实：参数与时间线").doesNotContain("https://c.example.com/p/3");
        assertThat(corpus.sourceCount()).isEqualTo(2);
        assertThat(corpus.publisherCount()).isEqualTo(2);
    }

    @Test
    void corpusRoundTripKeepsTextAndHash() {
        var corpus = new ArticleSourceCorpus(PRIMARY, "主来源正文", List.of(
            new ArticleSourceCorpus.Source("https://b.example.com/p/2", "B媒体", "article",
                "b".repeat(64), "42", "补充事实", "FETCHED", "")), null);
        var restored = ArticleSourceCorpus.read(corpus.toJson().toString());

        assertThat(restored.text()).isEqualTo(corpus.text());
        assertThat(restored.contentHash()).isEqualTo(corpus.contentHash());
        assertThat(restored.sourceCount()).isEqualTo(2);
    }

    @Test
    void contentHashChangesWhenSupplementChanges() {
        var first = new ArticleSourceCorpus(PRIMARY, "主来源正文", List.of(
            new ArticleSourceCorpus.Source("https://b.example.com/p/2", "B媒体", "article",
                "b".repeat(64), "42", "补充事实 A", "FETCHED", "")), null);
        var second = new ArticleSourceCorpus(PRIMARY, "主来源正文", List.of(
            new ArticleSourceCorpus.Source("https://b.example.com/p/2", "B媒体", "article",
                "b".repeat(64), "42", "补充事实 B", "FETCHED", "")), null);

        assertThat(first.contentHash()).isNotEqualTo(second.contentHash());
    }
}
