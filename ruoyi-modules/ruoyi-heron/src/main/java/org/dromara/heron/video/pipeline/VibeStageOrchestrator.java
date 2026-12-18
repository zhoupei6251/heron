package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.artifact.BoundAsset;
import org.dromara.heron.kernel.artifact.RunAssetResolver;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.dromara.heron.video.pipeline.VibeStageSnapshot.load;

/**
 * Vibe 产线的阶段执行器：把一条 Run 拆成 11 个可独立调度、可重试的节点。
 *
 * <p>阶段之间通过 {@code heron_run_task.output_snapshot} 里的状态 JSON 衔接；工作目录里的
 * {@code stage-state.json} 只是本地缓存，换机器/清目录后仍可由数据库恢复。大文件不进 state，只存路径与指纹。
 */
public final class VibeStageOrchestrator {

    public static final String BRIEF = "brief.main";
    public static final String EVIDENCE = "evidence.check";
    public static final String DIRECTOR = "director.main";
    public static final String VISUAL = "visual.bible";
    public static final String STORYBOARD = "storyboard.main";
    public static final String OPENING_RENDER = "opening.render";
    public static final String OPENING_REVIEW = "opening.review";
    public static final String SCENE_RENDER = "scene.render";
    public static final String FINAL_RENDER = "final.render";
    public static final String FINAL_REVIEW = "final.review";
    public static final String FINALIZE = "finalize.main";

    private final VideoProductionPipeline video;
    private final VibePlanningStages planning;
    private final VibeOpeningStages opening;
    private final VibeFinalStages film;

    VibeStageOrchestrator(VideoProductionPipeline video, RunAssetResolver runAssets) {
        this.video = video;
        this.planning = new VibePlanningStages(video, runAssets);
        this.opening = new VibeOpeningStages(video);
        this.film = new VibeFinalStages(video);
    }

    /** 执行一个阶段；非 finalize 节点返回轻量阶段结果，finalize 返回正式交付结果。 */
    ProductionResultVo execute(ProductionRunVo run, String nodeKey) {
        return execute(run, nodeKey, null);
    }

    /**
     * 执行一个阶段，并优先使用上游节点落库的状态。
     *
     * <p>{@code priorStateJson} 来自 {@code heron_run_task.output_snapshot}；为空时才回退到
     * 工作目录里的 {@code stage-state.json}。这样换机器、清目录或进程崩溃后仍能续跑。
     */
    ProductionResultVo execute(ProductionRunVo run, String nodeKey, String priorStateJson) {
        Path work = video.artifacts().prepareWorkDirectory(run);
        State state = load(work, priorStateJson);
        try {
            return switch (nodeKey) {
                case BRIEF -> planning.brief(run, work, state);
                case EVIDENCE -> planning.evidence(run, work, state);
                case DIRECTOR -> planning.director(run, work, state);
                case VISUAL -> planning.visual(run, work, state);
                case STORYBOARD -> planning.storyboard(run, work, state);
                case OPENING_RENDER -> opening.openingRender(run, work, state);
                case OPENING_REVIEW -> opening.openingReview(run, work, state);
                case SCENE_RENDER -> opening.sceneRender(run, work, state);
                case FINAL_RENDER -> film.finalRender(run, work, state);
                case FINAL_REVIEW -> film.finalReview(run, work, state);
                case FINALIZE -> film.finalize(run, work, state);
                default -> throw new HeronBusinessException(400, "run_task_unknown", "未知阶段节点：" + nodeKey);
            };
        } catch (IOException e) {
            throw new HeronBusinessException(503, "stage_io", "阶段 " + nodeKey + " 读写工作目录失败", e);
        }
    }

    static List<BoundAsset> assets(State state) {
        return VibePlanningStages.assets(state);
    }

    /** 绑定资产里同类型只取一个：PINNED 优先，其次 PREFERRED；AUTO 不进确定性资产链路。 */
    static BoundAsset pickAsset(List<BoundAsset> assets, String type) {
        return VibePlanningStages.pickAsset(assets, type);
    }

    /** 资产版本的可用本地文件：优先 manifest.file，其次 source；URL 与缺失文件都视为不可用。 */
    static Path usableFile(BoundAsset asset) {
        return VibePlanningStages.usableFile(asset);
    }

    /** PINNED 缺 voiceKey 直接拒；PREFERRED 缺则回落冻结输入里的默认音色。 */
    static String boundVoiceKey(List<BoundAsset> assets) {
        return VibePlanningStages.boundVoiceKey(assets);
    }

    /** 阶段状态：只放可重建的 JSON 与小标量，大文件只存路径。 */
    public static final class State {
        public String source;
        public String scriptJson;
        public String reviewRecord;
        public String hookType;
        public JsonNode dataset;
        public JsonNode trend;
        public String citations;
        public JsonNode fetchedArtifact;
        public JsonNode gates;
        public String renderScript;
        public JsonNode direction;
        public JsonNode visual;
        public JsonNode music;
        public JsonNode storyboard;
        /** 音轨模式与讲解稿、实测音轨；无旁白时为 null。 */
        public String narrationMode;
        public JsonNode voiceScript;
        public JsonNode voiceTrack;
        public JsonNode bgm;
        public JsonNode boundAssets;
        public String tokens;
        public String reviewParseFailure;
        public Double audioSeconds;
        public String vtt;
        public JsonNode timeline;
        public Boolean voiceRequired;
        public JsonNode soundChecks;
        public String soundBed;
        public JsonNode burnedSubtitles;
        public JsonNode openingScenes;
        public JsonNode openingReviews;
        public JsonNode openingAnchors;
        public String openingFile;
        public JsonNode openingCandidate;
        public JsonNode scenes;
        public JsonNode sceneReviews;
        public String rawFile;
        public Long renderMs;
        public JsonNode renderCheck;
        public String finalFile;
        public String finalSheet;
        /** 成片每秒运动曲线、峰值与平秒数；随返工重算，审片输入读取。 */
        public JsonNode motionProfile;
        public JsonNode samples;
        public JsonNode finalReview;
        /** HUMAN_REVIEW 模式的确定性技术审片报告；AI_VISION 为空。 */
        public JsonNode technicalReview;
        public JsonNode repairReviews;
        public Integer repairRounds;
        public String qualityReport;
        public String manifest;

        /**
         * JSON 显式 null 反序列化成 {@link tools.jackson.databind.node.NullNode}，不是 Java null；
         * 阶段判断若只看 {@code != null} 会把新闻稿误判成数据线。读入时统一折回 null。
         */
        void normalize() {
            dataset = present(dataset);
            trend = present(trend);
            fetchedArtifact = present(fetchedArtifact);
            gates = present(gates);
            direction = present(direction);
            voiceScript = present(voiceScript);
            voiceTrack = present(voiceTrack);
            visual = present(visual);
            openingCandidate = present(openingCandidate);
            openingScenes = present(openingScenes);
            openingAnchors = present(openingAnchors);
            motionProfile = present(motionProfile);
            samples = present(samples);
            finalReview = present(finalReview);
            technicalReview = present(technicalReview);
            repairReviews = present(repairReviews);
            renderCheck = present(renderCheck);
        }

        private static JsonNode present(JsonNode value) {
            return value == null || value.isNull() || value.isMissingNode() ? null : value;
        }
    }
}
