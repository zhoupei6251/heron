package org.dromara.heron.video.pipeline;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.IProductionStageReporter;
import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.EditorialStory;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.video.director.ProfileRegistry;
import org.dromara.heron.video.evidence.dataset.DatasetFetchService;
import org.dromara.heron.video.evidence.dataset.DatasetRouter;
import org.dromara.heron.video.evidence.dataset.DatasetWindowContract;
import org.dromara.heron.video.evidence.knowledge.KnowledgePack;
import org.dromara.heron.video.pipeline.VideoProductionPipeline.DataInput;
import org.dromara.heron.video.pipeline.VideoProductionPipeline.LaneInput;
import org.dromara.heron.video.pipeline.VideoProductionPipeline.ReviewOutcome;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.dromara.heron.video.pipeline.ProductionGates.*;
import static org.dromara.heron.video.pipeline.VideoCompositionStage.sceneText;

/** 校验冻结输入，按选题口径取证，并核对候选稿的证据与知识包引用。 */
@Slf4j
final class VideoEvidenceStage {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronProductionProperties properties;
    private final IProductionStageReporter stages;
    private final DatasetRouter router;
    private final DatasetFetchService datasets;
    private final FrozenContextService contexts;

    VideoEvidenceStage(HeronProductionProperties properties, IProductionStageReporter stages, DatasetRouter router,
                       DatasetFetchService datasets, FrozenContextService contexts) {
        this.properties = properties;
        this.stages = stages;
        this.router = router;
        this.datasets = datasets;
        this.contexts = contexts;
    }

    /**
     * 冻结输入的读取口径：有上下文行的任务必须与冻结 hash 吻合，没有的是迁移前的老任务。
     * 校验失败在这里就抛，不会走到任何取数/写稿步骤。
     */
    JsonNode frozenInput(ProductionRunVo run) {
        contexts.verify(run.taskId(), run.inputJson());
        return JSON.readTree(run.inputJson());
    }

    /** 阶段执行入口：只核对冻结快照，不再拿 evidence source 去比 Run 的队列类型。 */
    LaneInput beginStage(ProductionRunVo run, ProductionBizType source) {
        return begin(run, source, frozenInput(run));
    }

    /**
     * 核对冻结快照与任务绑定的证据来源（{@code ProductionBizType}）及 kind，通过后再进入取证步骤。
     *
     * @param run      当前运行
     * @param expected 与冻结 kind 对应的证据来源枚举
     */
    LaneInput begin(ProductionRunVo run, ProductionBizType expected) {
        JsonNode input = frozenInput(run);
        if (run.bizType() != expected || !expected.kind().equals(input.path("kind").asString(""))) {
            throw new HeronBusinessException(409, "news_line_conflict", "执行器与冻结产线不一致：" + expected);
        }
        return begin(run, expected, input);
    }

    LaneInput begin(ProductionRunVo run, ProductionBizType expected, JsonNode input) {
        JsonNode locked = input.path("assets");
        ProfileRegistry.Profile profile = locked.has("profileId")
            ? new ProfileRegistry(properties).load(expected, locked.path("profileId").asString(""), locked.path("voiceKey").asString(""))
            : null;
        if (profile != null && (!profile.fingerprint().equals(locked.path("profileSha256").asString(""))
            || profile.version() != locked.path("profileVersion").asInt(0))) {
            throw new HeronBusinessException(409, "news_assets_drifted", "冻结的视觉 Profile 已变化：" + profile.id());
        }
        stages.beginStage(run, "script", 5);
        return new LaneInput(input, profile, new ArrayList<>());
    }

    DataInput fetchData(ProductionRunVo run, LaneInput input) {
        var snapshot = input.snapshot();
        DatasetRouter.Route route = frozenRoute(run, snapshot);
        DatasetWindowContract.Window window = DatasetWindowContract.windowOf(snapshot);
        List<String> incomplete = DatasetWindowContract.windowViolations(window);
        if (!incomplete.isEmpty()) {
            throw new HeronBusinessException(409, "dataset_window_mismatch",
                "冻结的取数口径不完整，不去取数：" + String.join("；", incomplete));
        }
        var fetched = datasets.fetch(run, route.sourceKey(), DatasetWindowContract.pointsOf(snapshot));
        JsonNode dataset = JSON.readTree(fetched.json());
        input.gates().add(dataGate(dataset, window));
        input.gates().add(datasetEvidenceGate(dataset));
        EditorialStory story = storyOf(snapshot);
        if (story != null) {
            input.gates().add(storyGate(story, dataset));
        }
        return new DataInput(fetched, dataset, route.digest(), story);
    }

    static JsonNode validateDraft(LaneInput lane, ReviewOutcome review, DataInput evidence) {
        JsonNode script = JSON.readTree(review.script);
        lane.gates().add(contractGate(script, evidence == null ? null : evidence.dataset(), evidence != null));
        if (evidence == null) {
            lane.gates().add(evidenceGate(script, lane.snapshot()));
        }
        return script;
    }

    /** 冻结输入里的策划结论；没有就是没有，老快照照旧生产。 */
    private static EditorialStory storyOf(JsonNode input) {
        JsonNode node = input.path("selection").path("story");
        if (node == null || !node.isObject() || node.isEmpty()) {
            return null;
        }
        return EditorialStory.fromJson(node);
    }

    /**
     * 数据源只读冻结值。线内编辑在认领前已经选过并写进 selection，这里再问一次模型
     * 就会出现「快照记的是 A、片子用的是 B」——决策等于没冻结。
     *
     * <p>老快照没有 selection 节点（手工认领或升级前的版本），才退回路由，
     * 保证历史作品仍可重渲。这是兼容分支，不是默认路径。
     */
    private DatasetRouter.Route frozenRoute(ProductionRunVo run, JsonNode input) {
        DatasetRouter.Route frozen = frozenSelection(input);
        if (frozen != null) {
            return frozen;
        }
        log.warn("快照缺少 selection.dataSourceKey，退回路由选择（旧版本兼容）");
        return router.route(run, input);
    }

    /**
     * 纯判定：快照里有 selection 就返回它，没有返回 null 表示要走兼容回退。
     * 单独抽出来是为了能直接断言「生产读的是冻结值」，不必真渲染一遍。
     */
    static DatasetRouter.Route frozenSelection(JsonNode input) {
        JsonNode selection = input.path("selection");
        String sourceKey = selection.path("dataSourceKey").asString("");
        if (sourceKey.isBlank()) {
            return null;
        }
        return new DatasetRouter.Route(sourceKey, selection.path("digest").asBoolean(false));
    }

    /** 知识包按 sourceKey 从 data/knowledge 读取；selection.dataSourceKey 在知识证据来源里存的是它。 */
    KnowledgePack knowledgePack(JsonNode input) {
        return KnowledgePack.load(properties.knowledgeDir(),
            input.path("selection").path("dataSourceKey").asString(""));
    }

    /** 选题时定下的 entryId 列表；写稿只能引用这几条。 */
    static List<String> selecteds(JsonNode input) {
        List<String> ids = new ArrayList<>();
        for (JsonNode id : input.path("selection").path("sourceEvidenceIds")) {
            ids.add(id.asString(""));
        }
        return ids;
    }

    /** 每段引用的 entryId，键是屏号（从 1 起）。 */
    static Map<Integer, List<String>> sceneRefs(JsonNode script) {
        Map<Integer, List<String>> refs = new LinkedHashMap<>();
        JsonNode scenes = script.path("scenes");
        for (int index = 0; index < scenes.size(); index++) {
            List<String> ids = new ArrayList<>();
            for (JsonNode id : scenes.get(index).path("entry_ids")) {
                ids.add(id.asString(""));
            }
            refs.put(index + 1, ids);
        }
        return refs;
    }

    /**
     * 引用闸：引用可定位、清单一致、署名齐全、没有照抄原文。
     *
     * <p>四件事缺一不可：前三条是 CC BY 4.0 的许可义务，最后一条是平台原创度与「有修改」的边界。
     * 阈值可配，但只放宽不取消——照抄整段原文永远不能过。
     */
    static ProductionGate citationGate(JsonNode script, String citationsJson, KnowledgePack pack, int maxVerbatim) {
        List<String> violations = new ArrayList<>();
        Map<Integer, List<String>> refs = sceneRefs(script);
        long longest = 0;
        for (Map.Entry<Integer, List<String>> scene : refs.entrySet()) {
            List<String> ids = scene.getValue();
            if (ids.isEmpty()) {
                violations.add("第 " + scene.getKey() + " 段没有引用 entryId");
                continue;
            }
            String sceneText = sceneText(script.path("scenes").get(scene.getKey() - 1));
            for (String id : ids) {
                KnowledgePack.Entry entry = pack.entry(id);
                if (entry == null) {
                    violations.add("第 " + scene.getKey() + " 段引用了不存在的条目 " + id);
                    continue;
                }
                long run = longestCommonRun(sceneText, pack.verifiableText(entry));
                if (run > maxVerbatim) {
                    violations.add("第 " + scene.getKey() + " 段与条目 " + id + " 连续相同 " + run
                        + " 字，超过上限 " + maxVerbatim);
                }
                longest = Math.max(longest, run);
            }
        }
        Set<String> cited = new LinkedHashSet<>();
        for (JsonNode item : JSON.readTree(citationsJson).path("entries")) {
            cited.add(item.path("entryId").asString(""));
        }
        Set<String> referenced = new LinkedHashSet<>();
        refs.values().forEach(referenced::addAll);
        if (!cited.equals(referenced)) {
            violations.add("引用清单与脚本引用集合不一致");
        }
        if (!script.path("closing").asString("").contains(pack.attribution())) {
            violations.add("片尾缺少署名原文");
        }
        if (!violations.isEmpty()) {
            throw new HeronBusinessException(409, "citation_invalid", "引用闸退回：" + String.join("；", violations));
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("entries", cited.size());
        measured.put("scenes", refs.size());
        measured.put("longestVerbatim", longest);
        measured.put("attribution", true);
        return new ProductionGate("citation", "script.scenes.entry_ids",
            "每条引用都能在固定版本知识包里定位，署名与照抄上限通过", measured);
    }

    /** 最长连续相同片段（按字符，去掉空白）：只用来判照抄，不做模糊相似度。 */
    static long longestCommonRun(String left, String right) {
        int[] a = left.replaceAll("\\s+", "").codePoints().toArray();
        int[] b = right.replaceAll("\\s+", "").codePoints().toArray();
        int[] previous = new int[b.length + 1];
        long longest = 0;
        for (int i = 1; i <= a.length; i++) {
            int[] current = new int[b.length + 1];
            for (int j = 1; j <= b.length; j++) {
                if (a[i - 1] == b[j - 1]) {
                    current[j] = previous[j - 1] + 1;
                    longest = Math.max(longest, current[j]);
                }
            }
            previous = current;
        }
        return longest;
    }
}
