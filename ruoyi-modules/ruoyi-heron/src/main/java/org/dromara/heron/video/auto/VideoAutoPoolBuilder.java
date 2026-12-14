package org.dromara.heron.video.auto;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronVibeProperties;
import org.dromara.heron.domain.EditorialCandidatePool;
import org.dromara.heron.domain.HeronDataOpportunity;
import org.dromara.heron.domain.HeronDataSource;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronNewsSource;
import org.dromara.heron.domain.HeronNewsWork;
import org.dromara.heron.persistence.mapper.HeronDataOpportunityMapper;
import org.dromara.heron.persistence.mapper.HeronDataSourceMapper;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronNewsSourceMapper;
import org.dromara.heron.persistence.mapper.HeronNewsWorkMapper;
import org.dromara.heron.persistence.mapper.HeronVideoVersionMapper;
import org.dromara.heron.video.evidence.dataset.DatasetRouter;
import org.dromara.heron.video.evidence.knowledge.KnowledgeCandidateCollector;
import org.dromara.heron.video.evidence.dataset.DataOpportunityService;
import org.dromara.heron.intake.research.EditorialDecisionService;
import org.dromara.heron.video.evidence.EditorialLineEditor;
import org.dromara.heron.intake.research.OpportunityFacts;
import org.dromara.heron.intake.research.OpportunityGate;
import org.dromara.heron.intake.research.PublishedTopicCatalog;
import org.dromara.heron.intake.research.OpportunityScore;
import org.dromara.heron.intake.research.OpportunityScorer;
import org.dromara.heron.intake.research.StrategyReferenceService;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 自动产出的建池与逐源准入：总编辑与线内编辑都只从这里建出来的那个池子取。
 *
 * <p>自 {@link VideoAutoService} 原样拆出。来源白名单、24 小时时效、研究/知识来源的逐源开关、
 * 数据源探测状态、与已发布作品撞题的硬挡、机会评分观察都在这一处生效，判定未作任何改动。
 */
@Slf4j
final class VideoAutoPoolBuilder {
    private static final int POOL_LIMIT = 50;
    private static final int DATASET_POOL_LIMIT = 20;
    /** 研究候选单独取：它们的 heat_score 恒为 1，混进按热度排序的 LIMIT 里几乎永不上榜。 */
    private static final int RESEARCH_POOL_LIMIT = 10;
    /** RuoYi 的开关约定：'0' 是允许。 */
    private static final String AUTO_ALLOWED = "0";
    private static final String PROBE_OK = "ok";
    private static final int RECENT_LIMIT = 10;
    /** 数据机会:只认 24 小时内算出来的，进池取前 10 条。 */
    private static final int OPPORTUNITY_HOURS = 24;
    private static final int OPPORTUNITY_LIMIT = 10;
    /** 本地 mapper：准入判断要在纯单测里可验，不能依赖 Spring 上下文里的 JsonUtils。 */
    private static final tools.jackson.databind.json.JsonMapper JSON =
        tools.jackson.databind.json.JsonMapper.builder().build();

    private final HeronNewsProperties news;
    private final HeronVibeProperties vibe;
    private final HeronNewsSourceMapper sourceMapper;
    private final HeronNewsCandidateMapper candidateMapper;
    private final HeronNewsWorkMapper workMapper;
    private final HeronVideoVersionMapper versionMapper;
    private final HeronDataOpportunityMapper opportunityMapper;
    private final HeronDataSourceMapper dataSourceMapper;
    private final DatasetRouter datasetRouter;
    private final StrategyReferenceService references;
    private final KnowledgeCandidateCollector knowledgeCollector;
    private final Clock clock;

    VideoAutoPoolBuilder(HeronNewsProperties news, HeronVibeProperties vibe, HeronNewsSourceMapper sourceMapper,
                         HeronNewsCandidateMapper candidateMapper, HeronNewsWorkMapper workMapper,
                         HeronVideoVersionMapper versionMapper, HeronDataOpportunityMapper opportunityMapper,
                         HeronDataSourceMapper dataSourceMapper, DatasetRouter datasetRouter,
                         StrategyReferenceService references, KnowledgeCandidateCollector knowledgeCollector, Clock clock) {
        this.news = news;
        this.vibe = vibe;
        this.sourceMapper = sourceMapper;
        this.candidateMapper = candidateMapper;
        this.workMapper = workMapper;
        this.versionMapper = versionMapper;
        this.opportunityMapper = opportunityMapper;
        this.dataSourceMapper = dataSourceMapper;
        this.datasetRouter = datasetRouter;
        this.references = references;
        this.knowledgeCollector = knowledgeCollector;
        this.clock = clock;
    }

    /**
     * 为配置里的知识源补候选：人工触发不受逐源 auto 开关限制，无人值守只跑显式开启的源。
     *
     * <p>生成失败只记日志：知识线是备用线，它的选题失败不该拖垮数据看板线的槽位。
     */
    void collectKnowledgeCandidates(boolean manual) {
        if (vibe.getKnowledgeSources() == null) {
            return;
        }
        for (HeronVibeProperties.KnowledgeSource source : vibe.getKnowledgeSources()) {
            if (!manual && !source.isAuto()) {
                continue;
            }
            try {
                int created = knowledgeCollector.ensure(source.getSourceKey());
                if (created > 0) {
                    log.info("知识源 {} 新生成 {} 个选题候选", source.getSourceKey(), created);
                }
            } catch (RuntimeException e) {
                log.warn("知识选题生成失败 source={}: {}", source.getSourceKey(), e.getMessage());
            }
        }
    }

    private EditorialCandidatePool candidatePool(LocalDateTime now) {
        return buildPool(now, false).pool();
    }

    /**
     * @param emptyReason 空池的原因；槽位 detail 用它，否则排查时看到 no_candidate 会以为
     *                    是「没有素材」，实际可能是「没有配新闻源」或「今天没算出机会」
     */
    record BuiltPool(EditorialCandidatePool pool, String emptyReason) { }

    BuiltPool buildPool(LocalDateTime now) {
        return buildPool(now, false);
    }

    /**
     * 建一次候选池，之后总编辑与线内编辑都只从这里取。
     *
     * <p>来源白名单、24 小时时效、数据源的探测状态与 7 天去重全部在这里一次性生效。
     * 之前线内编辑收到摘要后又自己查了一次库，那些边界条件在那次重查里全丢了——
     * 总编辑看到的池子和真正被挑的池子是两批数据。
     */
    BuiltPool buildPool(LocalDateTime now, boolean manual) {
        List<HeronNewsSource> sources = autoSources();
        if (sources.isEmpty()) {
            log.warn("自动源白名单为空：本期没有新闻候选");
        }
        Set<Long> autoSourceIds = sources.stream().map(HeronNewsSource::getId)
            .filter(Objects::nonNull).collect(Collectors.toSet());
        Set<String> autoHosts = hosts(sources);
        List<HeronNewsCandidate> allowed = new ArrayList<>();
        if (!sources.isEmpty()) {
            List<HeronNewsCandidate> candidates = candidateMapper.selectList(QueryBuilder.lambda(HeronNewsCandidate.class)
                .isNull(HeronNewsCandidate::getPublishedAt)
                .isNull(HeronNewsCandidate::getClaimedBy)
                .isNull(HeronNewsCandidate::getActiveTaskId)
                .ge(HeronNewsCandidate::getLastSeenAt, now.minusHours(24))
                .orderByDesc(HeronNewsCandidate::getHeatScore)
                .orderByAsc(HeronNewsCandidate::getBestRank)
                .last("LIMIT " + POOL_LIMIT).build());
            for (HeronNewsCandidate candidate : candidates) {
                // 研究来源不进自动池：它没有「源」可以逐源灰度与下架，
                // 放进来等于给 Agent 衍生的选题开一条无准入的直发通道。
                // 研究候选仍在人工选题列表里，走总编辑那条路。
                if (HeronNewsCandidate.SOURCE_RESEARCH.equals(candidate.getSourceKind())) {
                    continue;
                }
                // 准入按采集时的 sourceId 判：entries 的 sourceUrl 指向原站（s.weibo.com），
                // 和源自身地址（newsnow.busiyi.world）本来就不同域，按 host 比永远不相等。
                // 老数据没写 sourceId 的退回 host 比，避免升级后已采到的候选全部掉出池。
                if (fromAutoSource(candidate, autoSourceIds, autoHosts)) {
                    allowed.add(candidate);
                }
            }
        }
        List<HeronDataOpportunity> opportunities = opportunities(now);
        // 研究来源单独取并合并：它走数据集源的逐源准入，和新闻源的 host 白名单是两套闸
        allowed.addAll(researchCandidates(now));
        // 知识候选按配置清单的逐源开关准入；knowledge 会在建池时单独成池，不混进解说线
        allowed.addAll(knowledgeCandidates(now, manual));
        if (poolGateEnforced()) {
            List<OpportunityFacts.Publication> published = publishedWorks();
            List<String> blocklist = scoringBlocklist();
            allowed = filterCandidatesByGate(allowed, published, blocklist, now);
            opportunities = filterOpportunitiesByGate(opportunities, published, blocklist, now);
        }
        if (allowed.isEmpty() && opportunities.isEmpty()) {
            // 新闻、数据机会、知识候选都空才是真的没得做
            String reason = sources.isEmpty()
                ? "no_news_source_and_no_opportunity"
                : "no_fresh_candidate_and_no_opportunity";
            return new BuiltPool(EditorialCandidatePool.empty(), reason);
        }
        return new BuiltPool(EditorialCandidatePool.of(allowed, EditorialLineEditor::hasBody,
            datasets(now), sources, recentWorks(), opportunities), null);
    }

    /**
     * 研究候选进自动池：只认「来源数据源被显式开启自动且探测 ok」的那些。
     *
     * <p>热度排序对研究候选没意义（它恒为 1），所以单独取，不与热榜抢同一个 LIMIT。
     * 24 小时窗口照旧：研究候选也是当天要做的选题，隔天再自动发布已经不新鲜了；
     * 人工选题列表没有这个限制，没跑掉的选题仍在那边。
     */
    private List<HeronNewsCandidate> researchCandidates(LocalDateTime now) {
        Set<String> autoKeys = autoResearchSources();
        if (autoKeys.isEmpty()) {
            return List.of();
        }
        try {
            return candidateMapper.selectList(QueryBuilder.lambda(HeronNewsCandidate.class)
                .eq(HeronNewsCandidate::getSourceKind, HeronNewsCandidate.SOURCE_RESEARCH)
                .isNull(HeronNewsCandidate::getPublishedAt)
                .isNull(HeronNewsCandidate::getClaimedBy)
                .isNull(HeronNewsCandidate::getActiveTaskId)
                .ge(HeronNewsCandidate::getLastSeenAt, now.minusHours(24))
                .in(HeronNewsCandidate::getSourceKey, autoKeys)
                .orderByDesc(HeronNewsCandidate::getLastSeenAt)
                .last("LIMIT " + RESEARCH_POOL_LIMIT).build());
        } catch (RuntimeException e) {
            log.warn("研究候选不可用，本期自动池不含研究来源: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 知识候选进自动池：只认配置清单里的源；无人值守时还要该源显式开了 auto。
     *
     * <p>知识选题不是热点，但仍是「当天做的这条」，24 小时窗口和新闻候选一致：
     * 隔天再发已经不新鲜，没跑掉的选题留在人工选题列表里。
     */
    private List<HeronNewsCandidate> knowledgeCandidates(LocalDateTime now, boolean manual) {
        Set<String> keys = knowledgeKeys(vibe.getKnowledgeSources(), manual);
        if (keys.isEmpty()) {
            return List.of();
        }
        try {
            return candidateMapper.selectList(QueryBuilder.lambda(HeronNewsCandidate.class)
                .eq(HeronNewsCandidate::getSourceKind, HeronNewsCandidate.SOURCE_KNOWLEDGE)
                .isNull(HeronNewsCandidate::getPublishedAt)
                .isNull(HeronNewsCandidate::getClaimedBy)
                .isNull(HeronNewsCandidate::getActiveTaskId)
                .ge(HeronNewsCandidate::getLastSeenAt, now.minusHours(24))
                .in(HeronNewsCandidate::getSourceKey, keys)
                .orderByDesc(HeronNewsCandidate::getLastSeenAt)
                .last("LIMIT " + RESEARCH_POOL_LIMIT).build());
        } catch (RuntimeException e) {
            log.warn("知识候选不可用，本期自动池不含知识来源: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 知识源逐源准入：清单里的源才算注册；无人值守时还要显式打开 auto。
     * 人工触发不受 auto 限制——这两个开关管的是无人值守，不是人的明确意图。
     */
    static Set<String> knowledgeKeys(List<HeronVibeProperties.KnowledgeSource> sources, boolean manual) {
        if (sources == null) {
            return Set.of();
        }
        Set<String> keys = new HashSet<>();
        for (HeronVibeProperties.KnowledgeSource source : sources) {
            if (source == null || source.getSourceKey() == null || source.getSourceKey().isBlank()) {
                continue;
            }
            if (manual || source.isAuto()) {
                keys.add(source.getSourceKey());
            }
        }
        return keys;
    }

    /**
     * 哪些数据源此刻允许自动发布研究候选。
     *
     * <p>三个条件缺一不可，就是「逐源开启 + 灰度准入 + 可下架」的落点：
     * 源本身启用、显式打开了自动开关（默认是关的）、探测为 ok。
     */
    static Set<String> autoResearchSources(List<HeronDataSource> enabled) {
        Set<String> keys = new HashSet<>();
        for (HeronDataSource source : enabled) {
            if (AUTO_ALLOWED.equals(source.getAutoEnabled()) && PROBE_OK.equals(source.getProbeStatus())) {
                keys.add(source.getSourceKey());
            }
        }
        return keys;
    }

    Set<String> autoResearchSources() {
        try {
            return autoResearchSources(dataSourceMapper.enabledSources());
        } catch (RuntimeException e) {
            log.warn("数据源自动准入不可用，本期不含研究来源: {}", e.getMessage());
            return Set.of();
        }
    }

    /**
     * 今天过线且未淘汰的数据机会，分数高的在前。
     * 读失败按「没有机会」处理：不能让一个附属查询把整个槽位打挂。
     */
    private List<HeronDataOpportunity> opportunities(LocalDateTime now) {
        try {
            return opportunityMapper.selectList(QueryBuilder.lambda(HeronDataOpportunity.class)
                .eq(HeronDataOpportunity::getStatus, DataOpportunityService.STATUS_NEW)
                .ge(HeronDataOpportunity::getObservedAt, now.minusHours(OPPORTUNITY_HOURS))
                .orderByDesc(HeronDataOpportunity::getScore)
                .last("LIMIT " + OPPORTUNITY_LIMIT).build());
        } catch (RuntimeException e) {
            log.warn("读取数据机会失败，本期按没有机会处理: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 机会做成片子之后置 used：不置的话，同一天的下一个槽位会把它再挑一次，产出同一条内容。
     * 记账失败不回滚已经产出的片子——片子是对的，账错了不能倒过来。
     */
    void markOpportunityUsed(org.dromara.heron.domain.EditorialSelection selection,
                             org.dromara.heron.domain.vo.ProductionReceiptVo receipt) {
        if (selection.opportunityId() == null || receipt == null || receipt.versionId() <= 0) {
            return;
        }
        try {
            opportunityMapper.markUsed(selection.opportunityId(), receipt.versionId(), LocalDateTime.now(clock));
        } catch (RuntimeException e) {
            log.warn("标记数据机会已用失败 opportunityId={}: {}", selection.opportunityId(), e.getMessage());
        }
    }

    /** 数据源候选：启用、探测 ok、7 天内没用过。取不到就当空，不让整个槽位失败。 */
    private List<HeronDataSource> datasets(LocalDateTime now) {
        try {
            List<HeronDataSource> eligible = datasetRouter.eligible(now).stream()
                .sorted(java.util.Comparator.comparing(HeronDataSource::getSourceKey))
                .toList();
            return datasetWindow(eligible, now.toLocalDate().getDayOfYear(), DATASET_POOL_LIMIT);
        } catch (RuntimeException e) {
            log.warn("数据源候选不可用，本期数据看板线为空: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 按天轮换的取窗：字母序直接截断会让排在后面的源永远进不了池
     * （94 个可用源只取前 20 时，usgs/worldbank 等整段被饿死）。
     * 与 {@code DatasetRouter.digest} 的按天轮换同一口径：确定性、逐日公平。
     */
    static List<HeronDataSource> datasetWindow(List<HeronDataSource> sorted, int dayOfYear, int limit) {
        if (sorted.size() <= limit) {
            return sorted;
        }
        int start = Math.floorMod(dayOfYear * limit, sorted.size());
        List<HeronDataSource> window = new java.util.ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            window.add(sorted.get((start + i) % sorted.size()));
        }
        return window;
    }

    /** 关时返回 null：留痕不写 scores 键，和接入前的 pool_json 相同。 */
    static boolean scoringEnabled(HeronNewsProperties properties) {
        return properties.getOpportunityScoring() != null && properties.getOpportunityScoring().isEnabled();
    }

    List<OpportunityScore> observeScores(EditorialCandidatePool pool, LocalDateTime now) {
        if (!scoringEnabled(news)) {
            return null;
        }
        try {
            HeronNewsProperties.OpportunityScoring scoring = news.getOpportunityScoring();
            var config = new OpportunityScorer.OpportunityScoringConfig(
                scoring.getEvidenceWeight(), scoring.getNoveltyWeight(), scoring.getTimelinessWeight(),
                scoring.getAudienceWeight(), scoring.getTensionWeight(), scoring.getVisualWeight(), now);
            List<String> blocklist = scoring.getBlocklist() == null ? List.of() : scoring.getBlocklist();
            return VideoAutoDecisionTrail.scorePool(pool, recentPublications(now), config, blocklist);
        } catch (RuntimeException e) {
            // 评分是观察，不是闸。查库或权重配错不能把整个槽位打成决策失败。
            log.warn("机会评分失败，本期不写 scores、不改变选线: {}", e.getMessage());
            return null;
        }
    }

    private List<OpportunityFacts.Publication> recentPublications(LocalDateTime now) {
        return publishedWorks();
    }

    List<OpportunityFacts.Publication> publishedWorks() {
        return PublishedTopicCatalog.load(versionMapper, workMapper, candidateMapper);
    }

    boolean poolGateEnforced() {
        HeronNewsProperties.OpportunityScoring scoring = news.getOpportunityScoring();
        return scoring == null || scoring.isPoolGateEnforced();
    }

    List<String> scoringBlocklist() {
        HeronNewsProperties.OpportunityScoring scoring = news.getOpportunityScoring();
        if (scoring == null || scoring.getBlocklist() == null) {
            return List.of();
        }
        return scoring.getBlocklist();
    }

    static List<HeronNewsCandidate> filterCandidatesByGate(List<HeronNewsCandidate> candidates,
        List<OpportunityFacts.Publication> published, List<String> blocklist, LocalDateTime now) {
        List<HeronNewsCandidate> kept = new ArrayList<>();
        for (HeronNewsCandidate candidate : candidates) {
            String sourceType = HeronNewsCandidate.SOURCE_RESEARCH.equals(candidate.getSourceKind())
                ? "research"
                : HeronNewsCandidate.SOURCE_KNOWLEDGE.equals(candidate.getSourceKind())
                ? "knowledge" : "hot";
            if (PublishedTopicCatalog.gateCandidate(candidate, sourceType, published, blocklist, now).gate()
                == OpportunityScore.Gate.PASS) {
                kept.add(candidate);
            }
        }
        return kept;
    }

    static List<HeronDataOpportunity> filterOpportunitiesByGate(List<HeronDataOpportunity> items,
        List<OpportunityFacts.Publication> published, List<String> blocklist, LocalDateTime now) {
        List<HeronDataOpportunity> kept = new ArrayList<>();
        for (HeronDataOpportunity item : items) {
            OpportunityScore.GateResult gate = OpportunityGate.evaluate(
                OpportunityFacts.fromOpportunity(item, ""), published, blocklist, now);
            if (gate.gate() == OpportunityScore.Gate.PASS) {
                kept.add(item);
            }
        }
        return kept;
    }

    /**
     * 当前生效的人工锁定。
     *
     * <p>读不到就当没有锁：锁是提示，不是闸，不该因为附属查询失败把整个槽位打挂。
     */
    List<EditorialDecisionService.LockedScope> lockedScopes() {
        try {
            return references.activeLocks().stream()
                .map(item -> new EditorialDecisionService.LockedScope(item.scope(), item.reason(),
                    item.scopeUntil() == null ? null : item.scopeUntil().toString()))
                .toList();
        } catch (RuntimeException e) {
            log.warn("读取人工锁定失败，本期按没有锁定处理: {}", e.getMessage());
            return List.of();
        }
    }

    private List<HeronNewsWork> recentWorks() {
        return workMapper.selectList(QueryBuilder.lambda(HeronNewsWork.class)
            .orderByDesc(HeronNewsWork::getUpdateTime).last("LIMIT " + RECENT_LIMIT).build());
    }

    private List<HeronNewsSource> autoSources() {
        return sourceMapper.selectList(QueryBuilder.lambda(HeronNewsSource.class)
            .eq(HeronNewsSource::getEnabled, "0").eq(HeronNewsSource::getAuto, "0").build());
    }

    private static Set<String> hosts(List<HeronNewsSource> sources) {
        Set<String> hosts = new HashSet<>();
        for (HeronNewsSource source : sources) {
            try {
                hosts.add(URI.create(source.getUrl()).getHost());
            } catch (RuntimeException e) {
                // 来源 URL 在保存时已校验；这里读不出主机名就当它不参与自动
                log.warn("来源 {} 的 URL 无法解析主机名", source.getId());
            }
        }
        hosts.remove(null);
        return hosts;
    }

    /**
     * 候选是否由「开了自动的源」采到。
     *
     * <p>主判据是 evidence 里的 sourceId：采集时写进去的是采集这条候选的来源主键，
     * 和 sources 是同一种标识。host 只作兼容兜底——旧候选没写 sourceId，
     * 纯按 sourceId 判会让它们全部掉出自动池。
     *
     * <p>合并过的候选带多个 items，任一条命中就准入：同一话题被多个源采到是常态，
     * 只认第一条会让「先被没开自动的源采到」的候选永远进不来。
     */
    static boolean fromAutoSource(HeronNewsCandidate candidate, Set<Long> sourceIds, Set<String> hosts) {
        String evidence = candidate.getEvidence();
        if (evidence == null || evidence.isBlank()) {
            return false;
        }
        JsonNode root;
        try {
            // 用本地 mapper 而不是 JsonUtils：准入判断要能在纯单测里验，不该依赖 Spring 上下文
            root = JSON.readTree(evidence);
        } catch (RuntimeException e) {
            return false;
        }
        boolean sawSourceId = false;
        for (JsonNode item : root.path("items")) {
            if (item.path("sourceId").isNumber()) {
                sawSourceId = true;
                if (sourceIds.contains(item.path("sourceId").asLong())) {
                    return true;
                }
            }
            // 老条目没写 sourceId 时逐条退回 host 比，避免升级后已采到的候选全部掉出池
            if (!item.path("sourceId").isNumber()) {
                String host = hostOf(item.path("sourceUrl").asString(""));
                if (host != null && hosts.contains(host)) {
                    return true;
                }
            }
        }
        // 早期结构把 sourceId 放在顶层
        JsonNode top = root.path("sourceId");
        if (!sawSourceId && top.isNumber() && sourceIds.contains(top.asLong())) {
            return true;
        }
        return false;
    }

    private static String hostOf(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            return URI.create(url).getHost();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String firstHost(String evidence) {
        if (evidence == null || evidence.isBlank()) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(evidence);
            for (JsonNode item : node.path("items")) {
                String url = item.path("sourceUrl").asString("");
                if (!url.isBlank()) {
                    return URI.create(url).getHost();
                }
            }
        } catch (RuntimeException e) {
            return null;
        }
        return null;
    }
}
