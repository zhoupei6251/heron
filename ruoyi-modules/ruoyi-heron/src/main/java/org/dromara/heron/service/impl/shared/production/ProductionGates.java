package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.domain.EditorialStory;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.MediaAssetSelectionVo;
import org.dromara.heron.domain.MediaAssetLicensePolicy;
import org.dromara.heron.service.contract.NewsScriptContract;
import org.dromara.heron.service.contract.ProductionGate;
import org.dromara.heron.service.impl.dataset.DatasetScriptContract;
import org.dromara.heron.service.impl.dataset.DatasetStoryContract;
import org.dromara.heron.service.impl.dataset.DatasetWindowContract;
import org.dromara.heron.service.impl.dataset.DatasetPlaceholders;
import org.dromara.heron.service.impl.shared.media.SoundCue;
import org.dromara.heron.service.impl.trend.TrendAnalysis;
import org.dromara.heron.service.impl.trend.TrendContract;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 生产闸的纯计算集合：不持有流水线状态，输入来自冻结快照与产物。 */
public final class ProductionGates {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ProductionGates() {
    }

    /**
     * 场景类型必须落在模板声明的能力里。
     *
     * <p>模板声明 supportedSceneTypes 是承诺，不是愿望清单：模型选了模板渲染不了的
     * 类型，画面和稿子就会对不上。这里在渲染前拦住，而不是渲完才发现。
     * 没有 scene_type 的段落不参与判定——那是 v1 稿，本来就只有文字。
     */
    public static ProductionGate sceneTypeGate(JsonNode script, Path templateDir) {
        java.util.Set<String> supported = supportedSceneTypes(templateDir);
        if (supported.isEmpty()) {
            // 没声明能力就不做类型约束：空集是「未声明」，不是「什么都不支持」
            Map<String, Object> none = new TreeMap<>();
            none.put("declared", 0);
            return new ProductionGate("scene_type", "template.json",
                "模板未声明场景能力，不做类型约束", none);
        }
        List<String> unsupported = new ArrayList<>();
        for (JsonNode scene : script.path("scenes")) {
            String type = scene.path("scene_type").asString("");
            if (!type.isBlank() && !supported.contains(type)) {
                unsupported.add(type);
            }
        }
        if (!unsupported.isEmpty()) {
            throw new HeronBusinessException(409, "scene_type_unsupported",
                "模板 " + templateDir.getFileName() + " 不支持场景类型：" + String.join("、", unsupported)
                    + "（声明支持：" + String.join("、", supported) + "）");
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("declared", supported.size());
        return new ProductionGate("scene_type", "template.json",
            "场景类型必须落在模板声明的能力里", measured);
    }

    public static java.util.Set<String> supportedSceneTypes(Path templateDir) {
        Path meta = templateDir.resolve("template.json");
        if (!java.nio.file.Files.isRegularFile(meta)) {
            return java.util.Set.of();
        }
        try {
            JsonNode node = JSON.readTree(java.nio.file.Files.readString(meta, java.nio.charset.StandardCharsets.UTF_8));
            JsonNode types = node.path("supportedSceneTypes");
            if (!types.isArray() || types.isEmpty()) {
                return java.util.Set.of();
            }
            java.util.Set<String> out = new java.util.LinkedHashSet<>();
            types.forEach(item -> out.add(item.asString("")));
            return out;
        } catch (RuntimeException | java.io.IOException e) {
            // 读不到能力声明不阻断：模板本身仍由 LOCK 与版式闸判定
            return java.util.Set.of();
        }
    }

    static ProductionGate contractGate(JsonNode script, JsonNode dataset, boolean dataBoard) {
        List<String> violations = dataBoard
            ? DatasetScriptContract.violations(script, dataset)
            : NewsScriptContract.violations(script);
        if (!violations.isEmpty()) {
            throw new HeronBusinessException(409, "news_script_contract", "稿件退回写稿：" + String.join("；", violations));
        }
        return new ProductionGate("schema", "script", "字段、时长合计与重复检查全过", Map.of("violations", 0));
    }

    /**
     * 趋势闸：判定契约、方向词、推测词、证据锚点、占位符可解析全过。
     * 机器判定是唯一对外结论，旁白违背它就退稿；模型异议只进质量报告的推测区，不上画面。
     */
    static ProductionGate trendGate(JsonNode trend, JsonNode script, JsonNode dataset) {
        if (trend == null || !trend.isObject()) {
            throw new HeronBusinessException(409, "trend_contract_missing", "趋势线缺少 trend/1 判定，不能出片");
        }
        List<String> violations = new ArrayList<>(TrendContract.violations(trend, script, dataset));
        // 正文允许引用 {{trend.*}}：解析不到说明稿子引了不存在的键
        try {
            DatasetPlaceholders.resolve(script, dataset, trend);
        } catch (HeronBusinessException e) {
            violations.add(e.getMessage());
        }
        if (!violations.isEmpty()) {
            throw new HeronBusinessException(409, "trend_contract", "趋势稿退回改写：" + String.join("；", violations));
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("points", trend.path("points").asInt(0));
        measured.put("segments", trend.path("segments").size());
        measured.put("evidence", trend.path("evidence").size());
        measured.put("directional", TrendAnalysis.directional(trend));
        measured.put("violations", 0);
        return new ProductionGate("trend", "trend.json#verdict", "方向、推测边界与证据锚点全由机器判定覆盖", measured);
    }

    static ProductionGate dataGate(JsonNode dataset, DatasetWindowContract.Window window) {
        List<String> problems = DatasetWindowContract.violations(window, dataset);
        if (!problems.isEmpty()) {
            throw new HeronBusinessException(409, "dataset_window_mismatch",
                "取数口径与冻结输入不一致：" + String.join("；", problems));
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("dataSha", true);
        measured.put("rows", dataset.path("rows").size());
        measured.put("points", dataset.path("time_range").path("points").asInt(dataset.path("rows").size()));
        measured.put("windowFrozen", window != null);
        String reason = "快照与 facts、哈希、占位符全部重算通过";
        if (window != null) {
            measured.put("windowPoints", window.points());
            boolean same = DatasetWindowContract.sameBatch(window, dataset);
            measured.put("shaMatched", same);
            if (same) {
                reason = "取数口径与冻结输入一致，快照与 facts、哈希、占位符全部重算通过";
            } else if (window.expectedDataSha256().isBlank()) {
                reason = "取数口径与冻结输入一致，但冻结输入没有期望哈希，只能核口径不能核批次";
            } else {
                reason = "取数口径与冻结输入一致，但上游数据在选题之后更新过：期望 sha "
                    + window.expectedDataSha256() + "，实得 sha " + dataset.path("data_sha256").asString("");
            }
        }
        return new ProductionGate("data", "dataset.json", reason, measured);
    }

    /**
     * 生产期的策划复核：策划结论与生产快照必须是同一件事。
     *
     * <p>只核四个粗粒度不变量——引用还能解析、方向没翻转、覆盖没塌陷、极值没失效。
     * 策划快照与生产快照本来就可能不是同一批数据，所以不做逐点相等；两个哈希都留痕。
     */
    static ProductionGate storyGate(EditorialStory story, JsonNode dataset) {
        List<String> problems = DatasetStoryContract.evidenceViolations(story, dataset);
        if (!problems.isEmpty()) {
            throw new HeronBusinessException(409, "news_story_evidence_mismatch",
                "策划结论与生产快照对不上：" + String.join("；", problems));
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("refsResolved", true);
        measured.put("refsTotal", story.allEvidenceRefs().size());
        measured.put("directionStable", true);
        measured.put("coverageStable", true);
        String planning = story.basis() == null ? "" : story.basis().planningDataSha256();
        return new ProductionGate("story", "dataset.json#facts",
            "策划结论的引用、方向、覆盖与极值在生产快照里成立（策划哈希 " + planning
                + "，生产哈希 " + dataset.path("data_sha256").asString("") + "）",
            measured);
    }

    static ProductionGate datasetEvidenceGate(JsonNode dataset) {
        String url = dataset.path("source_url").asString("");
        String at = dataset.path("retrieved_at").asString("");
        String sha = dataset.path("data_sha256").asString("");
        if (!url.matches("https?://\\S{1,2047}") || at.isBlank() || !sha.matches("[0-9a-f]{64}")) {
            throw new HeronBusinessException(409, "dataset_evidence_missing", "快照出处三件不完整，不能出片");
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("dataSha", true);
        measured.put("retrievedAt", true);
        measured.put("sourceUrl", true);
        return new ProductionGate("evidence", "dataset.json:source_url", "数据集出处由快照覆盖，不信模型自述", measured);
    }

    static ProductionGate evidenceGate(JsonNode script) {
        String url = script.path("source_url").asString("");
        String fetchedAt = script.path("fetched_at").asString("");
        String sha = script.path("body_sha256").asString("");
        if (!url.matches("https?://\\S{1,2047}") || fetchedAt.isBlank() || !sha.matches("[0-9a-f]{64}")) {
            throw new HeronBusinessException(409, "news_evidence_missing", "出处三字段不完整，不能出片");
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("bodySha", true);
        measured.put("fetchedAt", true);
        measured.put("sourceUrl", true);
        return new ProductionGate("evidence", "script.source_url", "出处由抓取覆盖，不信模型自述", measured);
    }

    public static ProductionGate soundCueGate(SoundCue.Check check) {
        Map<String, Object> measured = JSON.convertValue(check.toMap().get("measured"), Map.class);
        boolean skip = "SKIP".equals(check.status());
        return new ProductionGate("sfx", check.toMap().get("inputLocator").toString(), check.reason(), measured,
            check.passed(), skip ? check.status() : null, skip ? check.code() : null);
    }

    static ProductionGate mediaAssetGate(MediaAssetSelectionVo selection) {
        JsonNode gate = JSON.readTree(JSON.writeValueAsString(selection.getGate()));
        boolean attributionOk = !MediaAssetLicensePolicy.requiresAttribution(selection.getLicenseCode())
            || (selection.getAttribution() != null && !selection.getAttribution().isBlank());
        String reason = attributionOk ? gate.path("reason").asString("") : "CC_BY/CC_BY_SA 素材缺少署名，拒绝发布";
        return new ProductionGate("assets", gate.path("inputLocator").asString(""), reason,
            JSON.convertValue(gate.path("measured"), Map.class), gate.path("passed").asBoolean(false) && attributionOk);
    }
}
