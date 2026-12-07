package org.dromara.heron.content.topic;

import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronTopicSnapshotItem;
import org.dromara.heron.domain.HeronTopicSource;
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
 * URL 回到 heron_topic_source 按 sourceItemId 对齐，不再反查旧 HeronNewsCandidate 证据。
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
                row.getPublisher(), row.getUrl(), null));
        }
        return refs;
    }

    /** 第一条可追溯 HTTPS 来源；无可核验来源时返回 null，由证据门禁拒绝发布。 */
    public TopicSourceRef firstHttps(long topicId, Long snapshotItemId) {
        return refs(topicId, snapshotItemId).stream()
            .filter(ref -> isHttps(ref.url()))
            .findFirst()
            .orElse(null);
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

    static boolean isHttps(String url) {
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
