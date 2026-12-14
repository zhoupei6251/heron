package org.dromara.heron.video.auto;

import org.dromara.heron.domain.EditorialCandidatePool;
import org.dromara.heron.domain.EditorialChoice;
import org.dromara.heron.domain.EditorialDecision;
import org.dromara.heron.domain.HeronDataOpportunity;
import org.dromara.heron.domain.HeronDataSource;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronNewsWork;
import org.dromara.heron.intake.research.EditorialDecisionService;
import org.dromara.heron.intake.research.OpportunityFacts;
import org.dromara.heron.intake.research.OpportunityGate;
import org.dromara.heron.intake.research.OpportunityScore;
import org.dromara.heron.intake.research.OpportunityScorer;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 总编辑看到的概况、机会评分与槽位上的决策留痕。
 *
 * <p>自 {@link VideoAutoService} 原样拆出；全部是纯函数，方法体内不得出现 mapper 调用——查库属于建池。
 */
final class VideoAutoDecisionTrail {
    /** 本地 mapper：决策留痕要在纯单测里可验，不能依赖 Spring 上下文里的 JsonUtils。 */
    private static final tools.jackson.databind.json.JsonMapper JSON =
        tools.jackson.databind.json.JsonMapper.builder().build();

    private VideoAutoDecisionTrail() {
    }

    /**
     * 总编辑只看概况：带 ID 的候选摘要 + 冻结的数据源候选。
     * 纯投影——方法体内不得出现任何 mapper 调用，查库都属于建池。
     */
    static EditorialDecisionService.Pools pools(EditorialCandidatePool pool) {
        return pools(pool, List.of());
    }

    /**
     * 带人工锁定的总编辑概况。
     *
     * <p>锁要在建池阶段查好再传进来：这个方法是纯投影，方法体内不得出现 mapper 调用。
     */
    static EditorialDecisionService.Pools pools(EditorialCandidatePool pool,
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

    static List<OpportunityScore> scorePool(EditorialCandidatePool pool,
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

    static String executedLine(EditorialDecision decision, EditorialChoice choice) {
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
    static String decisionTrail(EditorialDecisionService.Pools pools,
                                EditorialDecision decision, EditorialChoice choice) {
        return decisionTrail(pools, decision, choice, null);
    }

    static String decisionTrail(EditorialDecisionService.Pools pools,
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

    static String clip(String value, int max) {
        return value == null ? null : value.substring(0, Math.min(value.length(), max));
    }
}
