package org.dromara.heron.service.impl;

import org.dromara.heron.domain.EditorialCandidatePool;
import org.dromara.heron.domain.EditorialChoice;
import org.dromara.heron.domain.EditorialSelection;
import org.dromara.heron.domain.HeronDataSource;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronNewsWork;
import org.dromara.heron.service.impl.shared.production.NewsAutoService;
import org.dromara.heron.service.impl.shared.research.EditorialDecisionService;
import org.dromara.heron.service.impl.shared.research.OpportunityFacts;
import org.dromara.heron.service.impl.shared.research.OpportunityScore;
import org.dromara.heron.service.impl.shared.research.OpportunityScorer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 决策落库口径：槽位记最终执行线，pool_json 同时保留原判线与回退原因。
 *
 * <p>这里只验纯逻辑（投影、行选择、trail 形状）。tick 里的调用顺序由
 * {@code NewsAutoTickTest}（mysql 组）覆盖——纯单测里 mock 那条链只会测到 mock 自己。
 */
@DisplayName("自动决策：原判线与执行线都要留痕")
class NewsAutoDecisionTrailTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static HeronNewsCandidate candidate(long id, String title) {
        HeronNewsCandidate item = new HeronNewsCandidate();
        item.setId(id);
        item.setTitle(title);
        return item;
    }

    private static HeronDataSource dataset(String key, String name) {
        HeronDataSource source = new HeronDataSource();
        source.setSourceKey(key);
        source.setName(name);
        source.setCadence("daily");
        source.setShapes("long");
        return source;
    }

    private static EditorialSelection explainer() {
        return new EditorialSelection(EditorialDecisionService.NEWS_EXPLAINER, 101L, null, false,
            "news-9x16", "讲清楚产业影响", List.of("s101"));
    }

    private static EditorialDecisionService.Decision decision(String line) {
        return new EditorialDecisionService.Decision("PUBLISH", line, "值得做", "讲清楚产业影响", null);
    }

    @Test
    @DisplayName("总编辑摘要带 ID，数据源带 key，pool 身份原样透传")
    void poolsProjectionCarriesIdentity() {
        HeronNewsWork recent = new HeronNewsWork();
        recent.setTitle("昨天那条");
        EditorialCandidatePool pool = EditorialCandidatePool.of(
            List.of(candidate(101L, "正文A")), item -> true,
            List.of(dataset("worldbank-gdp", "世界银行 GDP")), List.of(), List.of(recent));

        EditorialDecisionService.Pools pools = NewsAutoService.pools(pool);

        assertEquals(pool.poolId(), pools.poolId());
        assertEquals(pool.poolHash(), pools.poolHash());
        assertEquals(101L, pools.articles().get(0).candidateId());
        assertEquals("正文A", pools.articles().get(0).label());
        assertEquals("worldbank-gdp", pools.datasets().get(0).sourceKey());
        assertTrue(pools.datasets().get(0).label().contains("世界银行 GDP"));
        assertEquals(List.of("昨天那条"), pools.recentPublications());
    }

    @Test
    @DisplayName("知识源逐源准入：无人值守只认显式开启的源，人工触发不受限制")
    void knowledgeSourceKeysRespectPerSourceAuto() {
        org.dromara.heron.service.impl.shared.support.HeronNewsProperties.KnowledgeSource on =
            new org.dromara.heron.service.impl.shared.support.HeronNewsProperties.KnowledgeSource();
        on.setSourceKey("how-to-live-better");
        on.setAuto(true);
        org.dromara.heron.service.impl.shared.support.HeronNewsProperties.KnowledgeSource off =
            new org.dromara.heron.service.impl.shared.support.HeronNewsProperties.KnowledgeSource();
        off.setSourceKey("second-book");
        off.setAuto(false);

        assertEquals(java.util.Set.of("how-to-live-better"),
            NewsAutoService.knowledgeKeys(List.of(on, off), false));
        assertEquals(java.util.Set.of("how-to-live-better", "second-book"),
            NewsAutoService.knowledgeKeys(List.of(on, off), true));
        assertEquals(java.util.Set.of(), NewsAutoService.knowledgeKeys(null, false));
    }

    @Test
    @DisplayName("知识候选在总编辑摘要里带标题与钩子，不放热榜/正文池")
    void knowledgeRefsCarryHook() {
        HeronNewsCandidate knowledge = candidate(301L, "第一次租房先做这三件事");
        knowledge.setSourceKind(HeronNewsCandidate.SOURCE_KNOWLEDGE);
        knowledge.setSummary("押金条款写清楚，比什么都省钱");
        EditorialCandidatePool pool = EditorialCandidatePool.of(
            List.of(knowledge), item -> true, List.of(), List.of(), List.of());

        EditorialDecisionService.Pools pools = NewsAutoService.pools(pool);

        assertEquals(List.of(), pools.hot());
        assertEquals(List.of(), pools.articles());
        assertEquals(301L, pools.knowledge().get(0).candidateId());
        assertTrue(pools.knowledge().get(0).label().contains("押金条款"));
    }

    @Test
    @DisplayName("回退后槽位记最终线，pool_json 里原判线仍在")
    void trailKeepsOriginalLine() {
        EditorialCandidatePool pool = EditorialCandidatePool.of(
            List.of(candidate(101L, "正文A")), item -> true, List.of(), List.of(), List.of());
        EditorialDecisionService.Pools pools = NewsAutoService.pools(pool);
        EditorialDecisionService.Decision decision = decision(EditorialDecisionService.DATA_BOARD);
        EditorialChoice choice = new EditorialChoice(explainer(), EditorialDecisionService.DATA_BOARD,
            true, "data_board_empty");

        assertEquals(EditorialDecisionService.NEWS_EXPLAINER, NewsAutoService.executedLine(decision, choice));

        JsonNode trail = JSON.readTree(NewsAutoService.decisionTrail(pools, decision, choice));
        // 前端按这 4 个键直接解析，一个都不能少、不能改类型
        assertTrue(trail.path("hotHeadlines").isArray());
        assertTrue(trail.path("articleCandidates").isArray());
        assertTrue(trail.path("dataSources").isArray());
        assertTrue(trail.path("recentPublications").isArray());
        assertEquals("正文A", trail.path("articleCandidates").get(0).asString());
        assertEquals(pool.poolId(), trail.path("poolId").asString());
        assertEquals(pool.poolHash(), trail.path("poolHash").asString());
        assertEquals(EditorialDecisionService.DATA_BOARD, trail.path("decision").path("originalLine").asString());
        assertEquals(EditorialDecisionService.NEWS_EXPLAINER, trail.path("decision").path("finalLine").asString());
        assertTrue(trail.path("decision").path("fallbackApplied").asBoolean());
        assertEquals("data_board_empty", trail.path("decision").path("fallbackReason").asString());
    }

    @Test
    @DisplayName("没回退就不写原因；不发也不留空线")
    void trailWithoutFallback() {
        EditorialCandidatePool pool = EditorialCandidatePool.of(
            List.of(candidate(101L, "正文A")), item -> true, List.of(), List.of(), List.of());
        EditorialDecisionService.Pools pools = NewsAutoService.pools(pool);
        EditorialChoice choice = new EditorialChoice(explainer(), EditorialDecisionService.NEWS_EXPLAINER,
            false, null);

        JsonNode trail = JSON.readTree(NewsAutoService.decisionTrail(pools,
            decision(EditorialDecisionService.NEWS_EXPLAINER), choice));
        assertFalse(trail.path("decision").path("fallbackApplied").asBoolean());
        assertTrue(trail.path("decision").path("fallbackReason").isNull());

        EditorialDecisionService.Decision noPublish =
            new EditorialDecisionService.Decision("NO_PUBLISH", "", "撑不起一条片子", "", null);
        assertEquals(EditorialDecisionService.NO_PUBLISH, NewsAutoService.executedLine(noPublish, null));
        JsonNode noPublishTrail = JSON.readTree(NewsAutoService.decisionTrail(pools, noPublish, null));
        assertEquals(EditorialDecisionService.NO_PUBLISH, noPublishTrail.path("decision").path("originalLine").asString());
        assertEquals(EditorialDecisionService.NO_PUBLISH, noPublishTrail.path("decision").path("finalLine").asString());
    }

    @Test
    @DisplayName("pool_json 的 decision 里带选源理由，没有理由就显式 null")
    void trailCarriesSourceReason() {
        EditorialCandidatePool pool = EditorialCandidatePool.of(
            List.of(candidate(101L, "正文A")), item -> true,
            List.of(dataset("sina-gold-xau", "新浪黄金")), List.of(), List.of());
        EditorialDecisionService.Pools pools = NewsAutoService.pools(pool);
        EditorialDecisionService.Decision decision = decision(EditorialDecisionService.DATA_BOARD);

        EditorialSelection withReason = new EditorialSelection(EditorialDecisionService.DATA_BOARD, null,
            "sina-gold-xau", false, "data-9x16", "金价站上关键位", List.of(), null, null, null)
            .withSourceReason("降级速览：市场 当日轮换（sina-gold-xau，cadence=daily）；模型判 none");
        JsonNode trail = JSON.readTree(NewsAutoService.decisionTrail(pools, decision,
            new EditorialChoice(withReason, EditorialDecisionService.DATA_BOARD, false, null)));
        assertEquals("降级速览：市场 当日轮换（sina-gold-xau，cadence=daily）；模型判 none",
            trail.path("decision").path("sourceReason").asString());

        // 解说线没有选源这回事：给 null 而不是留一句空话
        JsonNode explainerTrail = JSON.readTree(NewsAutoService.decisionTrail(pools, decision,
            new EditorialChoice(explainer(), EditorialDecisionService.NEWS_EXPLAINER, false, null)));
        assertTrue(explainerTrail.path("decision").path("sourceReason").isNull());
    }

    @Test
    @DisplayName("开关关时不写 scores 键：pool_json 形状与接入前逐键相同")
    void trailWithoutScoresKeepsLegacyShape() {
        EditorialCandidatePool pool = EditorialCandidatePool.of(
            List.of(candidate(101L, "正文A")), item -> true, List.of(), List.of(), List.of());
        EditorialDecisionService.Pools pools = NewsAutoService.pools(pool);

        JsonNode trail = JSON.readTree(NewsAutoService.decisionTrail(pools,
            decision(EditorialDecisionService.NEWS_EXPLAINER),
            new EditorialChoice(explainer(), EditorialDecisionService.NEWS_EXPLAINER, false, null)));

        assertTrue(trail.has("hotHeadlines"));
        assertTrue(trail.has("articleCandidates"));
        assertTrue(trail.has("dataSources"));
        assertTrue(trail.has("recentPublications"));
        assertTrue(trail.has("poolId"));
        assertTrue(trail.has("poolHash"));
        assertTrue(trail.has("decision"));
        assertFalse(trail.has("scores"), "开关关时不写 scores 键");
    }

    @Test
    @DisplayName("scores 只进留痕：有没有评分都算出同一 poolHash")
    void scoresDoNotEnterPoolDigest() {
        EditorialCandidatePool pool = EditorialCandidatePool.of(
            List.of(candidate(101L, "正文A")), item -> true, List.of(), List.of(), List.of());
        EditorialDecisionService.Pools pools = NewsAutoService.pools(pool);
        EditorialChoice choice = new EditorialChoice(explainer(), EditorialDecisionService.NEWS_EXPLAINER,
            false, null);
        OpportunityScore score = new OpportunityScore("candidate:101", "article", "正文A", 44,
            new OpportunityScore.Dimensions(30, 100, 100, 50, 0, 0),
            OpportunityScore.Gate.PASS, null);

        JsonNode scored = JSON.readTree(NewsAutoService.decisionTrail(pools,
            decision(EditorialDecisionService.NEWS_EXPLAINER), choice, List.of(score)));
        JsonNode plain = JSON.readTree(NewsAutoService.decisionTrail(pools,
            decision(EditorialDecisionService.NEWS_EXPLAINER), choice));

        assertEquals(plain.path("poolHash").asString(), scored.path("poolHash").asString());
        assertEquals(1, scored.path("scores").size());
        JsonNode node = scored.path("scores").get(0);
        assertEquals("candidate:101", node.path("refKey").asString());
        assertEquals("article", node.path("sourceType").asString());
        assertEquals(44, node.path("total").asInt());
        assertEquals("PASS", node.path("gate").asString());
        assertTrue(node.path("blockReason").isNull());
        assertFalse(node.path("model_scored").asBoolean(), "阶段 1 不调模型，必须显式留 false");
        assertEquals(30, node.path("dimensions").path("evidence").asInt());
    }

    @Test
    @DisplayName("阶段 1 的 scores 覆盖候选与机会两类来源，BLOCK 也照常留在池里")
    void scorePoolObservesBlockedCandidates() {
        HeronNewsCandidate blocked = candidate(12L, "内幕消息");
        blocked.setDedupKey("same-key");
        blocked.setLastSeenAt(java.time.LocalDateTime.of(2026, 11, 25, 12, 0));
        org.dromara.heron.domain.HeronDataOpportunity opportunity =
            new org.dromara.heron.domain.HeronDataOpportunity();
        opportunity.setId(12L);
        opportunity.setHeadline("机会标题");
        opportunity.setDedupKey("opportunity-key");
        opportunity.setObservedAt(java.time.LocalDateTime.of(2026, 11, 25, 12, 0));
        opportunity.setPoints(10);
        opportunity.setWindowPoints(10);
        opportunity.setSignals("{\"coverage\":0.9}");
        EditorialCandidatePool pool = EditorialCandidatePool.of(
            List.of(blocked), item -> false,
            List.of(dataset("worldbank-gdp", "世界银行 GDP")), List.of(), List.of(), List.of(opportunity));
        var config = OpportunityScorer.OpportunityScoringConfig
            .defaults(java.time.LocalDateTime.of(2026, 11, 25, 12, 0));

        List<OpportunityScore> scores = NewsAutoService.scorePool(pool,
            List.of(new OpportunityFacts.Publication(77L, "另一条", "same-key",
                java.time.LocalDateTime.of(2026, 11, 20, 12, 0))), config, List.of("内幕"));

        assertEquals(2, scores.size());
        assertEquals("candidate:12", scores.get(0).refKey());
        assertEquals(OpportunityScore.Gate.BLOCK, scores.get(0).gate(),
            "重复与合规都命中时优先报重复");
        assertTrue(scores.get(0).blockReason().contains("duplicate_recent"));
        assertEquals("hot", scores.get(0).sourceType());
        assertEquals("opportunity:12", scores.get(1).refKey(), "同一 id 的机会是另一条对象");
        assertEquals("opportunity", scores.get(1).sourceType());
        assertEquals(OpportunityScore.Gate.PASS, scores.get(1).gate());
    }

    @Test
    @DisplayName("只数末尾连续失败：中间成功过一次就不合并成一次刹车")
    void autoStopStreakCountsOnlyTrailingFailures() {
        assertEquals(0, NewsAutoService.consecutiveFailedStreak(List.of()), "没有槽位就没有连败");
        assertEquals(0, NewsAutoService.consecutiveFailedStreak(List.of("produced", "failed", "failed")));
        assertEquals(2, NewsAutoService.consecutiveFailedStreak(List.of("failed", "failed", "produced")));
        assertEquals(3, NewsAutoService.consecutiveFailedStreak(List.of("failed", "failed", "failed")));
        assertEquals(2, NewsAutoService.consecutiveFailedStreak(List.of("failed", "failed")));
        assertEquals(NewsAutoService.AUTO_STOP_FAILURE_STREAK,
            NewsAutoService.consecutiveFailedStreak(List.of("failed", "failed", "failed")),
            "恰好到阈值就该刹车");
    }
}
