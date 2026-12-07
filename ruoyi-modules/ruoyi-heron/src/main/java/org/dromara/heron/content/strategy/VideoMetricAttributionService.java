package org.dromara.heron.content.strategy;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronVideoProject;
import org.dromara.heron.domain.HeronVideoVersion;
import org.dromara.heron.persistence.mapper.HeronTopicDecisionMapper;
import org.dromara.heron.persistence.mapper.HeronVideoProjectMapper;
import org.dromara.heron.persistence.mapper.HeronVideoVersionMapper;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 视频指标回溯：Version → Project → TopicDecision。
 *
 * <p>账号、角度、路由键从项目与决策回查；Hook 类型从生产期落下的 contentProfile 读；
 * 节奏密度由镜头数与时长推算；首尾回指从脚本报文收集；封面变体取版本封面或产物清单里的
 * contact_sheet。任何一环断链都把对应字段标 {@link StrategyDimensions#MISSING}，
 * 不抛错、不猜测、不复制一套孤立指标账。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VideoMetricAttributionService {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronVideoVersionMapper versions;
    private final HeronVideoProjectMapper projects;
    private final HeronTopicDecisionMapper decisions;

    /**
     * 一条视频版本的归因身份。断链字段为 {@link StrategyDimensions#MISSING}。
     *
     * @param decisionPresent 是否能回溯到 TopicDecision；false 时账号/角度/路由键均不可信
     */
    public record Attribution(Long versionId, String accountId, String angleHash, String routeKey,
                              String hookType, String beatDensity, String loopBack, String coverVariant,
                              boolean decisionPresent) {
    }

    /** 按版本 id 回溯；版本不存在时全部字段标 missing，不抛错。 */
    public Attribution attribute(long versionId) {
        HeronVideoVersion version = versions.selectById(versionId);
        if (version == null) {
            log.warn("视频归因：版本 {} 不存在，身份字段按 missing 处理", versionId);
            return new Attribution(versionId, StrategyDimensions.MISSING, StrategyDimensions.MISSING,
                StrategyDimensions.MISSING, StrategyDimensions.MISSING, StrategyDimensions.MISSING,
                StrategyDimensions.MISSING, StrategyDimensions.MISSING, false);
        }
        HeronVideoProject project = version.getProjectId() == null ? null : projects.selectById(version.getProjectId());
        HeronTopicDecision decision = project != null && project.getTopicDecisionId() != null
            ? decisions.selectById(project.getTopicDecisionId()) : null;

        String accountId = decision != null && decision.getAccountId() != null ? decision.getAccountId()
            : project != null ? project.getAccountId() : null;
        String angleHash = decision != null && decision.getAngleHash() != null ? decision.getAngleHash()
            : project != null ? project.getAngleHash() : null;
        String routeKey = decision == null ? null : decision.getRouteKey();

        JsonNode profile = readTree(version.getContentProfile());
        String hookType = text(profile, "hookType");
        String beatDensity = beatDensity(profile, version.getDurationMs());
        String loopBack = loopBack(readTree(version.getScript()));
        String coverVariant = coverVariant(version);

        return new Attribution(versionId, StrategyDimensions.orMissing(accountId),
            StrategyDimensions.orMissing(angleHash), StrategyDimensions.orMissing(routeKey),
            StrategyDimensions.orMissing(hookType), StrategyDimensions.orMissing(beatDensity),
            StrategyDimensions.orMissing(loopBack), StrategyDimensions.orMissing(coverVariant),
            decision != null);
    }

    /** 节奏密度：镜头数 / 成片秒数；镜头数或时长缺失记 missing，不补默认值。 */
    private static String beatDensity(JsonNode profile, Long durationMs) {
        Integer shotCount = profile.path("shotCount").isIntegralNumber() ? profile.path("shotCount").asInt() : null;
        if (shotCount == null || durationMs == null || durationMs <= 0) {
            return null;
        }
        double seconds = durationMs / 1000.0;
        if (seconds <= 0) {
            return null;
        }
        return String.format(java.util.Locale.ROOT, "%.2f", shotCount / seconds);
    }

    /** 递归收集脚本报文中所有非空 loopBack；去重后按出现顺序拼接。 */
    private static String loopBack(JsonNode script) {
        Set<String> values = new LinkedHashSet<>();
        collectLoopBack(script, values);
        return values.isEmpty() ? null : String.join(",", values);
    }

    private static void collectLoopBack(JsonNode node, Set<String> out) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            JsonNode loopBack = node.get("loopBack");
            if (loopBack != null && loopBack.isTextual() && !loopBack.asString().isBlank()) {
                out.add(loopBack.asString().strip());
            }
            node.forEach(child -> collectLoopBack(child, out));
        } else if (node.isArray()) {
            node.forEach(child -> collectLoopBack(child, out));
        }
    }

    /** 封面变体：优先版本封面地址；其次产物清单里的 contact_sheet 指纹前缀；都没有记 missing。 */
    private static String coverVariant(HeronVideoVersion version) {
        if (version.getCoverUrl() != null && !version.getCoverUrl().isBlank()) {
            return version.getCoverUrl().strip();
        }
        JsonNode manifest = readTree(version.getArtifactManifest());
        if (manifest.isArray()) {
            for (JsonNode artifact : manifest) {
                if ("contact_sheet".equals(artifact.path("artifactId").asString(""))) {
                    String sha = artifact.path("sha256").asString("");
                    if (!sha.isBlank()) {
                        return "contact_sheet:" + (sha.length() > 12 ? sha.substring(0, 12) : sha);
                    }
                }
            }
        }
        return null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isTextual() && !value.asString().isBlank() ? value.asString().strip() : null;
    }

    private static JsonNode readTree(String json) {
        if (json == null || json.isBlank()) {
            return JSON.createObjectNode();
        }
        try {
            JsonNode node = JSON.readTree(json);
            return node == null ? JSON.createObjectNode() : node;
        } catch (RuntimeException e) {
            log.warn("视频归因读不懂报文，属性按 missing 处理: {}", e.getMessage());
            return JSON.createObjectNode();
        }
    }
}
