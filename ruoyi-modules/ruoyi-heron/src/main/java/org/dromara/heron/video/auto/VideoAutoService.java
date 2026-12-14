package org.dromara.heron.video.auto;

import org.dromara.heron.video.workbench.VideoWorkServiceImpl;
import org.dromara.heron.video.pipeline.VideoProductionDomain;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronVibeProperties;
import org.dromara.heron.domain.EditorialCandidatePool;
import org.dromara.heron.domain.EditorialChoice;
import org.dromara.heron.domain.EditorialDecision;
import org.dromara.heron.domain.HeronAutoSlot;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronDataSource;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronNewsWork;
import org.dromara.heron.domain.HeronVideoVersion;
import org.dromara.heron.domain.bo.VideoStoryBo;
import org.dromara.heron.domain.vo.VideoWorkVo;
import org.dromara.heron.persistence.mapper.HeronAutoSlotMapper;
import org.dromara.heron.persistence.mapper.HeronDataOpportunityMapper;
import org.dromara.heron.persistence.mapper.HeronDataSourceMapper;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronNewsSourceMapper;
import org.dromara.heron.persistence.mapper.HeronNewsWorkMapper;
import org.dromara.heron.persistence.mapper.HeronVideoVersionMapper;
import org.dromara.heron.api.IAutoPauseStore;
import org.dromara.heron.video.evidence.dataset.DatasetRouter;
import org.dromara.heron.video.evidence.knowledge.KnowledgeCandidateCollector;
import org.dromara.heron.intake.research.EditorialDecisionService;
import org.dromara.heron.video.evidence.EditorialLineEditor;
import org.dromara.heron.intake.research.NewsCandidateScreener;
import org.dromara.heron.intake.research.OpportunityScore;
import org.dromara.heron.intake.research.StrategyReferenceService;
import org.dromara.heron.video.script.StoryRewriter;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 自动产出：每个 cron 槽位最多产出一条，槽位幂等键是日期+时刻。
 * 人工闸在这里被关掉，换来的约束是：源级开关、24 小时时效、热度优先、同源不连续、空池跳过、可下架。
 */
@Service
@Slf4j
public class VideoAutoService {
    private static final int SWEEP_LIMIT = 10;
    /** 审稿没过时换选题的次数上限：加上首次，同一槽位最多试 3 个选题。 */
    private static final int MAX_REVIEW_RETRIES = 2;
    /**
     * 连续这么多个选题都「核不了」就停手。
     *
     * <p>核不了是证据片段的质量问题——换选题救不了，继续换只是多烧几轮模型调用。
     */
    private static final int UNVERIFIABLE_STREAK_LIMIT = 2;
    /** 一个槽位最多改写一次策划结论：改写是定点修，一次改不动说明问题不在故事上。 */
    private static final int MAX_STORY_REWRITES = 1;
    /**
     * 连续这么多个槽位失败就自动暂停自动产出。
     *
     * <p>与 {@code DatasetFetchService.MAX_CONSECUTIVE_FAILURES} 同一条规矩：
     * 连续失败够多次才处置，单次抖动只留痕。三个槽位一天全废，就不是抖动而是链路坏了。
     */
    public static final int AUTO_STOP_FAILURE_STREAK = VideoAutoSlotLedger.AUTO_STOP_FAILURE_STREAK;

    private final HeronVibeProperties vibe;
    private final HeronNewsWorkMapper workMapper;
    private final HeronVideoVersionMapper versionMapper;
    private final VideoWorkServiceImpl newsWork;
    private final EditorialDecisionService editorial;
    private final EditorialLineEditor lineEditor;
    private final StoryRewriter storyRewriter;
    private final Clock clock;
    private final VideoAutoPoolBuilder poolBuilder;
    private final VideoAutoSlotLedger slotLedger;

    @org.springframework.beans.factory.annotation.Autowired
    public VideoAutoService(HeronNewsProperties news, HeronVibeProperties vibe, HeronNewsSourceMapper sourceMapper,
                           HeronNewsCandidateMapper candidateMapper, HeronNewsWorkMapper workMapper,
                           HeronVideoVersionMapper versionMapper, HeronAutoSlotMapper slotMapper,
                           HeronDataOpportunityMapper opportunityMapper,
                           HeronDataSourceMapper dataSourceMapper,
                           VideoWorkServiceImpl newsWork, IAutoPauseStore pauseStore, NewsCandidateScreener screener,
                           EditorialDecisionService editorial, VideoProductionDomain domain, EditorialLineEditor lineEditor,
                           DatasetRouter datasetRouter, StrategyReferenceService references,
                           KnowledgeCandidateCollector knowledgeCollector, StoryRewriter storyRewriter) {
        this(news, vibe, sourceMapper, candidateMapper, workMapper, versionMapper, slotMapper, opportunityMapper,
            dataSourceMapper, newsWork, pauseStore, screener, editorial, domain, lineEditor, datasetRouter, references,
            knowledgeCollector, storyRewriter, Clock.systemUTC());
    }

    public VideoAutoService(HeronNewsProperties news, HeronVibeProperties vibe, HeronNewsSourceMapper sourceMapper,
                           HeronNewsCandidateMapper candidateMapper, HeronNewsWorkMapper workMapper,
                           HeronVideoVersionMapper versionMapper, HeronAutoSlotMapper slotMapper,
                           HeronDataOpportunityMapper opportunityMapper,
                           HeronDataSourceMapper dataSourceMapper,
                           VideoWorkServiceImpl newsWork, IAutoPauseStore pauseStore, NewsCandidateScreener screener,
                           EditorialDecisionService editorial, VideoProductionDomain domain, EditorialLineEditor lineEditor,
                           DatasetRouter datasetRouter, StrategyReferenceService references,
                           KnowledgeCandidateCollector knowledgeCollector, StoryRewriter storyRewriter, Clock clock) {
        this.vibe = vibe;
        this.workMapper = workMapper;
        this.versionMapper = versionMapper;
        this.newsWork = newsWork;
        this.editorial = editorial;
        this.lineEditor = lineEditor;
        this.storyRewriter = storyRewriter;
        this.clock = clock;
        this.poolBuilder = new VideoAutoPoolBuilder(news, vibe, sourceMapper, candidateMapper, workMapper,
            versionMapper, opportunityMapper, dataSourceMapper, datasetRouter, references, knowledgeCollector, clock);
        this.slotLedger = new VideoAutoSlotLedger(slotMapper, pauseStore, clock);
    }

    public boolean paused() {
        return slotLedger.paused();
    }

    public void pause(boolean paused) {
        slotLedger.pause(paused);
    }

    public HeronAutoSlot slot(String slotTime) {
        return slotLedger.slot(slotTime);
    }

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
        if (!slotLedger.open(slot, now)) {
            return;
        }
        if (!manual && !vibe.getAuto().isEnabled()) {
            slotLedger.finish(slot, "skipped", "auto_disabled", null);
            return;
        }
        if (!manual && slotLedger.paused()) {
            slotLedger.finish(slot, "skipped", "paused", null);
            return;
        }
        poolBuilder.collectKnowledgeCandidates(manual);
        EditorialDecisionService.Pools pools;
        EditorialDecision decision;
        EditorialCandidatePool pool;
        List<OpportunityScore> scores = null;
        try {
            VideoAutoPoolBuilder.BuiltPool built = poolBuilder.buildPool(now, manual);
            pool = built.pool();
            if (pool.isEmpty()) {
                slotLedger.finish(slot, "skipped", built.emptyReason(), null);
                return;
            }
            pools = pools(pool, poolBuilder.lockedScopes());
            scores = poolBuilder.observeScores(pool, now);
            decision = editorial.decide(pools);
        } catch (RuntimeException e) {
            slotLedger.failed(slot, "editorial_decision: " + e.getMessage(), manual);
            return;
        }
        if (!decision.publish()) {
            slotLedger.markDecision(slot, decision, pools, null, scores);
            slotLedger.finish(slot, "skipped", "no_publish: " + decision.reason(), null);
            return;
        }
        EditorialCandidatePool current = pool;
        Set<Long> triedCandidates = new HashSet<>();
        Set<String> triedSources = new HashSet<>();
        int unverifiableStreak = 0;
        int storyRewrites = 0;
        String lastReason = null;
        for (int attempt = 0; attempt <= MAX_REVIEW_RETRIES; attempt++) {
            Optional<EditorialChoice> choice;
            try {
                choice = lineEditor.select(decision.selectedLine(), current, decision.editorialIntent(),
                    attempt == 0 ? decision.focusCandidateId() : null,
                    attempt == 0 ? decision.focusOpportunityId() : null);
            } catch (RuntimeException e) {
                slotLedger.failed(slot, "line_editor: " + e.getMessage(), manual);
                return;
            }
            if (choice.isEmpty()) {
                if (attempt == 0) {
                    slotLedger.markDecision(slot, decision, pools, null, scores);
                    slotLedger.finish(slot, "skipped", "no_fit: " + decision.selectedLine(), null);
                } else {
                    slotLedger.failed(slot, "retry_no_fit: 换选题后池子里已无可用素材", manual);
                }
                return;
            }
            EditorialChoice picked = choice.get();
            slotLedger.markDecision(slot, decision, pools, picked, scores);
            slotLedger.markCandidate(slot, picked.selection().candidateId());
            VideoWorkVo work = null;
            try {
                work = newsWork.claimForAuto(picked.selection(), vibe.getAuto().getActorId());
                org.dromara.heron.domain.vo.ProductionReceiptVo receipt = newsWork.generateForAuto(
                    work.getId(), "auto:" + today + ":" + slotTime, decision, picked.selection());
                poolBuilder.markOpportunityUsed(picked.selection(), receipt);
                slotLedger.finish(slot, "produced", picked.finalLine() + "：" + decision.editorialIntent(), work.getId());
                return;
            } catch (RuntimeException e) {
                log.warn("自动产出槽位失败 slot={} attempt={} {}: {}",
                    slotTime, attempt, e.getClass().getSimpleName(), e.getMessage());
                if (work != null && storyRewrites < MAX_STORY_REWRITES
                    && isEvidenceReviewFailure(e) && supportsStory(picked.finalLine())) {
                    storyRewrites++;
                    try {
                        Map<String, Object> rewritten = storyRewriter.rewrite(work.getId(), e.getMessage());
                        org.dromara.heron.domain.vo.ProductionReceiptVo receipt =
                            newsWork.reproduceWithStoryForAuto(work.getId(),
                                new VideoStoryBo("auto-rewrite:" + today + ":" + slotTime + ":" + storyRewrites,
                                    work.getRevision(), rewritten),
                                vibe.getAuto().getActorId());
                        poolBuilder.markOpportunityUsed(picked.selection(), receipt);
                        slotLedger.finish(slot, "produced", "story_rewritten：" + decision.editorialIntent(), work.getId());
                        return;
                    } catch (RuntimeException rewriteFailure) {
                        log.warn("改写策划结论后仍没过 workId={}: {}", work.getId(), rewriteFailure.getMessage());
                    }
                }
                if (work != null) {
                    try {
                        newsWork.abandonAuto(work.getId());
                    } catch (RuntimeException compensation) {
                        log.warn("自动产出补偿失败 workId={}: {}", work.getId(), compensation.getMessage());
                    }
                }
                if (!isEvidenceReviewFailure(e)) {
                    slotLedger.failed(slot, e.getMessage(), manual);
                    return;
                }
                lastReason = e.getMessage();
                unverifiableStreak = "editorial_review_unverifiable".equals(businessCode(e))
                    ? unverifiableStreak + 1 : 0;
                if (unverifiableStreak >= UNVERIFIABLE_STREAK_LIMIT) {
                    slotLedger.failed(slot, "evidence_fragment_poor: 连续 " + unverifiableStreak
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
        slotLedger.failed(slot, "retry_exhausted: 已试 " + (MAX_REVIEW_RETRIES + 1)
            + " 个选题仍未过审；" + lastReason, manual);
    }

    public static boolean isEvidenceReviewFailure(RuntimeException e) {
        String code = businessCode(e);
        return "editorial_review_unverifiable".equals(code) || "editorial_review_unsupported".equals(code);
    }

    public static boolean supportsStory(String line) {
        return EditorialDecisionService.DATA_BOARD.equals(line)
            || EditorialDecisionService.TREND_INSIGHT.equals(line);
    }

    static String businessCode(RuntimeException e) {
        return e instanceof HeronBusinessException business ? business.getCode() : null;
    }

    public int retryFailedSlots() {
        if (!vibe.getAuto().isEnabled() || slotLedger.paused()) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        int produced = 0;
        for (HeronAutoSlot slot : slotLedger.retryDue(now, SWEEP_LIMIT)) {
            try {
                tick(slot.getSlotTime(), false);
                HeronAutoSlot after = slotLedger.slot(slot.getSlotTime());
                if (after != null && "produced".equals(after.getStatus())) {
                    produced++;
                }
            } catch (RuntimeException e) {
                log.warn("失败槽位补跑异常 slot={}: {}", slot.getSlotTime(), e.getMessage());
            }
        }
        return produced;
    }

    public static boolean retryable(String status, Integer retryCount) {
        return VideoAutoSlotLedger.retryable(status, retryCount);
    }

    public void confirmPending() {
        if (!vibe.getAuto().isEnabled() || !vibe.getAuto().isConfirmEnabled() || slotLedger.paused()) {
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
                log.warn("自动确认失败 workId={} versionId={}: {}", work.getId(), version.getId(), e.getMessage());
            }
        }
    }

    public static Set<String> knowledgeKeys(List<HeronVibeProperties.KnowledgeSource> sources, boolean manual) {
        return VideoAutoPoolBuilder.knowledgeKeys(sources, manual);
    }

    public static Set<String> autoResearchSources(List<HeronDataSource> enabled) {
        return VideoAutoPoolBuilder.autoResearchSources(enabled);
    }

    public static List<HeronDataSource> datasetWindow(List<HeronDataSource> sorted, int dayOfYear, int limit) {
        return VideoAutoPoolBuilder.datasetWindow(sorted, dayOfYear, limit);
    }

    public static EditorialDecisionService.Pools pools(EditorialCandidatePool pool) {
        return VideoAutoDecisionTrail.pools(pool);
    }

    public static EditorialDecisionService.Pools pools(EditorialCandidatePool pool,
                                                      List<EditorialDecisionService.LockedScope> lockedScopes) {
        return VideoAutoDecisionTrail.pools(pool, lockedScopes);
    }

    public static List<OpportunityScore> scorePool(EditorialCandidatePool pool,
                                                   List<org.dromara.heron.intake.research.OpportunityFacts.Publication> publications,
                                                   org.dromara.heron.intake.research.OpportunityScorer.OpportunityScoringConfig config,
                                                   List<String> blocklist) {
        return VideoAutoDecisionTrail.scorePool(pool, publications, config, blocklist);
    }

    public static boolean fromAutoSource(HeronNewsCandidate candidate, Set<Long> sourceIds, Set<String> hosts) {
        return VideoAutoPoolBuilder.fromAutoSource(candidate, sourceIds, hosts);
    }

    public static String executedLine(EditorialDecision decision, EditorialChoice choice) {
        return VideoAutoDecisionTrail.executedLine(decision, choice);
    }

    public static String decisionTrail(EditorialDecisionService.Pools pools,
                                       EditorialDecision decision, EditorialChoice choice) {
        return VideoAutoDecisionTrail.decisionTrail(pools, decision, choice);
    }

    public static String decisionTrail(EditorialDecisionService.Pools pools,
                                       EditorialDecision decision, EditorialChoice choice,
                                       List<OpportunityScore> scores) {
        return VideoAutoDecisionTrail.decisionTrail(pools, decision, choice, scores);
    }

    public static int consecutiveFailedStreak(List<String> statusesNewestFirst) {
        return VideoAutoSlotLedger.consecutiveFailedStreak(statusesNewestFirst);
    }
}
