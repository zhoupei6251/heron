package org.dromara.heron.video.workbench;

import org.dromara.heron.domain.EditorialOverride;
import org.dromara.heron.domain.EditorialSelection;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.video.evidence.EditorialLineEditor;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.dromara.heron.video.workbench.VideoWorkSupport.conflict;

/**
 * 生成提交入口闸：策划结论与证据正文在占版本号之前拒绝。
 *
 * <p>手工生成、项目运行、自动 / Topic 线三个入口共用这里的判定，拒绝时都回答：哪条闸、哪个候选或快照、为什么。
 */
final class GenerationEntryGates {

    private GenerationEntryGates() {
    }

    /**
     * 手工「发起生成」与项目运行：有冻结 selection 时校验策划结论；无快照则按候选证据闸。
     */
    static void requireManualGenerate(JsonNode snapshot, ProductionBizType source, HeronNewsCandidate candidate) {
        if (snapshot.path("selection").isObject()) {
            requireStoryIfNeeded(snapshot.path("selection"), snapshot.path("kind").asString(""));
            return;
        }
        requireFirstSubmit(source, candidate);
    }

    /**
     * 自动 / Topic 线提交：证据须能支撑开拍，不能只有标题或 topicOnly 占位。
     */
    static void requireAutoGenerate(EditorialSelection selection, HeronNewsCandidate candidate) {
        if (selection == null) {
            return;
        }
        if (selection.dataBoard() && selection.story() == null) {
            throw conflict("story_not_found", "自动线选了数据看板证据，但选择里没有策划结论（selection.story），不能开拍");
        }
        if (selection.datasetLine() || selection.knowledgeExplainer()) {
            return;
        }
        requireExplainerEvidence(candidate);
    }

    /** 首次手工提交（尚无策划快照）：按候选证据判定能否开拍。 */
    static void requireFirstSubmit(ProductionBizType source, HeronNewsCandidate candidate) {
        if (source != ProductionBizType.news_explainer || candidate == null) {
            return;
        }
        requireExplainerEvidence(candidate);
    }

    /** 重出沿用冻结快照：selection 与 editorial 原样带回，去掉上一轮的质量返修标记。 */
    static EditorialOverride frozenSelectionOverride(JsonNode snapshot) {
        if (!snapshot.path("selection").isObject()) {
            return null;
        }
        Map<String, Object> editorial = snapshot.path("editorial").isObject()
            ? new LinkedHashMap<>(VideoWorkSupport.JSON.convertValue(snapshot.path("editorial"), Map.class))
            : new LinkedHashMap<>();
        editorial.remove("qualityRepair");
        return new EditorialOverride(
            VideoWorkSupport.JSON.convertValue(snapshot.path("selection"), Map.class), editorial);
    }

    private static void requireStoryIfNeeded(JsonNode selection, String kind) {
        boolean dataBoard = "data_board".equals(kind)
            || EditorialSelection.DATA_BOARD.equals(selection.path("line").asString(""));
        if (dataBoard && !selection.path("story").isObject()) {
            throw conflict("story_not_found",
                "当前版本冻结快照是数据看板证据，但没有策划结论（selection.story）：先在策划页确认结论再生成");
        }
    }

    private static void requireExplainerEvidence(HeronNewsCandidate candidate) {
        if (candidate == null) {
            throw evidencePending("作品没有关联候选，证据待补");
        }
        String who = "候选 " + candidate.getId() + "：";
        JsonNode evidence;
        try {
            evidence = VideoWorkSupport.JSON.readTree(candidate.getEvidence());
        } catch (RuntimeException e) {
            throw evidencePending(who + "证据 JSON 不可解析，证据待补");
        }
        if (manualBodyReady(evidence) || EditorialLineEditor.hasBody(candidate)) {
            return;
        }
        throw evidencePending(who + "证据只有标题或选题占位（topicOnly），没有可取正文的来源链接或手工摘要，待补证后再生产");
    }

    /** 纯手工摘要也算有效正文（与 sourceTypeOf 的 manual_topic 口径一致）。 */
    private static boolean manualBodyReady(JsonNode evidence) {
        for (JsonNode item : evidence.path("items")) {
            if (item.path("manual").asBoolean(false)
                && !item.path("summary").asString("").isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static HeronBusinessException evidencePending(String detail) {
        return conflict("evidence_body_pending", detail);
    }
}
