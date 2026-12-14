package org.dromara.heron.content.source;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.support.Crawl4aiScrapeClient;
import org.dromara.heron.kernel.support.FirecrawlScrapeClient;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.function.Supplier;

/**
 * 图文研究取证正文：默认直连白名单 HTTP；直连不可用且配了 Key 时按需走 Firecrawl，再失败可试 Crawl4AI。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleResearchBodyFetcher {

    /** 与 ArticleAutoContent 的正文闸共用一个阈值：选择器抽不出这么多字就不算可用正文。 */
    public static final int MIN_READABLE_CHARS = 350;

    private final NewsSourceFetcher direct;
    private final FirecrawlScrapeClient firecrawl;
    private final Crawl4aiScrapeClient crawl4ai;

    /** 补充来源等尽力而为的场景：只直连，失败由调用方记录并跳过。 */
    public NewsArticleBody fetch(URI url, boolean sameHost, int maxCodePoints) {
        return direct.fetchArticle(url, sameHost, maxCodePoints);
    }

    /**
     * 主来源取证：直连可用就直接用；否则按需 Firecrawl，再按需 Crawl4AI；都失败时抛出直连原因。
     */
    public NewsArticleBody fetchReadable(URI url, String selector, int maxCodePoints) {
        HeronBusinessException first;
        try {
            NewsArticleBody body = direct.fetchArticle(url, true, maxCodePoints);
            if (readable(body, selector)) {
                return body;
            }
            first = new HeronBusinessException(400, "article_auto_source_short",
                "正文取证闸：原页缺乏可用正文，不能按热榜摘要写作");
        } catch (HeronBusinessException e) {
            first = e;
        }
        if (firecrawl.configured()) {
            NewsArticleBody body = tryManagedScrape(() -> firecrawl.scrapeArticle(url, maxCodePoints),
                FirecrawlScrapeClient.BODY_SELECTOR, "firecrawl_source_short", url, "Firecrawl", first.getCode());
            if (body != null) {
                return body;
            }
        }
        if (crawl4ai.configured()) {
            NewsArticleBody body = tryManagedScrape(() -> crawl4ai.scrapeArticle(url, maxCodePoints),
                Crawl4aiScrapeClient.BODY_SELECTOR, "crawl4ai_source_short", url, "Crawl4AI", first.getCode());
            if (body != null) {
                return body;
            }
        }
        throw first;
    }

    private NewsArticleBody tryManagedScrape(Supplier<NewsArticleBody> scrape, String managedSelector,
                                             String shortCode, URI url, String provider, String directReason) {
        try {
            NewsArticleBody body = scrape.get();
            if (!readable(body, managedSelector)) {
                throw new HeronBusinessException(409, shortCode,
                    provider + " 正文不足 " + MIN_READABLE_CHARS + " 字");
            }
            log.info("直连正文不可用，已按需改用 {} url={} directReason={}", provider, url, directReason);
            return body;
        } catch (HeronBusinessException e) {
            log.warn("{} 按需取证失败，继续下一替补 url={} code={}", provider, url, e.getCode());
            return null;
        }
    }

    /**
     * 云服务的 Markdown 有固定的 HTML 容器，重读冻结原文时也按该容器抽取。
     * 直连 HTML 使用站点配置的选择器。
     */
    public static String bodySelector(String html, String configured) {
        if (html == null) {
            return configured;
        }
        if (html.startsWith("<article id=\"heron-firecrawl-body\"")) {
            return FirecrawlScrapeClient.BODY_SELECTOR;
        }
        if (html.startsWith("<article id=\"heron-crawl4ai-body\"")) {
            return Crawl4aiScrapeClient.BODY_SELECTOR;
        }
        return configured;
    }

    /** 选择器能否从这段 HTML 抽出可用正文；选择器为空或非法都算不可用。 */
    static boolean readable(NewsArticleBody body, String selector) {
        try {
            return Jsoup.parse(body.html()).select(selector).text().strip().length() >= MIN_READABLE_CHARS;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
