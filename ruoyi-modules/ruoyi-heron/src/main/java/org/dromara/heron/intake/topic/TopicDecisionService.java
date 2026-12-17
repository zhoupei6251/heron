package org.dromara.heron.intake.topic;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.intake.profile.AccountProfileService;
import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronTopicSnapshot;
import org.dromara.heron.domain.HeronTopicSnapshotItem;
import org.dromara.heron.persistence.mapper.HeronTopicDecisionMapper;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSnapshotItemMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSnapshotMapper;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

/**
 * 从冻结快照生成按产品线/账号/角度区分的 Decision。
 *
 * <p>决策只插入不改写；同一唯一键重复请求返回原决策，避免页面重试产生第二份许可。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TopicDecisionService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HeronTopicSnapshotMapper snapshots;
    private final HeronTopicSnapshotItemMapper items;
    private final HeronTopicDecisionMapper decisions;

    @Autowired(required = false)
    private RunMetrics metrics;
    /** 决策时读取主题与账号画像；单测不注入时退回“未画像”的中性适配值。 */
    @Autowired(required = false)
    private HeronTopicMapper topics;
    @Autowired(required = false)
    private AccountProfileService accountProfiles;

    @Transactional(rollbackFor = Exception.class)
    public HeronTopicDecision decide(long snapshotId, long itemId, String line, String accountId,
                                     String angle, long actor) {
        HeronTopicSnapshot snapshot = snapshots.selectById(snapshotId);
        if (snapshot == null) throw new HeronBusinessException(404, "topic_snapshot_not_found", "选题快照不存在");
        HeronTopicSnapshotItem item = items.selectById(itemId);
        if (item == null || !Objects.equals(item.getSnapshotId(), snapshotId)) {
            throw new HeronBusinessException(404, "topic_snapshot_item_not_found", "快照中没有该主题项");
        }
        String normalizedLine = line == null ? "ARTICLE" : line.strip().toUpperCase();
        if (!List.of("ARTICLE", "VIDEO").contains(normalizedLine)) {
            throw new HeronBusinessException(400, "topic_decision_line", "产品线必须是 ARTICLE/VIDEO");
        }
        if (accountId == null || !accountId.matches("[a-z][a-z0-9-]{0,63}")) {
            throw new HeronBusinessException(400, "topic_decision_account", "账号别名不合法");
        }
        String resolvedAngle = angle == null || angle.isBlank() ? item.getAngle() : angle.strip();
        if (resolvedAngle == null || resolvedAngle.isBlank()) {
            throw new HeronBusinessException(400, "topic_decision_angle", "决策必须给出角度");
        }
        // 账号适配在决策时按该账号的真实画像计算；同一话题在不同账号上可以有不同结论。
        AccountProfileSnapshot accountProfile = resolveProfile(accountId);
        HeronTopic accountTopic = topics == null ? null : topics.selectById(item.getTopicId());
        TopicFeatureScorer.AccountFit accountFit = TopicFeatureScorer.accountFit(accountProfile, accountTopic);

        // 自洽校验：产品线硬门、来源类型 ↔ routeKey、账号画像版本都必须与冻结快照一致；
        // 不能只改一行 line 就把被另一条线硬门否决的主题放行。
        ObjectNode explanation = parseExplanation(item.getScoreExplanation());
        ObjectNode lines = explanation.has("lines") && explanation.get("lines").isObject()
            ? (ObjectNode) explanation.get("lines") : null;
        String sourceType = explanation.path("sourceType").asText(null);
        String accountProfileVersion = explanation.path("accountProfileVersion").asText(null);
        String accountProfileHash = explanation.path("accountProfileHash").asText(null);
        if (accountProfileVersion != null && !accountProfileVersion.isBlank()
            && !accountProfileVersion.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,31}")) {
            throw new HeronBusinessException(400, "topic_decision_profile_version", "账号画像版本号不合法");
        }
        if (lines != null) {
            tools.jackson.databind.JsonNode lineResult = lines.get(normalizedLine);
            if (lineResult == null || !lineResult.isObject()) {
                throw new HeronBusinessException(400, "topic_decision_line_unknown", "快照项没有该产品线的评分结果");
            }
            if (!lineResult.path("gatePassed").asBoolean(false)) {
                String gateReject = lineResult.path("rejectCode").asText("");
                throw new HeronBusinessException(409, "topic_decision_line_gate_failed",
                    "该主题未通过 " + normalizedLine + " 线硬门：" + gateReject);
            }
        }
        String routeKey = TopicFeatureScorer.routeKey(normalizedLine, sourceType);
        // 产品线 ↔ routeKey 必须自洽：图文线固定 article_line:article；视频线必须能落到 vibe_video: 段。
        // 旧格式快照没有 lines 块与 sourceType 记录：保留既有路径，不新增阻断；新格式才做强校验。
        if ("ARTICLE".equals(normalizedLine) && !"article_line:article".equals(routeKey)) {
            throw new HeronBusinessException(400, "topic_decision_route_mismatch", "图文产品线路由键不合法");
        }
        if (lines != null && "VIDEO".equals(normalizedLine) && routeKey == null) {
            throw new HeronBusinessException(400, "topic_decision_route_mismatch",
                "来源类型与视频产品线不匹配：" + Objects.toString(sourceType, "UNKNOWN"));
        }
        if ("VIDEO".equals(normalizedLine) && routeKey != null && !routeKey.startsWith("vibe_video:")) {
            throw new HeronBusinessException(400, "topic_decision_route_mismatch", "视频产品线路由键不合法");
        }

        String angleHash = TopicNormalizer.angleHash(resolvedAngle);
        HeronTopicDecision existing = decisions.selectOne(QueryBuilder.lambda(HeronTopicDecision.class)
            .eq(HeronTopicDecision::getSnapshotItemId, itemId)
            .eq(HeronTopicDecision::getLine, normalizedLine)
            .eq(HeronTopicDecision::getAccountId, accountId)
            .eq(HeronTopicDecision::getAngleHash, angleHash).build());
        if (existing != null) return existing;

        String status = decisionFor(item.getDecision(), normalizedLine, item.getRejectCode());
        // 适配度极低时只把本账号的决策降为 HOLD，不否决主题本身，也不影响其他账号。
        if ("ELIGIBLE".equals(status) && accountFit.score() < 0.30) status = "HOLD";
        if (accountFit.profileHash() != null && !accountFit.profileHash().isBlank()) {
            accountProfileVersion = accountFit.profileVersion();
            accountProfileHash = accountFit.profileHash();
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronTopicDecision decision = new HeronTopicDecision();
        decision.setId(IdUtil.getSnowflakeNextId());
        decision.setSnapshotId(snapshotId);
        decision.setSnapshotItemId(itemId);
        decision.setTopicId(item.getTopicId());
        decision.setLine(normalizedLine);
        decision.setAccountId(accountId);
        decision.setAngle(resolvedAngle);
        decision.setAngleHash(angleHash);
        decision.setScore(item.getScore());
        decision.setDecision(status);
        decision.setReaderPromise(item.getReaderPromise());
        decision.setRiskFlags(item.getRiskFlags());
        decision.setRouteKey(routeKey);
        decision.setSourceType(sourceType);
        decision.setAccountProfileVersion(accountProfileVersion);
        decision.setAccountProfileHash(accountProfileHash);
        ObjectNode reason = JSON.createObjectNode();
        reason.put("snapshotId", snapshotId).put("snapshotHash", snapshot.getSnapshotHash());
        reason.put("itemDecision", item.getDecision());
        reason.put("rejectCode", Objects.toString(item.getRejectCode(), ""));
        reason.put("line", normalizedLine);
        reason.put("routeKey", Objects.toString(routeKey, ""));
        reason.put("sourceType", Objects.toString(sourceType, ""));
        reason.put("accountProfileVersion", Objects.toString(accountProfileVersion, ""));
        reason.put("accountId", accountId);
        reason.put("accountFit", accountFit.score());
        reason.put("accountFitMethod", accountFit.method());
        ArrayNode fitMatched = reason.putArray("accountFitMatched");
        accountFit.matched().forEach(fitMatched::add);
        ArrayNode fitConflicts = reason.putArray("accountFitConflicts");
        accountFit.conflicts().forEach(fitConflicts::add);
        if ("HOLD".equals(status) && "ELIGIBLE".equals(item.getDecision())) {
            reason.put("accountFitRejectCode", "TOPIC_ACCOUNT_FIT");
        }
        reason.set("scoreExplanation", parse(item.getScoreExplanation()));
        decision.setReasonJson(reason.toString());
        decision.setCreateBy(actor);
        decision.setUpdateBy(actor);
        decision.setCreateTime(now);
        decision.setUpdateTime(now);
        try {
            decisions.insert(decision);
        } catch (DuplicateKeyException e) {
            // 同唯一键并发重试返回先写入的决策，不产生第二份生产许可。
            HeronTopicDecision winner = decisions.selectOne(QueryBuilder.lambda(HeronTopicDecision.class)
                .eq(HeronTopicDecision::getSnapshotItemId, itemId)
                .eq(HeronTopicDecision::getLine, normalizedLine)
                .eq(HeronTopicDecision::getAccountId, accountId)
                .eq(HeronTopicDecision::getAngleHash, angleHash).build());
            if (winner == null) throw e;
            return winner;
        }
        if (metrics != null) metrics.topicSelected(normalizedLine, status);
        log.info("Topic 决策已冻结 decisionId={} snapshotId={} itemId={} line={} account={} status={}",
            decision.getId(), snapshotId, itemId, normalizedLine, accountId, status);
        return decision;
    }

    public List<HeronTopicDecision> list(long snapshotId) {
        return decisions.selectList(QueryBuilder.lambda(HeronTopicDecision.class)
            .eq(HeronTopicDecision::getSnapshotId, snapshotId)
            .orderByDesc(HeronTopicDecision::getCreateTime).build());
    }

    public HeronTopicDecision require(long decisionId) {
        HeronTopicDecision decision = decisions.selectById(decisionId);
        if (decision == null) throw new HeronBusinessException(404, "topic_decision_not_found", "选题决策不存在");
        return decision;
    }

    public HeronTopicDecision requireEligible(long decisionId, String accountId) {
        HeronTopicDecision decision = require(decisionId);
        if (!"ELIGIBLE".equals(decision.getDecision())) {
            throw new HeronBusinessException(409, "topic_decision_not_eligible", "该决策不是 ELIGIBLE，不能进入生产");
        }
        if (accountId != null && !accountId.equals(decision.getAccountId())) {
            throw new HeronBusinessException(409, "topic_decision_account_mismatch", "决策账号与请求账号不一致");
        }
        return decision;
    }

    private AccountProfileSnapshot resolveProfile(String accountId) {
        if (accountProfiles == null) return null;
        try {
            return accountProfiles.resolveActive(accountId);
        } catch (RuntimeException e) {
            // 画像读取失败不阻断选题，但必须留下 unprofiled 的痕迹；不能假装按画像校准过。
            log.warn("账号画像读取失败，决策按未画像中性值计算 account={} reason={}",
                accountId, e.getClass().getSimpleName());
            return null;
        }
    }

    private static String decisionFor(String itemDecision, String line, String rejectCode) {
        if ("REJECT".equals(itemDecision)) return "REJECT";
        if ("HOLD".equals(itemDecision)) return "HOLD";
        if (rejectCode != null && !rejectCode.isBlank()) return "HOLD";
        // 评分建议只是推荐线，不是生产许可：同一主题的 ARTICLE/VIDEO 由账号和角度分别决策，
        // 两线都引用同一不可变快照；只有 HOLD/REJECT 才否决全部线。
        return "ARTICLE".equals(itemDecision) || "VIDEO".equals(itemDecision) ? "ELIGIBLE" : "HOLD";
    }

    private static ObjectNode parseExplanation(String json) {
        if (json == null || json.isBlank()) return JSON.createObjectNode();
        try {
            tools.jackson.databind.JsonNode node = JSON.readTree(json);
            return node.isObject() ? (ObjectNode) node : JSON.createObjectNode();
        } catch (RuntimeException e) {
            return JSON.createObjectNode();
        }
    }

    private static tools.jackson.databind.JsonNode parse(String json) {
        if (json == null || json.isBlank()) return JSON.createObjectNode();
        try {
            return JSON.readTree(json);
        } catch (RuntimeException e) {
            return JSON.createObjectNode().put("raw", json);
        }
    }
}
