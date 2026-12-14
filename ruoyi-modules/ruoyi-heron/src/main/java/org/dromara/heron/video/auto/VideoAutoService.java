package org.dromara.heron.video.auto;

import org.dromara.heron.video.workbench.VideoWorkServiceImpl;
import org.dromara.heron.video.pipeline.VideoProductionDomain;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronVibeProperties;
import org.dromara.heron.domain.EditorialCandidatePool;
import org.dromara.heron.domain.EditorialChoice;
import org.dromara.heron.domain.EditorialDecision;
import org.dromara.heron.domain.HeronAutoSlot;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronDataOpportunity;
import org.dromara.heron.domain.HeronDataSource;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronNewsSource;
import org.dromara.heron.domain.HeronNewsWork;
import org.dromara.heron.domain.HeronVideoVersion;
import org.dromara.heron.domain.bo.NewsStoryBo;
import org.dromara.heron.domain.vo.NewsWorkVo;
import org.dromara.heron.persistence.mapper.HeronAutoSlotMapper;
import org.dromara.heron.persistence.mapper.HeronDataOpportunityMapper;
import org.dromara.heron.persistence.mapper.HeronDataSourceMapper;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronNewsSourceMapper;
import org.dromara.heron.persistence.mapper.HeronNewsWorkMapper;
import org.dromara.heron.persistence.mapper.HeronVideoVersionMapper;
import org.dromara.heron.api.AutoPauseStore;
import org.dromara.heron.video.evidence.dataset.DatasetRouter;
import org.dromara.heron.video.evidence.knowledge.KnowledgeCandidateCollector;
import org.dromara.heron.video.evidence.dataset.DataOpportunityService;
import org.dromara.heron.intake.research.EditorialDecisionService;
import org.dromara.heron.video.evidence.EditorialLineEditor;
import org.dromara.heron.intake.research.NewsCandidateScreener;
import org.dromara.heron.intake.research.OpportunityFacts;
import org.dromara.heron.intake.research.OpportunityGate;
import org.dromara.heron.intake.research.PublishedTopicCatalog;
import org.dromara.heron.intake.research.OpportunityScore;
import org.dromara.heron.intake.research.OpportunityScorer;
import org.dromara.heron.intake.research.StrategyReferenceService;
import org.dromara.heron.video.script.StoryRewriter;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 自动产出：每个 cron 槽位最多产出一条，槽位幂等键是日期+时刻。
 * 人工闸在这里被关掉，换来的约束是：源级开关、24 小时时效、热度优先、同源不连续、空池跳过、可下架。
 */
@Service
@Slf4j
public class VideoAutoService {
    private static final int POOL_LIMIT = 50;
    private static final int SWEEP_LIMIT = 10;
    private static final int DATASET_POOL_LIMIT = 20;
    /** 审稿没过时换选题的次数上限：加上首次，同一槽位最多试 3 个选题。 */
    private static final int MAX_REVIEW_RETRIES = 2;
    /**
     * 连续这么多个选题都「核不了」就停手。
     *
     * <p>核不了是证据片段的质量问题——换选题救不了，继续换只是多烧几轮模型调用。
     */
    private static final int UNVERIFIABLE_STREAK_LIMIT = 2;
    /** 研究候选单独取：它们的 heat_score 恒为 1，混进按热度排序的 LIMIT 里几乎永不上榜。 */
    private static final int RESEARCH_POOL_LIMIT = 10;
    /** 一个槽位最多改写一次策划结论：改写是定点修，一次改不动说明问题不在故事上。 */
    private static final int MAX_STORY_REWRITES = 1;
    /**
     * 失败槽位最多补跑次数。
     *
     * <p>补跑不是重试同一件事：中间隔着补跑间隔，候选池会重新建，失败原因可能已经变了。
     * 一次就够——两次连着补还是同一种失败，只是多烧模型调用。
     */
    private static final int MAX_SLOT_RETRIES = 1;
    /** 补跑间隔：刚失败就重跑等于原地重试，原因没变。 */
    private static final int RETRY_DELAY_MINUTES = 30;
    /**
     * 连续这么多个槽位失败就自动暂停自动产出。
     *
     * <p>与 {@code DatasetFetchService.MAX_CONSECUTIVE_FAILURES} 同一条规矩：
     * 连续失败够多次才处置，单次抖动只留痕。三个槽位一天全废，就不是抖动而是链路坏了。
     */
    public static final int AUTO_STOP_FAILURE_STREAK = 3;
    /** RuoYi 的开关约定：'0' 是允许。 */
    private static final String AUTO_ALLOWED = "0";
    private static final String PROBE_OK = "ok";
    private static final int RECENT_LIMIT = 10;
    /** 数据机会:只认 24 小时内算出来的，进池取前 10 条。 */
    private static final int OPPORTUNITY_HOURS = 24;
    private static final int OPPORTUNITY_LIMIT = 10;
    /** 本地 mapper：决策留痕要在纯单测里可验，不能依赖 Spring 上下文里的 JsonUtils。 */
    private static final tools.jackson.databind.json.JsonMapper JSON =
        tools.jackson.databind.json.JsonMapper.builder().build();

    private final HeronNewsProperties news;
    private final HeronVibeProperties vibe;
    private final HeronNewsSourceMapper sourceMapper;
    private final HeronNewsCandidateMapper candidateMapper;
    private final HeronNewsWorkMapper workMapper;
    private final HeronVideoVersionMapper versionMapper;
    private final HeronAutoSlotMapper slotMapper;
    private final HeronDataOpportunityMapper opportunityMapper;
    private final HeronDataSourceMapper dataSourceMapper;
    private final VideoWorkServiceImpl newsWork;
    private final AutoPauseStore pauseStore;
    private final NewsCandidateScreener screener;
    private final EditorialDecisionService editorial;
    private final VideoProductionDomain domain;
    private final EditorialLineEditor lineEditor;
    private final DatasetRouter datasetRouter;
    private final StrategyReferenceService references;
    private final KnowledgeCandidateCollector knowledgeCollector;
    /** 审稿没过时按意见改写策划结论：比换选题更接近问题本身。 */
    private final StoryRewriter storyRewriter;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public VideoAutoService(HeronNewsProperties news, HeronVibeProperties vibe, HeronNewsSourceMapper sourceMapper,
                           HeronNewsCandidateMapper candidateMapper, HeronNewsWorkMapper workMapper,
                           HeronVideoVersionMapper versionMapper, HeronAutoSlotMapper slotMapper,
                           HeronDataOpportunityMapper opportunityMapper,
                           HeronDataSourceMapper dataSourceMapper,
                           VideoWorkServiceImpl newsWork, AutoPauseStore pauseStore, NewsCandidateScreener screener,
                           EditorialDecisionService editorial, VideoProductionDomain domain, EditorialLineEditor lineEditor,
                           DatasetRouter datasetRouter, StrategyReferenceService references,
                           KnowledgeCandidateCollector knowledgeCollector, StoryRewriter storyRewriter) {
        this(news, vibe, sourceMapper, candidateMapper, workMapper, versionMapper, slotMapper, opportunityMapper,
            dataSourceMapper, newsWork,
            pauseStore, screener, editorial, domain, lineEditor, datasetRouter, references, knowledgeCollector,
            storyRewriter, Clock.systemUTC());
    }

    public VideoAutoService(HeronNewsProperties news, HeronVibeProperties vibe, HeronNewsSourceMapper sourceMapper,
                           HeronNewsCandidateMapper candidateMapper, HeronNewsWorkMapper workMapper,
                           HeronVideoVersionMapper versionMapper, HeronAutoSlotMapper slotMapper,
                           HeronDataOpportunityMapper opportunityMapper,
                           HeronDataSourceMapper dataSourceMapper,
                           VideoWorkServiceImpl newsWork, AutoPauseStore pauseStore, NewsCandidateScreener screener,
                           EditorialDecisionService editorial, VideoProductionDomain domain, EditorialLineEditor lineEditor,
                           DatasetRouter datasetRouter, StrategyReferenceService references,
                           KnowledgeCandidateCollector knowledgeCollector, StoryRewriter storyRewriter, Clock clock) {
        this.news = news;
        this.vibe = vibe;
        this.sourceMapper = sourceMapper;
        this.candidateMapper = candidateMapper;
        this.workMapper = workMapper;
        this.versionMapper = versionMapper;
        this.slotMapper = slotMapper;
        this.opportunityMapper = opportunityMapper;
        this.dataSourceMapper = dataSourceMapper;
        this.newsWork = newsWork;
        this.pauseStore = pauseStore;
        this.screener = screener;
        this.editorial = editorial;
        this.domain = domain;
        this.lineEditor = lineEditor;
        this.datasetRouter = datasetRouter;
        this.references = references;
        this.knowledgeCollector = knowledgeCollector;
        this.storyRewriter = storyRewriter;
        this.clock = clock;
    }

    /** 自动产出当前是否暂停（人工暂停或健康刹车自行拉下）。 */
    public boolean paused() {
        return pauseStore.paused();
    }

    /** 人工暂停/恢复自动产出；暂停会写入 manual 原因，供健康概览区分「人停了」和「刹车拉下来的」。 */
    public void pause(boolean paused) {
        // 人按下的暂停也写原因：健康概览要能区分「人停了」和「刹车自己拉下来的」
        pauseStore.pause(paused, paused ? "manual: 人工暂停自动产出" : null);
    }

    /** 回读今天某个槽位的结果；手动触发后用它给调用方一个确定的回答。 */
    public HeronAutoSlot slot(String slotTime) {
        return slotMapper.selectOne(QueryBuilder.lambda(HeronAutoSlot.class)
            .eq(HeronAutoSlot::getSlotDate, LocalDate.now(clock))
            .eq(HeronAutoSlot::getSlotTime, slotTime).last("LIMIT 1").build());
    }

    /** 槽位触发：最多产出一条。所有提前退出都会在槽位表留一行原因，不静默。 */
    public void tick(String slotTime) {
        tick(slotTime, false);
    }

    /**
     * @param manual 人工触发：人按下的动作不受「自动开关」与「暂停」限制，
     *               这两个开关管的是无人值守，不是人的明确意图。
     */
    public void tick(String slotTime, boolean manual) {
        LocalDate today = LocalDate.now(clock);
        LocalDateTime now = LocalDateTime.now(clock);
        HeronAutoSlot slot = new HeronAutoSlot();
        slot.setSlotDate(today);
        slot.setSlotTime(slotTime);
        slot.setStatus("running");
        slot.setCreateTime(now);
        slot.setUpdateTime(now);
        try {
            slotMapper.insert(slot);
        } catch (DuplicateKeyException e) {
            // 同一槽位重复触发：产出过的以第一次为准；失败过的允许补跑，额度用完就停
            if (!resumeFailed(slot, now)) {
                return;
            }
        }
        if (!manual && !vibe.getAuto().isEnabled()) {
            finish(slot, "skipped", "auto_disabled", null);
            return;
        }
        if (!manual && paused()) {
            finish(slot, "skipped", "paused", null);
            return;
        }
        // 先建池，再由总编辑定线，最后线内编辑从同一个池子里定素材。
        // 顺序不能倒：反过来就是「先选出候选，再决定这条候选该走哪条线」。
        collectKnowledgeCandidates(manual);
        EditorialDecisionService.Pools pools;
        EditorialDecision decision;
        EditorialCandidatePool pool;
        List<OpportunityScore> scores = null;
        try {
            BuiltPool built = buildPool(now, manual);
            pool = built.pool();
            if (pool.isEmpty()) {
                finish(slot, "skipped", built.emptyReason(), null);
                return;
            }
            pools = pools(pool, lockedScopes());
            // 硬挡开启：与已发布作品撞题的不进本期编辑池（仍留痕可观测）。
            scores = observeScores(pool, now);
            decision = editorial.decide(pools);
        } catch (RuntimeException e) {
            // 决策失败不产出：宁可空槽，也不按默认线硬发
            failed(slot, "editorial_decision: " + e.getMessage(), manual);
            return;
        }
        if (!decision.publish()) {
            // NO_PUBLISH 也要留痕：空槽看起来像故障，必须有理由
            markDecision(slot, decision, pools, null, scores);
            finish(slot, "skipped", "no_publish: " + decision.reason(), null);
            return;
        }
        // 审稿没过时换选题自救。只对「证据问题」重试：契约、取数、渲染这类失败
        // 换选题避不开，只会多烧一轮。
        EditorialCandidatePool current = pool;
        Set<Long> triedCandidates = new HashSet<>();
        Set<String> triedSources = new HashSet<>();
        int unverifiableStreak = 0;
        int storyRewrites = 0;
        String lastReason = null;
        for (int attempt = 0; attempt <= MAX_REVIEW_RETRIES; attempt++) {
            Optional<EditorialChoice> choice;
            try {
                // 传池子而不是摘要：线内编辑必须从总编辑看过的那批数据里挑。
                // 重试时清掉 focus——总编辑锁定的就是刚失败的那条，留着它只会原地打转。
                choice = lineEditor.select(decision.selectedLine(), current, decision.editorialIntent(),
                    attempt == 0 ? decision.focusCandidateId() : null,
                    attempt == 0 ? decision.focusOpportunityId() : null);
            } catch (RuntimeException e) {
                failed(slot, "line_editor: " + e.getMessage(), manual);
                return;
            }
            if (choice.isEmpty()) {
                if (attempt == 0) {
                    // 线内编辑找不到可用素材：不硬做，也不回问总编辑；原判线照旧留痕
                    markDecision(slot, decision, pools, null, scores);
                    finish(slot, "skipped", "no_fit: " + decision.selectedLine(), null);
                } else {
                    failed(slot, "retry_no_fit: 换选题后池子里已无可用素材", manual);
                }
                return;
            }
            EditorialChoice picked = choice.get();
            // 槽位记的是实际执行线：早写会把「总编辑想走数据看板、实际走了解说」写反
            markDecision(slot, decision, pools, picked, scores);
            // 候选在最终选择确定后才记：之前记的是「预选候选」，会与实际生产的那条不符
            slotMapper.lambda().set(HeronAutoSlot::getCandidateId, picked.selection().candidateId())
                .eq(HeronAutoSlot::getSlotDate, slot.getSlotDate())
                .eq(HeronAutoSlot::getSlotTime, slot.getSlotTime()).update();
            NewsWorkVo work = null;
            try {
                work = newsWork.claimForAuto(picked.selection(), vibe.getAuto().getActorId());
                org.dromara.heron.domain.vo.ProductionReceiptVo receipt = newsWork.generateForAuto(
                    work.getId(), "auto:" + today + ":" + slotTime, decision, picked.selection());
                markOpportunityUsed(picked.selection(), receipt);
                finish(slot, "produced", picked.finalLine() + "：" + decision.editorialIntent(), work.getId());
                return;
            } catch (RuntimeException e) {
                log.warn("自动产出槽位失败 slot={} attempt={} {}: {}",
                    slotTime, attempt, e.getClass().getSimpleName(), e.getMessage());
                // 证据问题先给故事一次机会：按审稿意见改写策划结论再出片，比换选题更接近问题本身。
                // 改写失败不抛，直接落到下面的换选题路径——两条路都走完才算这个选题不行。
                if (work != null && storyRewrites < MAX_STORY_REWRITES
                    && isEvidenceReviewFailure(e) && supportsStory(picked.finalLine())) {
                    storyRewrites++;
                    try {
                        Map<String, Object> rewritten = storyRewriter.rewrite(work.getId(), e.getMessage());
                        org.dromara.heron.domain.vo.ProductionReceiptVo receipt =
                            newsWork.reproduceWithStoryForAuto(work.getId(),
                                new NewsStoryBo("auto-rewrite:" + today + ":" + slotTime + ":" + storyRewrites,
                                    work.getRevision(), rewritten),
                                vibe.getAuto().getActorId());
                        markOpportunityUsed(picked.selection(), receipt);
                        finish(slot, "produced", "story_rewritten：" + decision.editorialIntent(), work.getId());
                        return;
                    } catch (RuntimeException rewriteFailure) {
                        log.warn("改写策划结论后仍没过 workId={}: {}", work.getId(), rewriteFailure.getMessage());
                    }
                }
                // 认领已经落库，提交失败必须把候选放回池子：不释放就再也不会被选中，且不报错
                if (work != null) {
                    try {
                        newsWork.abandonAuto(work.getId());
                    } catch (RuntimeException compensation) {
                        log.warn("自动产出补偿失败 workId={}: {}", work.getId(), compensation.getMessage());
                    }
                }
                if (!isEvidenceReviewFailure(e)) {
                    failed(slot, e.getMessage(), manual);
                    return;
                }
                lastReason = e.getMessage();
                unverifiableStreak = "editorial_review_unverifiable".equals(businessCode(e))
                    ? unverifiableStreak + 1 : 0;
                if (unverifiableStreak >= UNVERIFIABLE_STREAK_LIMIT) {
                    // 停手的理由要说清楚：不是选题不好，是证据片段本身不够
                    failed(slot, "evidence_fragment_poor: 连续 " + unverifiableStreak
                        + " 个选题都核不住，换选题救不了；" + lastReason, manual);
                    return;
                }
                if (picked.selection().candidateId() != null) {
                    triedCandidates.add(picked.selection().candidateId());
                }
                if (picked.selection().dataSourceKey() != null) {
                    triedSources.add(picked.selection().dataSourceKey());
                }
                current = current.excluding(triedCandidates, triedSources);
            }
        }
        failed(slot, "retry_exhausted: 已试 " + (MAX_REVIEW_RETRIES + 1)
            + " 个选题仍未过审；" + lastReason, manual);
    }

    /** 审稿没过且是证据问题：换选题可能换得动，其余失败换不掉。 */
    public static boolean isEvidenceReviewFailure(RuntimeException e) {
        String code = businessCode(e);
        return "editorial_review_unverifiable".equals(code) || "editorial_review_unsupported".equals(code);
    }

    /** 只有数据看板线与趋势洞察线带策划结论，其余线改写无从谈起。 */
    public static boolean supportsStory(String line) {
        return EditorialDecisionService.DATA_BOARD.equals(line)
            || EditorialDecisionService.TREND_INSIGHT.equals(line);
    }

    static String businessCode(RuntimeException e) {
        return e instanceof HeronBusinessException business ? business.getCode() : null;
    }

    /**
     * 建一次候选池，之后总编辑与线内编辑都只从这里取。
     *
     * <p>来源白名单、24 小时时效、数据源的探测状态与 7 天去重全部在这里一次性生效。
     * 之前线内编辑收到摘要后又自己查了一次库，那些边界条件在那次重查里全丢了——
     * 总编辑看到的池子和真正被挑的池子是两批数据。
     */
    /**
     * 为配置里的知识源补候选：人工触发不受逐源 auto 开关限制，无人值守只跑显式开启的源。
     *
     * <p>生成失败只记日志：知识线是备用线，它的选题失败不该拖垮数据看板线的槽位。
     */
    private void collectKnowledgeCandidates(boolean manual) {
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
    public static Set<String> knowledgeKeys(List<HeronVibeProperties.KnowledgeSource> sources, boolean manual) {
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
    public static Set<String> autoResearchSources(List<HeronDataSource> enabled) {
        Set<String> keys = new HashSet<>();
        for (HeronDataSource source : enabled) {
            if (AUTO_ALLOWED.equals(source.getAutoEnabled()) && PROBE_OK.equals(source.getProbeStatus())) {
                keys.add(source.getSourceKey());
            }
        }
        return keys;
    }

    public Set<String> autoResearchSources() {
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
    private void markOpportunityUsed(org.dromara.heron.domain.EditorialSelection selection,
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
    public static List<HeronDataSource> datasetWindow(List<HeronDataSource> sorted, int dayOfYear, int limit) {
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

    /**
     * 总编辑只看概况：带 ID 的候选摘要 + 冻结的数据源候选。
     * 纯投影——方法体内不得出现任何 mapper 调用，查库都属于建池。
     */
    public static EditorialDecisionService.Pools pools(EditorialCandidatePool pool) {
        return pools(pool, List.of());
    }

    /**
     * 带人工锁定的总编辑概况。
     *
     * <p>锁要在建池阶段查好再传进来：这个方法是纯投影，方法体内不得出现 mapper 调用。
     */
    public static EditorialDecisionService.Pools pools(EditorialCandidatePool pool,
                                                List<EditorialDecisionService.LockedScope> lockedScopes) {
        List<EditorialDecisionService.CandidateRef> hot = pool.hot().stream()
            .map(item -> new EditorialDecisionService.CandidateRef(item.getId(), item.getTitle())).toList();
        List<EditorialDecisionService.CandidateRef> articles = pool.articles().stream()
            .map(item -> new EditorialDecisionService.CandidateRef(item.getId(), item.getTitle())).toList();
        List<EditorialDecisionService.DatasetRef> datasets = pool.datasets().stream()
            .map(source -> new EditorialDecisionService.DatasetRef(source.getSourceKey(), datasetLabel(source))).toList();
        // 机会的 label 必须带分数与变化：只给标题，总编辑没有依据判断值不值得做
        List<EditorialDecisionService.OpportunityRef> opportunities = pool.opportunities().stream()
            .map(item -> new EditorialDecisionService.OpportunityRef(item.getId(), opportunityLabel(item))).toList();
        // 知识候选的 label 带钩子：总编辑要判断这个主题能不能抓人
        List<EditorialDecisionService.CandidateRef> knowledge = pool.knowledge().stream()
            .map(item -> new EditorialDecisionService.CandidateRef(item.getId(), knowledgeLabel(item))).toList();
        List<String> recent = pool.recent().stream().map(HeronNewsWork::getTitle)
            .filter(title -> title != null && !title.isBlank()).toList();
        return new EditorialDecisionService.Pools(pool.poolId(), pool.poolHash(), hot, articles, datasets,
            opportunities, recent, lockedScopes, knowledge);
    }

    /** 关时返回 null：留痕不写 scores 键，和接入前的 pool_json 相同。 */
    static boolean scoringEnabled(HeronNewsProperties properties) {
        return properties.getOpportunityScoring() != null && properties.getOpportunityScoring().isEnabled();
    }

    private List<OpportunityScore> observeScores(EditorialCandidatePool pool, LocalDateTime now) {
        if (!scoringEnabled(news)) {
            return null;
        }
        try {
            HeronNewsProperties.OpportunityScoring scoring = news.getOpportunityScoring();
            var config = new OpportunityScorer.OpportunityScoringConfig(
                scoring.getEvidenceWeight(), scoring.getNoveltyWeight(), scoring.getTimelinessWeight(),
                scoring.getAudienceWeight(), scoring.getTensionWeight(), scoring.getVisualWeight(), now);
            List<String> blocklist = scoring.getBlocklist() == null ? List.of() : scoring.getBlocklist();
            return scorePool(pool, recentPublications(now), config, blocklist);
        } catch (RuntimeException e) {
            // 评分是观察，不是闸。查库或权重配错不能把整个槽位打成决策失败。
            log.warn("机会评分失败，本期不写 scores、不改变选线: {}", e.getMessage());
            return null;
        }
    }

    public static List<OpportunityScore> scorePool(EditorialCandidatePool pool,
                                            List<OpportunityFacts.Publication> publications,
                                            OpportunityScorer.OpportunityScoringConfig config,
                                            List<String> blocklist) {
        // 视觉底分只看当前池里的数据源形态包不包含这条 shape（模板级形态留到阶段 2 再接）。
        String shapes = pool.datasets().stream().map(HeronDataSource::getShapes)
            .filter(value -> value != null && !value.isBlank())
            .collect(Collectors.joining(","));
        List<OpportunityScore> scores = new ArrayList<>();
        pool.hot().forEach(item -> scores.add(scoreCandidate(item, "hot", publications, config, blocklist)));
        pool.articles().forEach(item -> scores.add(scoreCandidate(item, "article", publications, config, blocklist)));
        pool.knowledge().forEach(item -> scores.add(scoreCandidate(item, "knowledge", publications, config, blocklist)));
        pool.opportunities().forEach(item -> scores.add(scoreOpportunity(item, shapes, publications, config, blocklist)));
        return List.copyOf(scores);
    }

    private static OpportunityScore scoreCandidate(HeronNewsCandidate candidate, String fallback,
                                                   List<OpportunityFacts.Publication> publications,
                                                   OpportunityScorer.OpportunityScoringConfig config,
                                                   List<String> blocklist) {
        String sourceType = HeronNewsCandidate.SOURCE_RESEARCH.equals(candidate.getSourceKind())
            ? "research" : fallback;
        return scoreFacts(OpportunityFacts.fromCandidate(candidate, sourceType), publications, config, blocklist);
    }

    private static OpportunityScore scoreOpportunity(HeronDataOpportunity opportunity, String shapes,
                                                     List<OpportunityFacts.Publication> publications,
                                                     OpportunityScorer.OpportunityScoringConfig config,
                                                     List<String> blocklist) {
        return scoreFacts(OpportunityFacts.fromOpportunity(opportunity, shapes), publications, config, blocklist);
    }

    private static OpportunityScore scoreFacts(OpportunityFacts facts,
                                               List<OpportunityFacts.Publication> publications,
                                               OpportunityScorer.OpportunityScoringConfig config,
                                               List<String> blocklist) {
        return OpportunityScorer.score(facts,
            OpportunityGate.evaluate(facts, publications, blocklist, config.now()),
            publications, config);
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

    /** 知识候选摘要：标题 + 钩子，钩子过长只留前 80 字。 */
    static String knowledgeLabel(HeronNewsCandidate item) {
        String summary = item.getSummary();
        if (summary == null || summary.isBlank()) {
            return item.getTitle();
        }
        String hook = summary.length() > 80 ? summary.substring(0, 80) + "…" : summary;
        return item.getTitle() + "：" + hook;
    }

    /**
     * 当前生效的人工锁定。
     *
     * <p>读不到就当没有锁：锁是提示，不是闸，不该因为附属查询失败把整个槽位打挂。
     */
    private List<EditorialDecisionService.LockedScope> lockedScopes() {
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

    /**
     * 机会摘要：分数之外必须带取数口径。
     *
     * <p>总编辑要判断「这条该走趋势线还是看板线」，靠的就是形态与点数；
     * 只给分数等于逼它凭标题猜，趋势线于是永远选不出来。
     */
    static String opportunityLabel(HeronDataOpportunity item) {
        String score = item.getScore() == null ? "" : "，分 " + item.getScore().stripTrailingZeros().toPlainString();
        String shape = item.getShape();
        Integer points = item.getWindowPoints();
        String cadence = item.getCadence();
        StringBuilder text = new StringBuilder(item.getHeadline()).append(score);
        if (shape != null || points != null || cadence != null) {
            text.append("（").append(shape == null || shape.isBlank() ? "未知形态" : shape)
                .append("，").append(points == null ? 0 : points).append(" 点，")
                .append(cadence == null || cadence.isBlank() ? "节奏未知" : cadence).append("）");
        }
        return text.toString();
    }

    private static String datasetLabel(HeronDataSource source) {
        return source.getName() + "（" + source.getCadence() + "，" + source.getShapes() + "）";
    }

    /**
     * 失败槽位补跑扫描：调度器每轮调一次，这里按间隔挑出来重跑。
     *
     * <p>只认 failed 且额度没用完、且已经过了补跑间隔的槽位。间隔是必要的——
     * 刚失败就重跑等于原地重试，失败原因没变，只会多烧模型调用。
     *
     * @return 本轮补跑实际产出的条数；产出后自动发布的调度器靠它决定要不要接着发
     */
    public int retryFailedSlots() {
        if (!vibe.getAuto().isEnabled() || paused()) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        List<HeronAutoSlot> failed = slotMapper.selectList(QueryBuilder.lambda(HeronAutoSlot.class)
            .eq(HeronAutoSlot::getSlotDate, LocalDate.now(clock))
            .eq(HeronAutoSlot::getStatus, "failed")
            .lt(HeronAutoSlot::getRetryCount, MAX_SLOT_RETRIES)
            .le(HeronAutoSlot::getUpdateTime, now.minusMinutes(RETRY_DELAY_MINUTES))
            .orderByAsc(HeronAutoSlot::getUpdateTime)
            .last("LIMIT " + SWEEP_LIMIT).build());
        int produced = 0;
        for (HeronAutoSlot slot : failed) {
            try {
                tick(slot.getSlotTime(), false);
                HeronAutoSlot after = slot(slot.getSlotTime());
                if (after != null && "produced".equals(after.getStatus())) {
                    produced++;
                }
            } catch (RuntimeException e) {
                // 槽位体自己会把结果写进槽位表，这里只兜住扫描线程不被取消
                log.warn("失败槽位补跑异常 slot={}: {}", slot.getSlotTime(), e.getMessage());
            }
        }
        return produced;
    }

    /** 失败槽位可不可以再跑一次：只有 failed 且额度没用完才算。 */
    public static boolean retryable(String status, Integer retryCount) {
        return "failed".equals(status) && (retryCount == null ? 0 : retryCount) < MAX_SLOT_RETRIES;
    }

    /**
     * 把同一槽位重新置为 running 并记一次补跑；不能补就跑原来的幂等语义。
     *
     * <p>只动失败槽位：produced 重跑会重复产出，skipped 是有意的空槽（没素材、今天不发、
     * 自动没开），把它们改成 running 等于把「有意的决定」当成故障。
     */
    private boolean resumeFailed(HeronAutoSlot slot, LocalDateTime now) {
        HeronAutoSlot existing = slotMapper.lambda()
            .eq(HeronAutoSlot::getSlotDate, slot.getSlotDate())
            .eq(HeronAutoSlot::getSlotTime, slot.getSlotTime())
            .one();
        if (existing == null || !retryable(existing.getStatus(), existing.getRetryCount())) {
            return false;
        }
        int retries = (existing.getRetryCount() == null ? 0 : existing.getRetryCount()) + 1;
        slot.setRetryCount(retries);
        slotMapper.lambda()
            .set(HeronAutoSlot::getStatus, "running")
            .set(HeronAutoSlot::getRetryCount, retries)
            .set(HeronAutoSlot::getUpdateTime, now)
            .eq(HeronAutoSlot::getSlotDate, slot.getSlotDate())
            .eq(HeronAutoSlot::getSlotTime, slot.getSlotTime())
            .update();
        log.info("槽位失败后补跑 slot={} retry={}", slot.getSlotTime(), retries);
        return true;
    }

    private List<HeronNewsWork> recentWorks() {
        return workMapper.selectList(QueryBuilder.lambda(HeronNewsWork.class)
            .orderByDesc(HeronNewsWork::getUpdateTime).last("LIMIT " + RECENT_LIMIT).build());
    }

    /** 自动模式稿件生产完成后自动确认发布；人工模式稿件不在此扫描范围内。 */
    public void confirmPending() {
        if (!vibe.getAuto().isEnabled() || !vibe.getAuto().isConfirmEnabled() || paused()) {
            return;
        }
        List<HeronNewsWork> works = workMapper.selectList(QueryBuilder.lambda(HeronNewsWork.class)
            .eq(HeronNewsWork::getAutoPublish, "0")
            .isNotNull(HeronNewsWork::getCurrentVersionId)
            .orderByAsc(HeronNewsWork::getUpdateTime).last("LIMIT " + SWEEP_LIMIT).build());
        for (HeronNewsWork work : works) {
            HeronVideoVersion version = versionMapper.selectById(work.getCurrentVersionId());
            if (version == null || !"pending".equals(version.getReviewStatus()) || version.getPublishAt() != null) {
                continue;
            }
            try {
                newsWork.confirmForAuto(work.getId(), version.getId(), vibe.getAuto().getActorId());
            } catch (RuntimeException e) {
                // 留在待确认状态，工作台可见；不重试、不改稿
                log.warn("自动确认失败 workId={} versionId={}: {}", work.getId(), version.getId(), e.getMessage());
            }
        }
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
    public static boolean fromAutoSource(HeronNewsCandidate candidate, Set<Long> sourceIds, Set<String> hosts) {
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

    /**
     * 决策结构化落库。detail 只是一段给人看的文本，编辑策划页要能回答「它看到了什么、为什么这么选」。
     *
     * <p>selected_line 写的是**实际执行线**：早写会把「总编辑想走数据看板、实际走了解说」记反。
     * 总编辑原判线与回退原因放进 pool_json.decision，两者都留才谈得上追溯。
     */
    private void markDecision(HeronAutoSlot slot, EditorialDecision decision,
                              EditorialDecisionService.Pools pools, EditorialChoice choice,
                              List<OpportunityScore> scores) {
        slotMapper.lambda()
            .set(HeronAutoSlot::getSelectedLine, executedLine(decision, choice))
            .set(HeronAutoSlot::getEditorialIntent, clip(decision.editorialIntent(), 500))
            .set(HeronAutoSlot::getDecisionReason, clip(decisionReason(decision, choice), 500))
            .set(HeronAutoSlot::getPoolJson, decisionTrail(pools, decision, choice, scores))
            .set(HeronAutoSlot::getUpdateTime, LocalDateTime.now(clock))
            .eq(HeronAutoSlot::getSlotDate, slot.getSlotDate())
            .eq(HeronAutoSlot::getSlotTime, slot.getSlotTime())
            .update();
    }

    /**
     * 槽位上的决策理由：总编辑给的理由，末尾再挂上被策划闸否掉的候选。
     *
     * <p>策划拒绝是候选级的——一条不行换下一条，最后选上的那条没问题。
     * 但「今天为什么没选那几条」必须留在槽位上，否则数据看板线一旦策划不出故事，
     * 槽位上只剩一句「data_board_empty」，没人知道卡在哪道闸上。
     */
    static String decisionReason(EditorialDecision decision, EditorialChoice choice) {
        String base = decision.reason();
        if (choice == null || choice.storyRejects().isEmpty()) {
            return base;
        }
        return base + "｜策划拒绝：" + String.join("、", choice.storyRejects());
    }

    public static String executedLine(EditorialDecision decision, EditorialChoice choice) {
        if (!decision.publish()) {
            return EditorialDecisionService.NO_PUBLISH;
        }
        return choice != null ? choice.finalLine() : decision.selectedLine();
    }

    /**
     * pool_json 的四个原键一个字都不能改：编辑策划页按 hotHeadlines / articleCandidates /
     * dataSources / recentPublications 直接解析（heron-ui types.ts:58、index.vue:219）。
     * 新键一律平级追加，嵌套会白屏。
     */
    public static String decisionTrail(EditorialDecisionService.Pools pools,
                                        EditorialDecision decision, EditorialChoice choice) {
        return decisionTrail(pools, decision, choice, null);
    }

    public static String decisionTrail(EditorialDecisionService.Pools pools,
                                EditorialDecision decision, EditorialChoice choice,
                                List<OpportunityScore> scores) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode hot = root.putArray("hotHeadlines");
        pools.hot().forEach(ref -> hot.add(ref.label()));
        ArrayNode articles = root.putArray("articleCandidates");
        pools.articles().forEach(ref -> articles.add(ref.label()));
        ArrayNode dataSources = root.putArray("dataSources");
        pools.datasets().forEach(ref -> dataSources.add(ref.label()));
        // 新键平级追加：前端只认上面四个原键，多出来的键它不解析也不会白屏
        ArrayNode opportunities = root.putArray("opportunities");
        pools.opportunities().forEach(ref -> opportunities.add(ref.label()));
        ArrayNode recent = root.putArray("recentPublications");
        pools.recentPublications().forEach(recent::add);
        // 策划拒绝也是平级新键：前端只认上面四个原键，多出来的键它不解析也不会白屏
        ArrayNode storyRejects = root.putArray("storyRejects");
        if (choice != null) {
            choice.storyRejects().forEach(storyRejects::add);
        }
        // scores 为 null 表示开关关：不写这个键，pool_json 与接入前相同。
        if (scores != null) {
            ArrayNode scored = root.putArray("scores");
            scores.forEach(score -> appendScore(scored, score));
        }
        root.put("poolId", pools.poolId());
        root.put("poolHash", pools.poolHash());
        ObjectNode trail = root.putObject("decision");
        trail.put("originalLine", decision.publish() ? decision.selectedLine() : EditorialDecisionService.NO_PUBLISH);
        trail.put("finalLine", executedLine(decision, choice));
        if (decision.focusOpportunityId() != null) {
            trail.put("focusOpportunityId", decision.focusOpportunityId());
        }
        trail.put("fallbackApplied", choice != null && choice.fallbackApplied());
        if (choice != null && choice.fallbackReason() != null) {
            trail.put("fallbackReason", choice.fallbackReason());
        } else {
            trail.putNull("fallbackReason");
        }
        // 选源理由：复盘的问题是「为什么是这个源」，只记 source_key 只能回答「是哪个源」
        String sourceReason = choice == null || choice.selection() == null
            ? null : choice.selection().sourceReason();
        if (sourceReason == null || sourceReason.isBlank()) {
            trail.putNull("sourceReason");
        } else {
            trail.put("sourceReason", clip(sourceReason, 300));
        }
        return JSON.writeValueAsString(root);
    }

    private static void appendScore(ArrayNode scores, OpportunityScore score) {
        ObjectNode node = scores.addObject();
        node.put("refKey", score.refKey());
        node.put("sourceType", score.sourceType());
        node.put("label", score.label());
        node.put("total", score.total());
        node.put("gate", score.gate().name());
        if (score.blockReason() == null) {
            node.putNull("blockReason");
        } else {
            node.put("blockReason", score.blockReason());
        }
        node.put("model_scored", false);
        ObjectNode dimensions = node.putObject("dimensions");
        dimensions.put("evidence", score.dimensions().evidence());
        dimensions.put("novelty", score.dimensions().novelty());
        dimensions.put("timeliness", score.dimensions().timeliness());
        dimensions.put("audience", score.dimensions().audience());
        dimensions.put("tension", score.dimensions().tension());
        dimensions.put("visual", score.dimensions().visual());
    }

    private static String clip(String value, int max) {
        return value == null ? null : value.substring(0, Math.min(value.length(), max));
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private void finish(HeronAutoSlot slot, String status, String detail, Long workId) {
        slotMapper.lambda()
            .set(HeronAutoSlot::getStatus, status)
            .set(HeronAutoSlot::getDetail, clip(detail, 2000))
            .set(HeronAutoSlot::getWorkId, workId)
            .set(HeronAutoSlot::getUpdateTime, LocalDateTime.now(clock))
            .eq(HeronAutoSlot::getSlotDate, slot.getSlotDate())
            .eq(HeronAutoSlot::getSlotTime, slot.getSlotTime())
            .update();
    }

    /**
     * 记一个失败槽位，并检查要不要自动刹车。
     *
     * <p>为什么人工触发不参与：人按下的那一次由人决定下一次。人白天连着试了三次都没成，
     * 说明眼下这条片子有问题，不代表无人值守该停——停了反而会让人半夜发现今天没有产出。
     */
    private void failed(HeronAutoSlot slot, String detail, boolean manual) {
        finish(slot, "failed", detail, null);
        if (manual) {
            return;
        }
        autoStopIfFailing(detail);
    }

    /**
     * 连续失败够多就把自动产出停掉，并把原因写进暂停标记。
     *
     * <p>照 {@code DatasetFetchService} 的成熟模式：连续失败才判死，单次抖动只记计数。
     * 不设冷却时间——自动暂停是要人确认的事，恢复必须是显式动作。
     */
    private void autoStopIfFailing(String lastDetail) {
        if (paused()) {
            return;
        }
        int streak = consecutiveFailedStreak(recentSlotStatuses(now()));
        if (streak < AUTO_STOP_FAILURE_STREAK) {
            return;
        }
        String reason = "auto_stop: 连续 " + streak + " 个槽位失败，已自动暂停自动产出（" + clip(lastDetail, 200)
            + "）；确认原因后点「恢复」";
        pauseStore.pause(true, reason);
        log.warn("自动产出已自动暂停: {}", reason);
    }

    /** 今天最近几个槽位（含刚写完的这一行）的状态，按更新时间从近到远。 */
    private List<String> recentSlotStatuses(LocalDateTime now) {
        try {
            return slotMapper.selectList(QueryBuilder.lambda(HeronAutoSlot.class)
                .eq(HeronAutoSlot::getSlotDate, now.toLocalDate())
                .orderByDesc(HeronAutoSlot::getUpdateTime)
                .last("LIMIT " + AUTO_STOP_FAILURE_STREAK).build()).stream()
                .map(HeronAutoSlot::getStatus)
                .toList();
        } catch (RuntimeException e) {
            // 刹车读数失败不能让槽位本身失败：这一次产出该怎么收尾已经定了
            log.warn("读取最近槽位状态失败，跳过自动刹车检查: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 末尾连续失败的个数。入参顺序是「从最近到更早」，遇到第一个非 failed 就停。
     *
     * <p>只数末尾：中间成功过一次，说明链路是通的，后面的失败各有各的原因，不该合并成一次刹车。
     */
    public static int consecutiveFailedStreak(List<String> statusesNewestFirst) {
        int streak = 0;
        for (String status : statusesNewestFirst) {
            if (!"failed".equals(status)) {
                break;
            }
            streak++;
        }
        return streak;
    }
}
