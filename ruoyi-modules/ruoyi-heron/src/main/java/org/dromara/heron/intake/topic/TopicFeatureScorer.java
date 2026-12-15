package org.dromara.heron.intake.topic;

import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicSignal;
import org.dromara.heron.domain.HeronTopicSource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 确定性选题评分。每个特征都保留原始值、归一化方法和来源；
 * 模型不能补热度数值，也不能覆盖这里的否决条件。
 *
 * <p>v5 起账号适配度改由真实 {@link AccountProfileSnapshot} 计算：栏目方向、
 * 历史高表现题材与负例进入适配信号，画像版本与哈希随评分冻结。没有画像时保留
 * 0.70 的中性值并明确标记 unprofiled，不冒充“已按账号校准”。
 */
@Component
public final class TopicFeatureScorer {
    public static final String VERSION = "topic-score-v5";
    /** 账号适配规则的稳定标识；规则变化时递增，并进入快照/决策的说明。 */
    public static final String ACCOUNT_FIT_METHOD = "account-profile-rules-v1";
    /** 没有画像时的中性适配值；与 v4 保持一致，避免历史样本不可比。 */
    public static final double UNPROFILED_ACCOUNT_FIT = 0.70;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> RISK_WORDS = Set.of(
        "医疗", "用药", "诊断", "投资", "股票", "基金", "理财", "未成年", "自杀", "隐私",
        "内幕", "爆料", "死亡", "事故", "疫情", "裁员", "维权", "诉讼");
    private static final Set<String> VISUAL_WORDS = Set.of(
        "数据", "对比", "排行", "榜单", "价格", "涨", "跌", "流程", "步骤", "地图", "时间线", "统计");
    private static final Set<String> NEWS_LIKE_TYPES = Set.of("HOT", "NEWS", "NEWS_EXPLAINER", "RSS");

    /** 兼容旧快照与旧调用的综合评分入口；新链路应使用 {@link #scoreForLine}。 */
    public Result score(HeronTopic topic, List<HeronTopicSource> sources, List<HeronTopicSignal> signals) {
        int sourceCount = sources == null ? 0 : sources.size();
        int fetched = sources == null ? 0 : (int) sources.stream()
            .filter(s -> "FETCHED".equals(s.getBodyStatus())).count();
        Set<String> publishers = new LinkedHashSet<>();
        int bestRank = Integer.MAX_VALUE;
        if (sources != null) {
            for (HeronTopicSource source : sources) {
                if (source.getPublisher() != null && !source.getPublisher().isBlank()) publishers.add(source.getPublisher());
                if (source.getRankNo() != null) bestRank = Math.min(bestRank, source.getRankNo());
            }
        }
        double freshness = freshnessOf(topic, sources);
        double breadth = clamp(publishers.size() / 3.0);
        double rank = bestRank == Integer.MAX_VALUE ? 0.35 : clamp(1.0 - bestRank / 50.0);
        double sourceEvidence = sourceCount == 0 ? 0 : clamp(fetched / (double) sourceCount);
        double visual = visualPotential(topic.getTitle());
        double account = 0.70;
        SignalValues observed = SignalValues.from(signals);
        // 信号是观测值，不是模型补写的热度；没有信号时退回来源结构计算的默认值。
        double evidence = Math.max(sourceEvidence, observed.value("EVIDENCE", 0));
        double heat = observed.value("HEAT", 0.35);
        double growth = observed.value("GROWTH", 0);
        double signalRisk = observed.value("RISK", 0);
        double saturation = observed.value("SATURATION", clamp(sourceCount / 12.0));
        List<String> risks = riskFlagsOf(topic.getTitle());
        double riskPenalty = risks.isEmpty() ? 0 : 0.25;

        double raw = 0.16 * freshness + 0.16 * breadth + 0.12 * rank + 0.20 * evidence
            + 0.10 * visual + 0.10 * account + 0.08 * heat + 0.08 * growth
            - 0.10 * saturation - riskPenalty - 0.20 * signalRisk;
        if (sourceCount == 0 || evidence < 0.20) raw *= 0.60;
        BigDecimal score = decimal(clamp(raw));

        String decision;
        String rejectCode = null;
        if (sourceCount == 0) {
            decision = "HOLD";
            rejectCode = "TOPIC_NO_SOURCE";
        } else if (!risks.isEmpty() || signalRisk >= 0.50) {
            decision = "HOLD";
            rejectCode = "TOPIC_RISK_REVIEW";
        } else if (evidence < 0.20) {
            decision = "HOLD";
            rejectCode = "TOPIC_EVIDENCE_GAP";
        } else if (visual >= 0.80 && score.doubleValue() >= 0.52) {
            // 高视觉潜力且达到文章门槛，才走视频；不能让低分主题因为“像视频”反而升级成本。
            decision = "VIDEO";
        } else if (score.doubleValue() >= 0.52) {
            decision = "ARTICLE";
        } else {
            decision = "HOLD";
            rejectCode = "TOPIC_LOW_SCORE";
        }

        String angle = topic.getTitle() + "：只讲可被来源证实的核心事实与影响";
        String promise = "看完能判断这件事与自己有什么关系，以及哪些说法目前还没有证据";
        ObjectNode features = JSON.createObjectNode();
        add(features, "FRESHNESS", freshness, freshness, "exp(-hours/24)", "publishedAt|firstSeenAt");
        add(features, "SOURCE_BREADTH", publishers.size(), breadth, "min(1,publishers/3)", "topic_source.publisher");
        add(features, "ORIGINAL_RANK", bestRank == Integer.MAX_VALUE ? null : bestRank, rank,
            "max(0,1-rank/50)", "topic_source.rank_no");
        add(features, "EVIDENCE_COVERAGE", sourceEvidence, evidence, "max(fetched/sourceCount,signal)", "topic_source.body_status|signal");
        add(features, "HEAT_SIGNAL", observed.raw("HEAT"), heat, "latest-normalized", "topic_signal.HEAT");
        add(features, "GROWTH_SIGNAL", observed.raw("GROWTH"), growth, "latest-normalized", "topic_signal.GROWTH");
        add(features, "VISUAL_POTENTIAL", visual, visual, "keyword-rule", "title");
        add(features, "ACCOUNT_FIT", account, account, "default-v2", "account");
        add(features, "SATURATION", sourceCount, saturation, "min(1,sources/12)|signal", "topic_source|signal");
        add(features, "RISK_PENALTY", risks.size(), riskPenalty, "0.25 if any risk flag", "title");
        add(features, "SIGNAL_RISK", observed.raw("RISK"), signalRisk, "latest-normalized", "topic_signal.RISK");

        ObjectNode explanation = JSON.createObjectNode();
        explanation.put("strategyVersion", VERSION);
        explanation.put("formula",
            "0.16*fresh+0.16*breadth+0.12*rank+0.20*evidence+0.10*visual+0.10*account+0.08*heat+0.08*growth"
                + "-0.10*saturation-risk-0.20*signalRisk");
        explanation.put("finalScore", score);
        explanation.put("decision", decision);
        if (rejectCode != null) explanation.put("rejectCode", rejectCode);
        if (!risks.isEmpty()) {
            ArrayNode riskNode = explanation.putArray("riskFlags");
            risks.forEach(riskNode::add);
        }
        explanation.set("features", features);
        return new Result(score, decision, rejectCode, angle, promise, decimal(visual), risks, features, explanation);
    }

    /**
     * 按产品线评分：先过硬门，再算适配分。
     *
     * @param line    {@code ARTICLE} 或 {@code VIDEO}
     * @param topic   主题根对象
     * @param sources 主题来源条目
     * @param signals 主题信号观测
     */
    public LineResult scoreForLine(String line, HeronTopic topic, List<HeronTopicSource> sources,
                                   List<HeronTopicSignal> signals) {
        return scoreForLine(line, topic, sources, signals, null);
    }

    /**
     * 按产品线与账号评分。同一话题在不同账号上应得到不同适配度：
     * 画像栏目/高表现题材命中加分，负例命中扣分；没有画像时明确记 unprofiled。
     */
    public LineResult scoreForLine(String line, HeronTopic topic, List<HeronTopicSource> sources,
                                   List<HeronTopicSignal> signals, AccountProfileSnapshot profile) {
        String normalizedLine = line == null ? "ARTICLE" : line.strip().toUpperCase(Locale.ROOT);
        AccountFit accountFit = accountFit(profile, topic);
        Context ctx = Context.extract(topic, sources, signals, accountFit);

        String rejectCode = null;
        boolean gatePassed;
        if (ctx.sourceCount() == 0) {
            gatePassed = false;
            rejectCode = "TOPIC_NO_SOURCE";
        } else if ("VIDEO".equals(normalizedLine)) {
            if (ctx.visual() < 0.60) {
                gatePassed = false;
                rejectCode = "TOPIC_VIDEO_NO_VISUAL";
            } else if (ctx.evidenceCoverage() < 0.20) {
                gatePassed = false;
                rejectCode = "TOPIC_VIDEO_NO_EVIDENCE";
            } else {
                gatePassed = true;
            }
        } else {
            if (ctx.fetched() < 1) {
                gatePassed = false;
                rejectCode = "TOPIC_ARTICLE_NO_BODY";
            } else {
                gatePassed = true;
            }
        }

        Scored scored = scoreLine(normalizedLine, ctx);
        boolean eligible = gatePassed && scored.score().doubleValue() >= 0.52;
        if (gatePassed && !eligible) rejectCode = "TOPIC_LINE_LOW_SCORE";

        ObjectNode features = featuresForLine(normalizedLine, ctx, scored);
        ObjectNode explanation = JSON.createObjectNode();
        explanation.put("scorerVersion", VERSION);
        explanation.put("line", normalizedLine);
        explanation.put("routeKey", routeKey(normalizedLine, ctx.sourceType()));
        explanation.put("sourceType", ctx.sourceType());
        explanation.put("accountProfileVersion", accountFit.profileVersion());
        explanation.put("accountProfileHash", accountFit.profileHash());
        explanation.put("accountFitMethod", accountFit.method());
        ObjectNode fit = explanation.putObject("accountFit");
        fit.put("score", accountFit.score());
        fit.put("method", accountFit.method());
        fit.put("profileVersion", accountFit.profileVersion());
        fit.put("profileHash", accountFit.profileHash());
        ArrayNode matched = fit.putArray("matched");
        accountFit.matched().forEach(matched::add);
        ArrayNode conflicts = fit.putArray("conflicts");
        accountFit.conflicts().forEach(conflicts::add);
        explanation.put("finalScore", scored.score());
        explanation.put("gatePassed", gatePassed);
        explanation.put("eligible", eligible);
        explanation.put("rejectCode", Objects.toString(rejectCode, ""));
        explanation.put("confidence", decimal(scored.confidence()));
        ArrayNode na = explanation.putArray("notApplicable");
        ctx.notApplicable().forEach(item -> {
            ObjectNode node = na.addObject();
            node.put("dimension", item.dimension());
            node.put("reason", item.reason());
        });
        explanation.set("features", features);
        ArrayNode signalRefs = explanation.putArray("signals");
        if (signals != null) {
            signals.stream().filter(s -> s.getSignalType() != null).forEach(s -> signalRefs.addObject()
                .put("id", Objects.toString(s.getId(), "")).put("type", s.getSignalType())
                .put("observedAt", Objects.toString(s.getObservedAt(), "")));
        }
        ArrayNode sourceRefs = explanation.putArray("sources");
        if (sources != null) {
            sources.forEach(s -> sourceRefs.addObject()
                .put("sourceType", Objects.toString(s.getSourceType(), ""))
                .put("sourceItemId", Objects.toString(s.getSourceItemId(), ""))
                .put("publisher", Objects.toString(s.getPublisher(), ""))
                .put("bodyStatus", Objects.toString(s.getBodyStatus(), "")));
        }

        String angle = "VIDEO".equals(normalizedLine)
            ? topic.getTitle() + "：用可视化证据讲清一个可执行母题"
            : topic.getTitle() + "：只讲可被来源证实的核心事实与影响";
        String promise = "VIDEO".equals(normalizedLine)
            ? "看完能复述一个可演示的变化，并知道证据来自哪里"
            : "看完能判断这件事与自己有什么关系，以及哪些说法目前还没有证据";
        return new LineResult(normalizedLine, scored.score(), gatePassed, rejectCode, eligible,
            features, explanation, decimal(ctx.visual()), ctx.riskFlags(), angle, promise,
            ctx.sourceType(), accountFit.profileVersion());
    }

    /**
     * 账号适配度：可解释的规则分，不做“历史爆款=未来爆款”的推断。
     *
     * <p>栏目方向命中 +0.18/项（最多 0.30），高表现题材命中 +0.10/项（最多 0.15），
     * 负例命中 -0.30/项；基础分 0.55。只作为 15% 权重信号使用，不单独决定选题去留。
     */
    public static AccountFit accountFit(AccountProfileSnapshot profile, HeronTopic topic) {
        if (profile == null) {
            return new AccountFit(UNPROFILED_ACCOUNT_FIT, "unprofiled", "unprofiled", "",
                List.of(), List.of());
        }
        String text = ((topic == null ? "" : nullToEmpty(topic.getTitle())) + " "
            + (topic == null ? "" : nullToEmpty(topic.getCategory()))).toLowerCase(Locale.ROOT);
        List<String> matched = new ArrayList<>();
        List<String> conflicts = new ArrayList<>();
        double score = 0.55;

        int topicHits = 0;
        for (String topicTag : profile.topics()) {
            if (topicTag != null && !topicTag.isBlank() && text.contains(topicTag.toLowerCase(Locale.ROOT))) {
                topicHits++;
                matched.add("topic:" + topicTag);
            }
        }
        score += Math.min(0.30, 0.18 * topicHits);
        // 栏目全不匹配是弱负信号，不是硬拒；题材跨界仍可凭证据与新鲜度过线。
        if (!profile.topics().isEmpty() && topicHits == 0) score -= 0.10;

        int patternHits = 0;
        for (String pattern : profile.successfulPatterns()) {
            if (pattern != null && !pattern.isBlank() && text.contains(pattern.toLowerCase(Locale.ROOT))) {
                patternHits++;
                matched.add("pattern:" + pattern);
            }
        }
        score += Math.min(0.15, 0.10 * patternHits);

        for (String negative : profile.negativeExamples()) {
            if (negative != null && !negative.isBlank() && text.contains(negative.toLowerCase(Locale.ROOT))) {
                conflicts.add(negative);
            }
        }
        score -= 0.30 * conflicts.size();

        return new AccountFit(clamp(score), ACCOUNT_FIT_METHOD, value(profile.version()),
            value(profile.contentHash()), List.copyOf(matched), List.copyOf(conflicts));
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    /** 产品线 ↔ routeKey 映射；未知来源类型返回 null，由决策层明确拒绝。 */
    public static String routeKey(String line, String sourceType) {
        if ("ARTICLE".equals(line)) return "article_v3:article";
        String type = sourceType == null ? "" : sourceType.strip().toUpperCase(Locale.ROOT);
        String segment = switch (type) {
            case "HOT", "NEWS", "NEWS_EXPLAINER", "RSS" -> "news";
            case "DATA", "DATASET", "DATA_BOARD" -> "dataset";
            case "TREND" -> "trend";
            case "KNOWLEDGE", "KNOWLEDGE_PACK" -> "knowledge_pack";
            default -> null;
        };
        return segment == null ? null : "vibe_video:" + segment;
    }

    // ---------- 分线评分内部 ----------

    private Scored scoreLine(String line, Context ctx) {
        // 维度 → 权重；N/A 维度不参与加权，权重按剩余适用维度归一。
        List<DimensionWeight> weights = "VIDEO".equals(line)
            ? List.of(
                new DimensionWeight("EVIDENCE_COVERAGE", 0.20, ctx.evidenceCoverage()),
                new DimensionWeight("VISUAL_POTENTIAL", 0.25, ctx.visual()),
                new DimensionWeight("HOOK_POTENTIAL", 0.15, hook(ctx.visual())),
                new DimensionWeight("MOTIF_EXECUTABLE", 0.15, motif(ctx.evidenceCoverage(), ctx.visual())),
                new DimensionWeight("DURATION_FIT", 0.10, durationFit(ctx.evidenceCoverage())),
                new DimensionWeight("FRESHNESS", 0.10, ctx.freshness()),
                new DimensionWeight("HEAT_SIGNAL", 0.05, ctx.heat().normalizedOrNull()),
                new DimensionWeight("GROWTH_SIGNAL", 0.05, ctx.growth().normalizedOrNull()))
            : List.of(
                new DimensionWeight("EVIDENCE_COVERAGE", 0.30, ctx.evidenceCoverage()),
                new DimensionWeight("SOURCE_BREADTH", 0.15, ctx.breadth()),
                new DimensionWeight("FRESHNESS", 0.20, ctx.freshness()),
                new DimensionWeight("ACCOUNT_FIT", 0.15, ctx.accountFit().score()),
                new DimensionWeight("HEAT_SIGNAL", 0.10, ctx.heat().normalizedOrNull()),
                new DimensionWeight("GROWTH_SIGNAL", 0.10, ctx.growth().normalizedOrNull()));

        double weighted = 0;
        double weightSum = 0;
        for (DimensionWeight w : weights) {
            if (w.value() == null) continue;
            weighted += w.weight() * w.value();
            weightSum += w.weight();
        }
        double base = weightSum == 0 ? 0 : weighted / weightSum;
        double penalty = 0.10 * ctx.saturation()
            + (ctx.riskFlags().isEmpty() ? 0 : 0.25)
            + 0.20 * ctx.signalRisk();
        double raw = base - penalty;
        int naCount = ctx.notApplicable().size();
        double confidence = Math.max(0.20, 1.0 - 0.15 * naCount);
        return new Scored(decimal(clamp(raw)), confidence);
    }

    private ObjectNode featuresForLine(String line, Context ctx, Scored scored) {
        ObjectNode features = JSON.createObjectNode();
        putDimension(features, "FRESHNESS", ctx.freshness(), "exp(-hours/24)", "publishedAt|firstSeenAt");
        putDimension(features, "SOURCE_BREADTH", ctx.breadth(), "min(1,publishers/3)", "topic_source.publisher");
        putDimension(features, "EVIDENCE_COVERAGE", ctx.evidenceCoverage(), "fetched/sourceCount|signal", "topic_source.body_status");
        putSignalDimension(features, "HEAT_SIGNAL", ctx.heat(), "latest-normalized", "topic_signal.HEAT");
        putSignalDimension(features, "GROWTH_SIGNAL", ctx.growth(), "latest-normalized", "topic_signal.GROWTH");
        putSignalDimension(features, "ORIGINAL_RANK", ctx.rank(), "max(0,1-rank/50)", "topic_source.rank_no");
        putDimension(features, "VISUAL_POTENTIAL", ctx.visual(), "keyword-rule", "title");
        if ("VIDEO".equals(line)) {
            putDimension(features, "HOOK_POTENTIAL", hook(ctx.visual()), "visual-keyword→hook", "title");
            putDimension(features, "MOTIF_EXECUTABLE", motif(ctx.evidenceCoverage(), ctx.visual()),
                "0.5*evidence+0.5*visual", "evidence|title");
            putDimension(features, "DURATION_FIT", durationFit(ctx.evidenceCoverage()),
                "0.5+0.5*evidence", "evidence");
        } else {
            ObjectNode account = features.putObject("ACCOUNT_FIT");
            account.put("status", "APPLICABLE");
            account.put("normalized", decimal(ctx.accountFit().score()));
            account.put("method", ctx.accountFit().method());
            account.put("source", "account_profile.topics|successful_patterns|negative_examples");
            account.put("profileVersion", ctx.accountFit().profileVersion());
            account.put("profileHash", ctx.accountFit().profileHash());
        }
        putDimension(features, "SATURATION", ctx.saturation(), "min(1,sources/12)|signal", "topic_source|signal");
        return features;
    }

    private static void putDimension(ObjectNode features, String key, double normalized, String method, String source) {
        ObjectNode item = features.putObject(key);
        item.put("status", "APPLICABLE");
        item.put("normalized", decimal(normalized));
        item.put("method", method);
        item.put("source", source);
    }

    private static void putSignalDimension(ObjectNode features, String key, SignalState state,
                                           String method, String source) {
        ObjectNode item = features.putObject(key);
        if (state.applicable()) {
            item.put("status", "APPLICABLE");
            if (state.raw() == null) item.putNull("raw"); else item.put("raw", state.raw().doubleValue());
            item.put("normalized", decimal(state.normalized()));
        } else {
            // 不适用：不写 0 分，也不补默认热度；置信度在汇总处下调并记录原因。
            item.put("status", "NOT_APPLICABLE");
            item.putNull("normalized");
            item.put("reason", state.reason());
        }
        item.put("method", method);
        item.put("source", source);
    }

    private static double hook(double visual) {
        return visual >= 0.82 ? 0.80 : 0.45;
    }

    private static double motif(double evidence, double visual) {
        return clamp(0.5 * evidence + 0.5 * visual);
    }

    private static double durationFit(double evidence) {
        return clamp(0.5 + 0.5 * evidence);
    }

    /** 每类信号只取最近一条；同观测时刻按 ID 倒序，保证重放结果一致。 */
    private record SignalValues(java.util.Map<String, BigDecimal> normalized,
                                java.util.Map<String, BigDecimal> rawValues) {
        static SignalValues from(List<HeronTopicSignal> signals) {
            java.util.Map<String, BigDecimal> normalized = new java.util.LinkedHashMap<>();
            java.util.Map<String, BigDecimal> raw = new java.util.LinkedHashMap<>();
            if (signals != null) {
                for (HeronTopicSignal signal : signals) {
                    if (signal.getSignalType() == null || normalized.containsKey(signal.getSignalType())) continue;
                    normalized.put(signal.getSignalType(), signal.getNormalizedValue());
                    raw.put(signal.getSignalType(), signal.getRawValue());
                }
            }
            return new SignalValues(normalized, raw);
        }

        double value(String type, double fallback) {
            BigDecimal value = normalized.get(type);
            return value == null ? fallback : clamp(value.doubleValue());
        }

        Number raw(String type) {
            return rawValues.get(type);
        }
    }

    private record SignalState(BigDecimal raw, Double normalized, boolean applicable, String reason) {
        static SignalState absent(String dimension, String reason) {
            return new SignalState(null, null, false, reason);
        }

        static SignalState present(BigDecimal raw, BigDecimal normalized) {
            double value = normalized == null ? 0 : clamp(normalized.doubleValue());
            return new SignalState(raw, value, true, null);
        }

        Double normalizedOrNull() {
            return applicable ? normalized : null;
        }
    }

    private record DimensionWeight(String dimension, double weight, Double value) {
    }

    private record Scored(BigDecimal score, double confidence) {
    }

    private record Context(int sourceCount, int fetched, double breadth, double freshness,
                           double evidenceCoverage, SignalState heat, SignalState growth, SignalState rank,
                           double visual, AccountFit accountFit, double saturation, double signalRisk,
                           List<String> riskFlags, String sourceType, List<NotApplicable> notApplicable) {

        static Context extract(HeronTopic topic, List<HeronTopicSource> sources, List<HeronTopicSignal> signals,
                              AccountFit accountFit) {
            int sourceCount = sources == null ? 0 : sources.size();
            int fetched = sources == null ? 0 : (int) sources.stream()
                .filter(s -> "FETCHED".equals(s.getBodyStatus())).count();
            Set<String> publishers = new LinkedHashSet<>();
            int bestRank = Integer.MAX_VALUE;
            String sourceType = null;
            if (sources != null) {
                for (HeronTopicSource source : sources) {
                    if (source.getPublisher() != null && !source.getPublisher().isBlank()) publishers.add(source.getPublisher());
                    if (source.getRankNo() != null) bestRank = Math.min(bestRank, source.getRankNo());
                    if (sourceType == null && source.getSourceType() != null && !source.getSourceType().isBlank()) {
                        sourceType = source.getSourceType().strip().toUpperCase(Locale.ROOT);
                    }
                }
            }
            SignalValues observed = SignalValues.from(signals);
            double sourceEvidence = sourceCount == 0 ? 0 : clamp(fetched / (double) sourceCount);
            double evidenceCoverage = Math.max(sourceEvidence, observed.value("EVIDENCE", 0));
            double freshness = freshnessOf(topic, sources);
            double breadth = clamp(publishers.size() / 3.0);
            double visual = visualPotential(topic.getTitle());
            double saturation = observed.value("SATURATION", clamp(sourceCount / 12.0));
            double signalRisk = observed.value("RISK", 0);
            List<String> risks = riskFlagsOf(topic.getTitle());

            boolean newsLike = sourceType == null || NEWS_LIKE_TYPES.contains(sourceType);
            List<NotApplicable> na = new ArrayList<>();
            SignalState heat = signalState(observed, "HEAT", na, "HEAT_SIGNAL",
                "无 HEAT 观测：该来源类型不产生热度，不以 0 或默认热度冒充");
            SignalState growth = signalState(observed, "GROWTH", na, "GROWTH_SIGNAL",
                "无 GROWTH 观测：该来源类型不产生速度信号，不补增长率");
            SignalState rank;
            if (!newsLike || bestRank == Integer.MAX_VALUE) {
                rank = SignalState.absent("ORIGINAL_RANK",
                    newsLike ? "无榜序观测" : "非新闻来源不参与榜序比较，不补默认榜序");
                na.add(new NotApplicable("ORIGINAL_RANK", rank.reason()));
            } else {
                rank = SignalState.present(BigDecimal.valueOf(bestRank),
                    BigDecimal.valueOf(clamp(1.0 - bestRank / 50.0)));
            }
            return new Context(sourceCount, fetched, breadth, freshness, evidenceCoverage, heat, growth, rank,
                visual, accountFit, saturation, signalRisk, risks, sourceType == null ? "UNKNOWN" : sourceType, na);
        }

        private static SignalState signalState(SignalValues observed, String type, List<NotApplicable> na,
                                               String dimension, String absentReason) {
            BigDecimal normalized = observed.normalized.get(type);
            if (normalized == null) {
                SignalState state = SignalState.absent(dimension, absentReason);
                na.add(new NotApplicable(dimension, absentReason));
                return state;
            }
            return SignalState.present(observed.rawValues.get(type), normalized);
        }
    }

    private record NotApplicable(String dimension, String reason) {
    }

    /** 新鲜度按事件时间：publishedAt → firstSeenAt；lastSeenAt 只表示最近观察，不冒充事件仍然新鲜。 */
    private static double freshnessOf(HeronTopic topic, List<HeronTopicSource> sources) {
        LocalDateTime eventAt = sources == null ? null : sources.stream()
            .map(HeronTopicSource::getPublishedAt).filter(java.util.Objects::nonNull)
            .max(LocalDateTime::compareTo).orElse(null);
        if (eventAt == null) eventAt = topic.getFirstSeenAt();
        if (eventAt == null) return 0;
        double hours = Duration.between(eventAt, LocalDateTime.now(ZoneOffset.UTC)).toMinutes() / 60.0;
        if (hours < 0) hours = 0;
        return clamp(Math.exp(-hours / 24.0));
    }

    private static double visualPotential(String title) {
        if (title == null) return 0.35;
        String text = title.toLowerCase(Locale.ROOT);
        return VISUAL_WORDS.stream().anyMatch(text::contains) ? 0.82 : 0.45;
    }

    private static List<String> riskFlagsOf(String title) {
        if (title == null) return List.of();
        List<String> flags = new ArrayList<>();
        for (String word : RISK_WORDS) if (title.contains(word)) flags.add(word);
        return List.copyOf(flags);
    }

    private static void add(ObjectNode features, String key, Number raw, double normalized, String method, String source) {
        ObjectNode item = features.putObject(key);
        if (raw == null) item.putNull("raw"); else item.put("raw", raw.doubleValue());
        item.put("normalized", decimal(normalized));
        item.put("method", method);
        item.put("source", source);
    }

    private static BigDecimal decimal(double value) {
        return BigDecimal.valueOf(clamp(value)).setScale(6, RoundingMode.HALF_UP);
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(1, value));
    }

    public record Result(BigDecimal score, String decision, String rejectCode, String angle,
                         String readerPromise, BigDecimal visualPotential, List<String> riskFlags,
                         ObjectNode features, ObjectNode explanation) {
    }

    /**
     * 账号适配结果。{@code profileVersion/profileHash} 在评分时冻结，后续画像改版不回改解释。
     */
    public record AccountFit(double score, String method, String profileVersion, String profileHash,
                             List<String> matched, List<String> conflicts) {
    }

    /** 单条候选在某一条产品线上的评分结果。 */
    public record LineResult(String line, BigDecimal score, boolean gatePassed, String rejectCode,
                             boolean eligible, ObjectNode features, ObjectNode explanation,
                             BigDecimal visualPotential, List<String> riskFlags, String angle,
                             String readerPromise, String sourceType, String accountProfileVersion) {
    }
}
