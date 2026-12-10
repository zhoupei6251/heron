package org.dromara.heron.content.research;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.content.source.ArticleResearchBodyFetcher;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * 新闻研究适配器：唯一允许调用 HTML 抓取的来源适配器。
 *
 * <p>保留 sourceItemId、URL、正文状态、榜序、原始热度与证据定位；正文抓取失败只标
 * {@code FAILED}，不换源、不退回标题。非新闻来源不经过本适配器。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NewsResearchAdapter implements TopicSourceAdapter {

    /** 与图文自动任务一致的正文前缀长度；哈希仍取整篇响应。 */
    private static final int MAX_CODE_POINTS = 60_000;

    private final ArticleResearchBodyFetcher fetcher;

    @Override
    public String sourceType() {
        return SourceType.NEWS;
    }

    @Override
    public ResearchOutcome resolve(ResearchRef ref, JsonNode input) {
        JsonNode context = input == null ? null : input;
        String url = ref.url() != null ? ref.url()
            : (context == null ? null : context.path("url").asString());
        if (url == null || url.isBlank()) {
            throw new HeronBusinessException(400, "research_ref_url", "新闻研究引用缺少正文链接");
        }
        String selector = context == null ? null : context.path("selector").asString(null);
        // 直连拿不到可用正文时才按需走 Firecrawl；返回的正文与哈希一致，后续证据链不改口径。
        NewsArticleBody body = fetcher.fetchReadable(URI.create(url), selector, MAX_CODE_POINTS);
        String expectedSha = context == null ? "" : context.path("expectedSourceSha256").asString("").strip();
        if (!expectedSha.isEmpty() && !expectedSha.equals(body.htmlSha256())) {
            throw new HeronBusinessException(409, "article_v3_shadow_source_changed",
                "SHADOW 对照正文已变化：LEGACY 取证哈希与当前响应不一致");
        }

        String title = context == null ? null : context.path("title").asString(null);
        String summary = context == null ? null : context.path("summary").asString(null);
        String publisher = context == null ? null : context.path("publisher").asString(null);
        Double heat = context == null ? null : ResearchSupport.optionalDouble(context.path("heat"));
        Integer rank = context == null ? null : ResearchSupport.optionalInt(context.path("rankNo"));

        boolean failed = body.html() == null || body.html().isBlank();
        String bodyStatus = failed ? ArticleResearchPackage.BODY_FAILED : ArticleResearchPackage.BODY_FETCHED;

        List<EvidenceItem> evidence = new ArrayList<>();
        evidence.add(new EvidenceItem("url", body.url(), "正文链接", body.htmlSha256(), selector));
        if (ref.sourceItemId() != null) {
            evidence.add(new EvidenceItem("item", ref.sourceItemId(), "来源条目", summary, null));
        }

        ArticleResearchPackage pkg = ArticleResearchPackage.news(ref, title, body.html(), bodyStatus,
            heat, rank, List.copyOf(evidence), body.fetchedAt());
        TopicSourceDraft source = new TopicSourceDraft(SourceType.NEWS, ref.sourceItemId(), title, body.url(),
            publisher, rank, null, bodyStatus, null);

        List<SignalDraft> signals = new ArrayList<>();
        if (heat != null) {
            signals.add(new SignalDraft("HEAT", "heat", null, ref.windowKey(),
                BigDecimal.valueOf(heat), "1", null));
        }
        if (rank != null) {
            signals.add(new SignalDraft("RANK", "rank", null, ref.windowKey(),
                BigDecimal.valueOf(rank), "1", null));
        }
        log.debug("新闻研究解析完成 itemId={} bodyStatus={} rank={}", ref.sourceItemId(), bodyStatus, rank);
        return new ResearchOutcome(pkg, source, signals);
    }
}
