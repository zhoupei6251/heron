package org.dromara.heron.video.media;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 导演参考卡货架：读取 classpath 弹药桶 {@code prompt/reference-cards/video/} 下的 Markdown 卡。
 *
 * <p>{@code video/_drafts/} 归档未上架草稿，不进入货架；卡片文件即唯一真源，增删文件即刻生效，不再维护数据库表。</p>
 */
@Slf4j
@Service
public class ReferenceCardService {

    static final String DEFAULT_PATTERN = "classpath*:prompt/reference-cards/video/**/*.md";
    private static final String ROOT_MARKER = "/prompt/reference-cards/video/";
    private static final String DRAFT_ROOT = "_drafts/";
    private static final String CARD_ID = "[\\w\\u4e00-\\u9fa5-]{1,80}(/[\\w\\u4e00-\\u9fa5-]{1,80}){1,2}";

    private final String cardPattern;
    private final PathMatchingResourcePatternResolver resolver;

    /** Spring 装配入口：扫描 classpath 下的视频线参考卡目录。 */
    public ReferenceCardService() {
        this(DEFAULT_PATTERN);
    }

    /**
     * 按资源模式扫描参考卡；单测可传入测试资源模式。
     *
     * @param cardPattern Spring 资源 Ant 模式，例如 {@code classpath*:prompt/reference-cards/video/**}{@code /*.md}
     */
    ReferenceCardService(String cardPattern) {
        this.cardPattern = cardPattern;
        this.resolver = new PathMatchingResourcePatternResolver(ReferenceCardService.class.getClassLoader());
    }

    /** 可发送给导演的标题与正文。 */
    public record Card(String title, String body) { }

    /**
     * @return 已上架参考卡，按 id 索引；{@code video/_drafts/} 与说明文件不会返回
     * @throws HeronBusinessException 503 {@code reference_cards_unavailable}：资源扫描或读取失败
     */
    public Map<String, Card> loadShelf() {
        Resource[] resources;
        try {
            resources = resolver.getResources(cardPattern);
        } catch (IOException e) {
            log.warn("参考卡货架扫描失败 pattern={}", cardPattern, e);
            throw new HeronBusinessException(503, "reference_cards_unavailable", "弹药桶参考卡无法扫描", e);
        }
        List<Resource> ordered = new ArrayList<>(List.of(resources));
        ordered.sort(Comparator.comparing(ReferenceCardService::urlOf));
        Map<String, Card> cards = new LinkedHashMap<>();
        for (Resource resource : ordered) {
            String relative = relativePath(urlOf(resource));
            if (relative == null || relative.startsWith(DRAFT_ROOT) || relative.equals("README.md")
                || !relative.endsWith(".md")) {
                continue;
            }
            String id = relative.substring(0, relative.length() - 3);
            if (!id.matches(CARD_ID)) {
                log.warn("参考卡文件名不合规，已拒绝入库 path={} id={}", relative, id);
                throw new HeronBusinessException(503, "reference_cards_invalid", "参考卡 id 不合法：" + relative);
            }
            String body;
            try {
                body = resource.getContentAsString(StandardCharsets.UTF_8);
            } catch (IOException | RuntimeException e) {
                log.warn("参考卡读取失败 id={}", id, e);
                throw new HeronBusinessException(503, "reference_cards_unavailable", "参考卡无法读取：" + id, e);
            }
            cards.putIfAbsent(id, new Card(titleOf(body, id), body));
        }
        if (cards.isEmpty()) {
            log.warn("参考卡货架为空 pattern={}，导演将只看到可执行配方", cardPattern);
        }
        return Map.copyOf(cards);
    }

    private static String urlOf(Resource resource) {
        try {
            return resource.getURL().toString();
        } catch (IOException e) {
            throw new HeronBusinessException(503, "reference_cards_unavailable", "参考卡资源地址无法解析", e);
        }
    }

    private static String relativePath(String url) {
        int marker = url.indexOf(ROOT_MARKER);
        if (marker < 0) {
            return null;
        }
        String encoded = url.substring(marker + ROOT_MARKER.length());
        return URLDecoder.decode(encoded.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    /** 取 frontmatter 的 title / name / 一句话，退回首行标题与路径末段。 */
    private static String titleOf(String body, String id) {
        if (body.startsWith("---")) {
            int end = body.indexOf("\n---", 3);
            if (end > 0) {
                for (String line : body.substring(3, end).split("\n")) {
                    String trimmed = line.trim();
                    for (String key : List.of("title:", "name:", "一句话:")) {
                        if (trimmed.startsWith(key) && trimmed.length() > key.length()) {
                            return trimmed.substring(key.length()).trim();
                        }
                    }
                }
            }
        }
        for (String line : body.lines().toList()) {
            if (line.startsWith("# ") && line.length() > 2) {
                return line.substring(2).trim();
            }
        }
        return id.substring(id.lastIndexOf('/') + 1);
    }
}
