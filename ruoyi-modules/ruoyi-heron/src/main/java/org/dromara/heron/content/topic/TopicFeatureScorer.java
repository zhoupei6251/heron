package org.dromara.heron.content.topic;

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
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 确定性选题评分。每个特征都保留原始值、归一化方法和来源；
 * 模型不能补热度数值，也不能覆盖这里的否决条件。
 */
@Component
public final class TopicFeatureScorer {
    public static final String VERSION = "topic-score-v2";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> RISK_WORDS = Set.of(
        "医疗", "用药", "诊断", "投资", "股票", "基金", "理财", "未成年", "自杀", "隐私",
        "内幕", "爆料", "死亡", "事故", "疫情", "裁员", "维权", "诉讼");
    private static final Set<String> VISUAL_WORDS = Set.of(
        "数据", "对比", "排行", "榜单", "价格", "涨", "跌", "流程", "步骤", "地图", "时间线", "统计");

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
        double freshness = freshness(topic.getLastSeenAt());
        double breadth = clamp(publishers.size() / 3.0);
        double rank = bestRank == Integer.MAX_VALUE ? 0.35 : clamp(1.0 - bestRank / 50.0);
        double evidence = sourceCount == 0 ? 0 : clamp(fetched / (double) sourceCount);
        double visual = visualPotential(topic.getTitle());
        double account = 0.70;
        double saturation = clamp(sourceCount / 12.0);
        List<String> risks = riskFlags(topic.getTitle());
        double riskPenalty = risks.isEmpty() ? 0 : 0.25;

        double raw = 0.18 * freshness + 0.18 * breadth + 0.14 * rank + 0.25 * evidence
            + 0.12 * visual + 0.13 * account - 0.10 * saturation - riskPenalty;
        if (sourceCount == 0 || evidence < 0.20) raw *= 0.60;
        BigDecimal score = decimal(clamp(raw));

        String decision;
        String rejectCode = null;
        if (sourceCount == 0) {
            decision = "HOLD";
            rejectCode = "TOPIC_NO_SOURCE";
        } else if (!risks.isEmpty()) {
            decision = "HOLD";
            rejectCode = "TOPIC_RISK_REVIEW";
        } else if (evidence < 0.20) {
            decision = "HOLD";
            rejectCode = "TOPIC_EVIDENCE_GAP";
        } else if (visual >= 0.80 && score.doubleValue() < 0.62) {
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
        add(features, "FRESHNESS", freshness, freshness, "exp(-hours/24)", "lastSeenAt");
        add(features, "SOURCE_BREADTH", publishers.size(), breadth, "min(1,publishers/3)", "topic_source.publisher");
        add(features, "ORIGINAL_RANK", bestRank == Integer.MAX_VALUE ? null : bestRank, rank,
            "max(0,1-rank/50)", "topic_source.rank_no");
        add(features, "EVIDENCE_COVERAGE", evidence, evidence, "fetched/sourceCount", "topic_source.body_status");
        add(features, "VISUAL_POTENTIAL", visual, visual, "keyword-rule", "title");
        add(features, "ACCOUNT_FIT", account, account, "default-v2", "account");
        add(features, "SATURATION", saturation, saturation, "min(1,sources/12)", "topic_source");
        add(features, "RISK_PENALTY", risks.size(), riskPenalty, "0.25 if any risk flag", "title");

        ObjectNode explanation = JSON.createObjectNode();
        explanation.put("strategyVersion", VERSION);
        explanation.put("formula", "0.18*fresh+0.18*breadth+0.14*rank+0.25*evidence+0.12*visual+0.13*account-0.10*saturation-risk");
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

    private static double freshness(LocalDateTime lastSeenAt) {
        if (lastSeenAt == null) return 0;
        double hours = Duration.between(lastSeenAt, LocalDateTime.now(ZoneOffset.UTC)).toMinutes() / 60.0;
        if (hours < 0) hours = 0;
        return clamp(Math.exp(-hours / 24.0));
    }

    private static double visualPotential(String title) {
        if (title == null) return 0.35;
        String text = title.toLowerCase(Locale.ROOT);
        return VISUAL_WORDS.stream().anyMatch(text::contains) ? 0.82 : 0.45;
    }

    private static List<String> riskFlags(String title) {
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
}
