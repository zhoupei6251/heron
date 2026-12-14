package org.dromara.heron.intake.topic;

import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronTopicSnapshotItem;
import org.dromara.heron.domain.HeronTopicSource;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSnapshotItemMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSourceMapper;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 从冻结快照解析来源引用：快照项解释里冻结了 sourceItemId/sourceType/publisher/bodyStatus，
 * URL 回到 heron_topic_source 按 sourceItemId 对齐。
 *
 * <p>来源号（选择器配置键）只从同一条旧候选的冻结证据按 URL 精确回填；正文与哈希仍取当前
 * Topic 来源，不复制旧证据。没有候选的 Topic-only 来源保持 null。
 *
 * <p>旧格式快照没有冻结来源块时，退回主题最新来源条目，保持既有兼容路径；不抓取正文、不调模型。
 */
@Component
@RequiredArgsConstructor
public class TopicFrozenSourceResolver {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int SOURCE_LIMIT = 10;

    private final HeronTopicSourceMapper sources;
    private final HeronTopicSnapshotItemMapper items;
    private final HeronNewsCandidateMapper candidates;

    /** 主题下与冻结快照对齐的来源引用，按发布时间倒序。 */
    public List<TopicSourceRef> refs(long topicId, Long snapshotItemId) {
        Set<String> frozenItemIds = frozenSourceItemIds(snapshotItemId);
        List<HeronTopicSource> rows = sources.selectList(QueryBuilder.lambda(HeronTopicSource.class)
            .eq(HeronTopicSource::getTopicId, topicId)
            .isNotNull(HeronTopicSource::getUrl)
            .orderByDesc(HeronTopicSource::getPublishedAt)
            .orderByDesc(HeronTopicSource::getId)
            .last("LIMIT " + SOURCE_LIMIT).build());
        List<TopicSourceRef> refs = new ArrayList<>();
        for (HeronTopicSource row : rows) {
            if (!frozenItemIds.isEmpty() && !frozenItemIds.contains(row.getSourceItemId())) {
                continue;
            }
            refs.add(new TopicSourceRef(row.getSourceType(), row.getSourceItemId(),
                row.getPublisher(), row.getUrl(), sourceIdOf(row)));
        }
        return refs;
    }

    /**
     * 来源号只从同一条旧候选的冻结证据里按 URL 精确回填；Topic-only 来源没有候选，仍返回 null。
     *
     * <p>这不是“反查旧证据补正文”，只是把来源号补回配置键；URL 对不上就不猜，
     * 避免把别的来源的选择器套到当前页面上。
     */
    private Long sourceIdOf(HeronTopicSource row) {
        if (row.getLegacyCandidateId() == null || row.getUrl() == null || row.getUrl().isBlank()) return null;
        HeronNewsCandidate candidate = candidates.selectById(row.getLegacyCandidateId());
        if (candidate == null || candidate.getEvidence() == null || candidate.getEvidence().isBlank()) return null;
        try {
            JsonNode items = JSON.readTree(candidate.getEvidence()).path("items");
            for (JsonNode item : items) {
                if (!row.getUrl().equals(item.path("sourceUrl").asString(""))) continue;
                long sourceId = item.path("sourceId").asLong(0);
                if (sourceId > 0) return sourceId;
            }
        } catch (RuntimeException e) {
            return null;
        }
        return null;
    }

    /** 沙箱灰度只接受该快照明确冻结的来源；不得使用 refs 的历史回退路径。 */
    public boolean matchesFrozenSource(long topicId, Long snapshotItemId, long sourceId, String url) {
        Set<String> frozen = frozenSourceItemIds(snapshotItemId);
        if (sourceId <= 0 || url == null || url.isBlank() || frozen.isEmpty()) return false;
        return sources.selectList(QueryBuilder.lambda(HeronTopicSource.class)
                .eq(HeronTopicSource::getTopicId, topicId).eq(HeronTopicSource::getUrl, url)
                .in(HeronTopicSource::getSourceItemId, frozen).build()).stream()
            .anyMatch(row -> url.equals(row.getUrl()) && frozen.contains(row.getSourceItemId())
                && java.util.Objects.equals(sourceIdOf(row), sourceId));
    }

    /** 第一条可追溯 HTTPS 来源；无可核验来源时返回 null，由证据门禁拒绝发布。 */
    public TopicSourceRef firstHttps(long topicId, Long snapshotItemId) {
        return refs(topicId, snapshotItemId).stream()
            .filter(ref -> isHttps(ref.url()))
            .findFirst()
            .orElse(null);
    }

    /**
     * 按来源类型取第一条冻结来源。非新闻来源不抓 HTML，URL 允许为空，证据定位在 {@code sourceItemId}
     * （数据集键 / 知识包 id）上，因此不能复用只认 URL 的 {@link #refs} 查询。
     *
     * @param topicId        主题 ID
     * @param snapshotItemId 冻结快照项；为空时退回主题内该类型的全部来源
     * @param sourceType     {@code dataset} / {@code trend} / {@code knowledge_pack}
     * @return 来源引用；没有可追溯条目时返回 null，由启动入口给具名错误码
     */
    public TopicSourceRef firstOfType(long topicId, Long snapshotItemId, String sourceType) {
        Set<String> frozenItemIds = frozenSourceItemIds(snapshotItemId);
        List<HeronTopicSource> rows = sources.selectList(QueryBuilder.lambda(HeronTopicSource.class)
            .eq(HeronTopicSource::getTopicId, topicId)
            .eq(HeronTopicSource::getSourceType, sourceType)
            .orderByDesc(HeronTopicSource::getPublishedAt)
            .orderByDesc(HeronTopicSource::getId)
            .last("LIMIT " + SOURCE_LIMIT).build());
        for (HeronTopicSource row : rows) {
            if (row.getSourceItemId() == null || row.getSourceItemId().isBlank()) {
                continue;
            }
            if (!frozenItemIds.isEmpty() && !frozenItemIds.contains(row.getSourceItemId())) {
                continue;
            }
            return new TopicSourceRef(row.getSourceType(), row.getSourceItemId(),
                row.getPublisher(), row.getUrl(), sourceIdOf(row));
        }
        return null;
    }

    private Set<String> frozenSourceItemIds(Long snapshotItemId) {
        Set<String> itemIds = new LinkedHashSet<>();
        if (snapshotItemId == null) {
            return itemIds;
        }
        HeronTopicSnapshotItem item = items.selectById(snapshotItemId);
        if (item == null || item.getScoreExplanation() == null || item.getScoreExplanation().isBlank()) {
            return itemIds;
        }
        JsonNode root;
        try {
            root = JSON.readTree(item.getScoreExplanation());
        } catch (RuntimeException e) {
            return itemIds;
        }
        collectSourceItemIds(root, itemIds);
        JsonNode lines = root.path("lines");
        if (lines.isObject()) {
            lines.properties().forEach(lineEntry -> collectSourceItemIds(lineEntry.getValue(), itemIds));
        }
        return itemIds;
    }

    private static void collectSourceItemIds(JsonNode node, Set<String> itemIds) {
        JsonNode sources = node == null ? null : node.path("sources");
        if (sources == null || !sources.isArray()) {
            return;
        }
        for (JsonNode source : sources) {
            String itemId = source.path("sourceItemId").asText(null);
            if (itemId != null && !itemId.isBlank()) {
                itemIds.add(itemId);
            }
        }
    }

    /**
     * 冻结来源 URL 是否为可抓取的 https 地址。
     *
     * @param url 来源地址
     * @return 非空、可解析、scheme 为 https、有 host 且不带 userinfo 时为 true
     */
    public static boolean isHttps(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(url);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
