package org.dromara.heron.video.pipeline;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.config.properties.HeronVibeProperties;
import org.dromara.heron.domain.*;
import org.dromara.heron.domain.bo.ProductionSubmitBo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.intake.profile.AccountProfileService;
import org.dromara.heron.persistence.mapper.HeronTopicDecisionMapper;
import org.dromara.heron.video.director.ProfileRegistry;
import tools.jackson.databind.JsonNode;

import java.util.*;

import static org.dromara.heron.video.pipeline.VideoProductionChecks.conflict;

/** 由本次提交构造不可变的制作单、证据来源和视觉资产快照，交给预留事务冻结。 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class VideoProductionSnapshot {

    private final HeronProductionProperties properties;
    private final HeronVibeProperties vibeProperties;
    private final AccountProfileService accountProfiles;
    private final HeronTopicDecisionMapper topicDecisionMapper;

    String build(ProductionSubmitBo command, HeronNewsWork work, HeronNewsCandidate candidate,
                 ProductionBizType source, ProductionBizType lane) {
        Map<String, Object> snapshot = new TreeMap<>();
        snapshot.put("schemaVersion", FrozenContext.SCHEMA);
        snapshot.put("workId", work.getId());
        snapshot.put("candidateId", candidate.getId());
        snapshot.put("versionNo", work.getNextVersion());
        snapshot.put("revision", work.getRevision());
        snapshot.put("title", work.getTitle());
        snapshot.put("draft", work.getDraft().replace("\r\n", "\n").replace('\r', '\n'));
        snapshot.put("evidence", JsonUtils.parseObject(candidate.getEvidence(), Object.class));
        // 生产线由线内编辑显式给定，不再从模板名前缀反推：
        // 反推等于让命名决定业务，改模板名就会改出片逻辑。
        EditorialSelection selection = command.selection();
        EditorialOverride override = command.override();
        // 没有 selection 也没有 override 的手工重出：线由提交方给，kind 跟着线走。
        Object overrideLine = override == null ? null : override.selectionNode().get("line");
        String kind = override != null ? overrideLine == null ? source.kind() : kindOfLine(override.selectionNode())
            : selection != null ? kindOf(selection) : source.kind();
        if (ProductionBizType.fromKind(kind) != source) {
            throw conflict("news_line_conflict", "提交来源与冻结输入不一致：" + source);
        }
        snapshot.put("kind", kind);
        // Topic 入口必须把不可变快照、冻结决策和认领一起冻结进 Run 输入；
        // 只写 workId 会让发布复盘无法证明这条内容来自哪次选题决策。
        if (command.topic() != null) {
            var topic = command.topic();
            snapshot.put("topic", Map.of(
                "snapshotId", topic.snapshotId(),
                "snapshotItemId", topic.snapshotItemId(),
                "decisionId", topic.decisionId(),
                "reservationId", topic.reservationId()));
        }
        String preferred = selection != null ? selection.templateId()
            : override != null ? Objects.toString(override.selectionNode().get("templateId"), work.getTemplateKey()) : work.getTemplateKey();
        if (lane == ProductionBizType.vibe_video) {
            preferred = preferred == null ? null : preferred.replaceFirst("-landscape$", "");
            if ("data-board-3d".equals(preferred)) {
                preferred = "data-board";
            }
            snapshot.put("sourceType", sourceTypeOf(source, JsonUtils.getJsonMapper().readTree(candidate.getEvidence())));
            snapshot.put("creativeMode", CreativeDirector.MODE);
            // 审片模式随冻结输入落盘：同一版本重放/审核不读运行期配置，AI 视觉与人工审片口径不会漂移。
            snapshot.put("reviewMode", reviewMode().name());
            Map<String, Object> brief = productionBriefFrozen(work, selection, source, kind, resolveAccountProfile(command)).toMap();
            if (brief != null) {
                // 制作单闸：证据 pending 不开拍（业务设计 §5）；在冻结前拒绝，不占用版本号与任务行。
                if (ProductionBrief.hasPendingEvidence(brief)) {
                    throw conflict("brief_evidence_pending", "制作单证据未齐，待补证后再生产");
                }
                snapshot.put("productionBrief", brief);
            }
        }
        String profileId = ProfileRegistry.select(source, preferred);
        var profile = new ProfileRegistry(properties).load(source, profileId, ProfileRegistry.voice(work.getVoiceKey()));
        snapshot.put("assets", profile.lock());
        if (override != null) {
            // 人工编辑策划结论：沿用上一版冻结的节点，只换 story 一个键。
            // 逐字沿用是有意的——重建节点要还原取数口径，还原错一个字段就是按另一条口径取数。
            snapshot.put("editorial", override.editorialNode());
            snapshot.put("selection", override.selectionNode());
        } else if (command.editorial() != null && selection != null) {
            snapshot.put("editorial", editorialNode(work, command));
            snapshot.put("selection", selectionNode(selection));
        }
        return JsonUtils.toJsonString(FrozenContext.canonical(snapshot));
    }

    /**
     * 这条视频属于哪条子线：数据看板线、趋势线、知识解释线，还是文稿解说线。
     *
     * <p>由线内编辑的选择直接给出，不由模板名前缀反推——反推等于让命名决定业务。
     * 表现归因也按这一层分桶，所以取值和写入放在一处，免得两处各写一份判定。
     */
    static String kindOf(EditorialSelection selection) {
        if (selection == null) {
            return "article";
        }
        if (selection.trendInsight()) {
            return "trend";
        }
        if (selection.knowledgeExplainer()) {
            return "knowledge_explainer";
        }
        return selection.dataBoard() ? "data_board" : "article";
    }

    /**
     * 人工编辑路径只有节点没有对象：线名在节点里，照同样的口径推生产线。
     *
     * <p>推不出来就按解说线走：解说线是唯一不依赖数据源的线，猜错也比按数据线取空数据强。
     */
    static String kindOfLine(Map<String, Object> node) {
        Object line = node == null ? null : node.get("line");
        Object preference = node == null ? null : node.get("evidenceSource");
        String value = preference != null && !String.valueOf(preference).isBlank()
            ? String.valueOf(preference)
            : line == null ? "" : String.valueOf(line);
        if (EditorialSelection.TREND_INSIGHT.equals(value)) {
            return "trend";
        }
        if (EditorialSelection.KNOWLEDGE_EXPLAINER.equals(value)) {
            return "knowledge_explainer";
        }
        return EditorialSelection.DATA_BOARD.equals(value) ? "data_board" : "article";
    }

    /**
     * 创意引擎冻结路径的最小制作单：优先作品标题与策划角度，证据条目来自选题与候选。
     *
     * <p>完整制片 Agent 接入后可替换本方法，历史快照无 {@code productionBrief} 仍可读。
     */
    static ProductionBrief productionBriefFrozen(HeronNewsWork work, EditorialSelection selection,
                                               ProductionBizType source, String kind,
                                               AccountProfileRef accountProfile) {
        String title = work.getTitle() == null ? "" : work.getTitle().strip();
        String angle = selection != null && selection.storyAngle() != null ? selection.storyAngle().strip() : "";
        String question = !title.isBlank() ? title : angle.isBlank() ? "（待制片补全观众问题）" : angle;
        List<ProductionBrief.EvidenceItem> evidence = new ArrayList<>();
        if (selection != null && selection.candidateId() != null) {
            evidence.add(new ProductionBrief.EvidenceItem("candidate:" + selection.candidateId(), "ready", null));
        }
        if (selection != null && selection.dataSourceKey() != null && !selection.dataSourceKey().isBlank()) {
            evidence.add(new ProductionBrief.EvidenceItem("dataset:" + selection.dataSourceKey(), "ready", null));
        }
        if (selection != null && selection.sourceEvidenceIds() != null) {
            for (String id : selection.sourceEvidenceIds()) {
                if (id != null && !id.isBlank()) {
                    evidence.add(new ProductionBrief.EvidenceItem("evidence:" + id, "ready", null));
                }
            }
        }
        if (evidence.isEmpty()) {
            evidence.add(new ProductionBrief.EvidenceItem("kind:" + kind + "/" + source.name(), "ready",
                "自动占位，待制片 Agent 细化"));
        }
        List<String> must = new ArrayList<>();
        if (!angle.isBlank() && !angle.equals(question)) {
            must.add(angle);
        }
        String preference = switch (kind) {
            case "data_board", "trend" -> "偏数据看板开场";
            case "knowledge_explainer" -> "偏知识图解";
            default -> null;
        };
        ProductionBrief.ExpressionHints hints = preference == null ? null
            : new ProductionBrief.ExpressionHints(preference, List.of());
        return new ProductionBrief(question, evidence, must, hints, accountProfile);
    }

    /**
     * 解析本次制作单冻结的账号画像引用；Topic 入口从冻结决策取账号，其余旧链路无账号则返回 null。
     * 画像缺失或读取异常不阻断生产，制作单不写画像键，行为与旧快照一致。
     */
    private AccountProfileRef resolveAccountProfile(ProductionSubmitBo command) {
        if (accountProfiles == null) return null;
        String accountId = null;
        if (command.topic() != null && topicDecisionMapper != null) {
            HeronTopicDecision decision = topicDecisionMapper.selectById(command.topic().decisionId());
            if (decision != null) accountId = decision.getAccountId();
        }
        if (accountId == null || accountId.isBlank()) return null;
        try {
            var snapshot = accountProfiles.resolveActive(accountId);
            return snapshot == null ? null : snapshot.ref();
        } catch (RuntimeException e) {
            log.warn("制作单账号画像读取失败 accountId={} reason={}", accountId, e.getClass().getSimpleName());
            return null;
        }
    }

    private ReviewMode reviewMode() {
        return vibeProperties == null || vibeProperties.getReviewMode() == null
            ? ReviewMode.AI_VISION : vibeProperties.getReviewMode();
    }

    /** 纯手工证据单独标记，混合来源仍按新闻引用处理。 */
    static String sourceTypeOf(ProductionBizType source, JsonNode evidence) {
        var items = evidence.path("items");
        if (source == ProductionBizType.news_explainer && items.isArray() && !items.isEmpty()) {
            for (JsonNode item : items) {
                if (!item.path("manual").asBoolean(false)) {
                    return source.sourceType();
                }
            }
            return "manual_topic";
        }
        return source.sourceType();
    }

    /** 总编辑判断：线、意图、理由，以及提示词版本，便于回溯「当时为什么这么选」。 */
    static Map<String, Object> editorialNode(HeronNewsWork work, ProductionSubmitBo command) {
        Map<String, Object> editorial = new LinkedHashMap<>();
        editorial.put("runKey", work.getCreateTime() == null ? null : work.getCreateTime().toString());
        editorial.put("line", command.selection().line());
        editorial.put("editorialIntent", command.editorial().editorialIntent());
        editorial.put("reason", command.editorial().reason());
        editorial.put("storyAngle", command.selection().storyAngle());
        editorial.put("promptVersion", "daily-editor-v1");
        // 选题当时的判断：机会的头线与信号。写稿必须接住它们——
        // 不带进来，机会就只是「今天挑了它」，片子还是一条与选题无关的通用稿。
        EditorialSelection.Opportunity opportunity = command.selection().opportunity();
        if (opportunity != null) {
            if (opportunity.headline() != null && !opportunity.headline().isBlank()) {
                editorial.put("opportunityHeadline", opportunity.headline());
            }
            Map<String, Object> signals = parseSignals(opportunity.signals());
            if (!signals.isEmpty()) {
                editorial.put("opportunitySignals", signals);
            }
        }
        return editorial;
    }

    /** 机会的信号 JSON：解析不了就不写，不让一段坏 JSON 进冻结输入。 */
    private static Map<String, Object> parseSignals(String signals) {
        if (signals == null || signals.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> parsed = JsonUtils.parseObject(signals, Map.class);
            return parsed == null ? Map.of() : parsed;
        } catch (RuntimeException e) {
            log.debug("机会信号无法解析，按无信号处理 reason={}", e.getMessage());
            return Map.of();
        }
    }

    /** 线内编辑结果：具体选了哪条候选、哪个数据集、哪套模板、引用了哪些证据。 */
    static Map<String, Object> selectionNode(EditorialSelection selection) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("line", selection.line());
        if (selection.line() != null) {
            node.put("evidenceSource", selection.line());
        }
        node.put("candidateId", selection.candidateId());
        node.put("digest", selection.digest());
        node.put("templateId", selection.templateId());
        node.put("storyAngle", selection.storyAngle());
        node.put("sourceEvidenceIds", selection.sourceEvidenceIds());
        // 只有从数据机会来的片子才带这一项：留空就不写，解说线的冻结快照与改动前逐字节一致
        if (selection.opportunityId() != null) {
            node.put("opportunityId", selection.opportunityId());
        }
        // 取数口径随冻结输入落盘：生产必须按同一条口径取数，两边归约出的 sha 才有的比。
        Map<String, Object> window = datasetWindowNode(selection);
        if (window != null) {
            node.put("datasetWindow", window);
        }
        // 策划结论随冻结输入落盘：写稿与审稿读同一份，「策划说什么」和「片子讲什么」才对得上。
        // 没有故事的老快照不写这一节点，生产照旧。
        if (selection.story() != null) {
            node.put("story", selection.story().toMap());
        }
        return node;
    }

    /**
     * 机会当时的取数口径：源、点数、形态、节奏、指标，以及选题那次的快照哈希。
     *
     * <p>没有机会就没有口径：老快照与非机会驱动的速览走兼容分支，不写这一节点。
     */
    private static Map<String, Object> datasetWindowNode(EditorialSelection selection) {
        EditorialSelection.Opportunity opportunity = selection.opportunity();
        if (opportunity == null) {
            return null;
        }
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("sourceKey", opportunity.sourceKey());
        node.put("points", opportunity.windowPoints());
        node.put("shape", opportunity.shape());
        node.put("cadence", opportunity.cadence());
        node.put("metricKey", opportunity.metricKey());
        if (opportunity.expectedDataSha256() != null && !opportunity.expectedDataSha256().isBlank()) {
            node.put("expectedDataSha256", opportunity.expectedDataSha256());
        }
        return node;
    }
}
