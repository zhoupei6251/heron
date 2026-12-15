package org.dromara.heron.intake.topic;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronTopicSignal;
import org.dromara.heron.domain.HeronTopicSnapshotItem;
import org.dromara.heron.domain.HeronTopicSource;
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSignalMapper;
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
@Slf4j
@Component
@RequiredArgsConstructor
public class TopicFrozenSourceResolver {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int SOURCE_LIMIT = 10;

    private final HeronTopicSourceMapper sources;
    private final HeronTopicSnapshotItemMapper items;
    private final HeronNewsCandidateMapper candidates;
    private final HeronTopicSignalMapper signals;

    /**
     * 主题下与冻结快照对齐的来源引用，按发布时间倒序。
     *
     * <p>冻结边界是失败关闭：{@code snapshotItemId} 给了就必须解析出冻结来源 ID，
     * 解析失败或快照里没有来源时返回空，绝不回退到「主题下最新的来源」——那会把今天冻结的
     * 选题悄悄换成另一份证据。只有 {@code snapshotItemId} 为空（历史链路）才允许不限来源。
     */
    public List<TopicSourceRef> refs(long topicId, Long snapshotItemId) {
        Set<String> frozenItemIds = frozenSourceItemIds(snapshotItemId);
        if (snapshotItemId != null && frozenItemIds.isEmpty()) {
            log.warn("冻结快照里没有可解析的来源 ID，拒绝回退到主题最新来源 topicId={} snapshotItemId={}",
                topicId, snapshotItemId);
            return List.of();
        }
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
        if (snapshotItemId != null && frozenItemIds.isEmpty()) {
            log.warn("冻结快照里没有可解析的来源 ID，按类型取来源失败关闭 topicId={} snapshotItemId={} sourceType={}",
                topicId, snapshotItemId, sourceType);
            return null;
        }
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

    /**
     * 知识包选定的条目与版本：适配器解析时把 {@code entryIds} 冻结在 {@code KNOWLEDGE} 信号的
     * {@code metadata_json} 里、把锁定提交写在 {@code window_key} 上（{@code topic_source} 只存包 id）。
     * 启动入口读这份冻结值，拿不到就拒启动——不把整包当证据，也不在启动时重新选条目或换版本。
     *
     * @param topicId      主题 ID
     * @param sourceItemId 知识包 id（{@code topic_source.source_item_id}）
     * @return 冻结的条目与锁定提交；没有记录时条目为空
     */
    public KnowledgeSelection knowledgeSelection(long topicId, String sourceItemId) {
        return knowledgeSelection(topicId, null, sourceItemId);
    }

    /**
     * 带冻结快照的知识包选择：{@code snapshotItemId} 存在时只读快照里钉住的 {@code KNOWLEDGE} 信号 ID，
     * 不许回退到「该来源最新信号」——否则今天快照的条目/版本会被明天新来的信号悄悄换掉。
     */
    public KnowledgeSelection knowledgeSelection(long topicId, Long snapshotItemId, String sourceItemId) {
        if (sourceItemId == null || sourceItemId.isBlank()) return new KnowledgeSelection(List.of(), null);
        HeronTopicSource row = sources.selectOne(QueryBuilder.lambda(HeronTopicSource.class)
            .eq(HeronTopicSource::getTopicId, topicId)
            .eq(HeronTopicSource::getSourceType, SourceType.KNOWLEDGE_PACK)
            .eq(HeronTopicSource::getSourceItemId, sourceItemId.strip())
            .last("LIMIT 1").build());
        if (row == null) return new KnowledgeSelection(List.of(), null);
        HeronTopicSignal signal = resolveKnowledgeSignal(row, snapshotItemId);
        if (signal == null) return new KnowledgeSelection(List.of(), null);
        return selectionFromSignal(signal);
    }

    private HeronTopicSignal resolveKnowledgeSignal(HeronTopicSource row, Long snapshotItemId) {
        if (snapshotItemId == null) {
            return signals.selectOne(QueryBuilder.lambda(HeronTopicSignal.class)
                .eq(HeronTopicSignal::getTopicSourceId, row.getId())
                .eq(HeronTopicSignal::getSignalType, "KNOWLEDGE")
                .orderByDesc(HeronTopicSignal::getId)
                .last("LIMIT 1").build());
        }
        for (Long signalId : frozenSignalIds(snapshotItemId, "KNOWLEDGE")) {
            HeronTopicSignal signal = signals.selectById(signalId);
            if (signal == null || !"KNOWLEDGE".equals(signal.getSignalType())) continue;
            if (!java.util.Objects.equals(signal.getTopicSourceId(), row.getId())) continue;
            return signal;
        }
        log.warn("冻结快照里没有可匹配的知识包 KNOWLEDGE 信号 topicId={} snapshotItemId={} sourceItemId={}",
            row.getTopicId(), snapshotItemId, row.getSourceItemId());
        return null;
    }

    private KnowledgeSelection selectionFromSignal(HeronTopicSignal signal) {
        String pinned = signal.getWindowKey() == null || signal.getWindowKey().isBlank() ? null : signal.getWindowKey().strip();
        if (signal.getMetadataJson() == null || signal.getMetadataJson().isBlank()) {
            return new KnowledgeSelection(List.of(), pinned);
        }
        List<String> entries = new ArrayList<>();
        try {
            JsonNode metadata = JSON.readTree(signal.getMetadataJson());
            JsonNode raw = metadata.path("entries");
            if (raw.isArray()) {
                raw.forEach(item -> addEntry(entries, item.asString("")));
            } else {
                for (String item : raw.asString("").split(",")) addEntry(entries, item);
            }
        } catch (RuntimeException e) {
            return new KnowledgeSelection(List.of(), pinned);
        }
        return new KnowledgeSelection(List.copyOf(entries), pinned);
    }

    /** 知识包冻结选择：选定条目与锁定提交；提交为空表示写入时没有记录版本。 */
    public record KnowledgeSelection(List<String> entryIds, String pinnedCommit) { }

    private static void addEntry(List<String> entries, String value) {
        String entry = value == null ? "" : value.strip();
        if (!entry.isEmpty() && !entries.contains(entry)) entries.add(entry);
    }

    private List<Long> frozenSignalIds(Long snapshotItemId, String signalType) {
        List<Long> ids = new ArrayList<>();
        if (snapshotItemId == null || signalType == null || signalType.isBlank()) return ids;
        HeronTopicSnapshotItem item = items.selectById(snapshotItemId);
        if (item == null || item.getScoreExplanation() == null || item.getScoreExplanation().isBlank()) return ids;
        try {
            JsonNode root = JSON.readTree(item.getScoreExplanation());
            collectSignalIds(root, signalType, ids);
            JsonNode lines = root.path("lines");
            if (lines.isObject()) {
                lines.properties().forEach(line -> collectSignalIds(line.getValue(), signalType, ids));
            }
        } catch (RuntimeException e) {
            return List.of();
        }
        return List.copyOf(ids);
    }

    private static void collectSignalIds(JsonNode node, String signalType, List<Long> ids) {
        JsonNode signals = node == null ? null : node.path("signals");
        if (signals == null || !signals.isArray()) return;
        for (JsonNode ref : signals) {
            if (!signalType.equals(ref.path("type").asString(""))) continue;
            String idText = ref.path("id").asString("").strip();
            if (idText.matches("\\d+")) {
                long id = Long.parseLong(idText);
                if (!ids.contains(id)) ids.add(id);
            }
        }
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
