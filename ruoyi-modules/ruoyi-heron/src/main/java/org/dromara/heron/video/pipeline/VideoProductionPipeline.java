package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.director.ProfileRegistry;
import org.dromara.heron.video.media.ReferenceCardService;
import org.dromara.heron.video.director.BeatAnalysis;
import org.dromara.heron.video.media.VideoNarrationTiming;
import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.kernel.support.ProductionProcessService;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.video.director.DirectorRepairAgent;
import org.dromara.heron.video.director.ShotDirectorAgent;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.EditorialStory;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.api.IProductionPipeline;
import org.dromara.heron.api.IMediaAssetService;
import org.dromara.heron.api.IVideoScriptAuthor;
import org.dromara.heron.api.IProductionStageReporter;
import org.dromara.heron.video.evidence.dataset.DatasetFetchService;
import org.dromara.heron.video.evidence.dataset.DatasetRouter;
import org.dromara.heron.video.evidence.dataset.DatasetScriptAuthor;
import org.dromara.heron.video.evidence.knowledge.KnowledgePack;
import org.dromara.heron.video.evidence.knowledge.KnowledgeScriptAuthor;
import org.dromara.heron.video.media.SoundCueMixer;
import org.dromara.heron.video.media.SubtitleBurn;
import org.dromara.heron.video.quality.QualityReviewer;
import org.dromara.heron.intake.research.EditorialReviewer;
import org.dromara.heron.intake.source.NewsSourceFetcher;
import org.dromara.heron.kernel.artifact.RunAssetResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 稿件只由模型给一次，之后每一步都是确定的外部效果：变量映射、磁盘上改写时间轴、配音、版式闸、渲染、解码、AIGC 元数据。
 * 任何一步失败即抛出，不给半份结果入库的路径；字幕只到 cue 级，因为 edge-tts 的 CLI 给不出词级。
 */
public class VideoProductionPipeline {

    private final VideoLanePipelines lanes;
    private final ProductionProcessService processes;
    private final ProductionArtifactService artifacts;
    private final HeronProductionProperties properties;
    private final HeronNewsProperties newsProperties;
    private final IProductionStageReporter stages;
    private final VideoEvidenceStage evidenceStage;
    private final VideoScriptReviewStage scriptReview;
    private final QualityReviewer qualityReviewer;
    private final DirectorRepairAgent repairAgent;
    private final ShotDirectorAgent shotDirector;
    private final TreatmentDirector treatmentDirector;
    private final BeatAnalysis beatAnalysis;
    private final ReferenceCardService referenceCards;
    private final NewsSourceFetcher fetcher;
    private final IMediaAssetService mediaAssets;
    private final HttpClient assetHttp;
    /** 阶段执行时读取 Run 绑定资产；测试或未接 Spring 时为空，等价于没有绑定。 */
    private RunAssetResolver runAssets;

    public VideoProductionPipeline(IVideoScriptAuthor author, KnowledgeScriptAuthor knowledgeAuthor,
                                  ProductionProcessService processes,
                                  ProductionArtifactService artifacts, HeronProductionProperties properties,
                                  IProductionStageReporter stages, DatasetRouter router,
                                  DatasetFetchService datasets, DatasetScriptAuthor datasetAuthor,
                                  EditorialReviewer reviewer, QualityReviewer qualityReviewer,
                                  NewsSourceFetcher fetcher, FrozenContextService contexts) {
        this(author, knowledgeAuthor, processes, artifacts, properties, stages, router, datasets, datasetAuthor,
            reviewer, qualityReviewer, fetcher, contexts, null);
    }

    public VideoProductionPipeline(IVideoScriptAuthor author, KnowledgeScriptAuthor knowledgeAuthor,
                                  ProductionProcessService processes,
                                  ProductionArtifactService artifacts, HeronProductionProperties properties,
                                  IProductionStageReporter stages, DatasetRouter router,
                                  DatasetFetchService datasets, DatasetScriptAuthor datasetAuthor,
                                  EditorialReviewer reviewer, QualityReviewer qualityReviewer,
                                  NewsSourceFetcher fetcher, FrozenContextService contexts,
                                  IMediaAssetService mediaAssets) {
        this(author, knowledgeAuthor, processes, artifacts, properties, stages, router, datasets, datasetAuthor,
            reviewer, qualityReviewer, fetcher, contexts, mediaAssets, new HeronNewsProperties());
    }

    public VideoProductionPipeline(IVideoScriptAuthor author, KnowledgeScriptAuthor knowledgeAuthor,
                                  ProductionProcessService processes,
                                  ProductionArtifactService artifacts, HeronProductionProperties properties,
                                  IProductionStageReporter stages, DatasetRouter router,
                                  DatasetFetchService datasets, DatasetScriptAuthor datasetAuthor,
                                  EditorialReviewer reviewer, QualityReviewer qualityReviewer,
                                  NewsSourceFetcher fetcher, FrozenContextService contexts,
                                  IMediaAssetService mediaAssets, HeronNewsProperties newsProperties) {
        this(author, knowledgeAuthor, processes, artifacts, properties, stages, router, datasets, datasetAuthor,
            reviewer, qualityReviewer, fetcher, contexts, mediaAssets, newsProperties, null, null, null, null, null);
    }

    public VideoProductionPipeline(IVideoScriptAuthor author, KnowledgeScriptAuthor knowledgeAuthor,
                                  ProductionProcessService processes,
                                  ProductionArtifactService artifacts, HeronProductionProperties properties,
                                  IProductionStageReporter stages, DatasetRouter router,
                                  DatasetFetchService datasets, DatasetScriptAuthor datasetAuthor,
                                  EditorialReviewer reviewer, QualityReviewer qualityReviewer,
                                  NewsSourceFetcher fetcher, FrozenContextService contexts,
                                  IMediaAssetService mediaAssets, HeronNewsProperties newsProperties,
                                  DirectorRepairAgent repairAgent, ShotDirectorAgent shotDirector,
                                  TreatmentDirector treatmentDirector, BeatAnalysis beatAnalysis,
                                  ReferenceCardService referenceCards) {
        this.lanes = new VideoLanePipelines(this, author, knowledgeAuthor, datasetAuthor, properties);
        this.processes = processes;
        this.artifacts = artifacts;
        this.properties = properties;
        this.newsProperties = newsProperties;
        this.stages = stages;
        this.evidenceStage = new VideoEvidenceStage(properties, stages, router, datasets, contexts);
        this.scriptReview = new VideoScriptReviewStage(datasetAuthor, reviewer);
        this.qualityReviewer = qualityReviewer;
        this.repairAgent = repairAgent;
        this.shotDirector = shotDirector;
        this.treatmentDirector = treatmentDirector;
        this.beatAnalysis = beatAnalysis;
        this.referenceCards = referenceCards;
        this.fetcher = fetcher;
        this.mediaAssets = mediaAssets;
        this.assetHttp = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    VideoRenderStage renderStage() {
        return new VideoRenderStage(processes, properties, artifacts);
    }

    /** 分阶段执行复用的共享入口。 */
    VideoLanePipelines lanes() {
        return lanes;
    }

    VideoAudioStage audioStage() {
        return new VideoAudioStage(processes, properties);
    }

    TreatmentDirector treatmentDirector() {
        return treatmentDirector;
    }

    BeatAnalysis beatAnalysis() {
        return beatAnalysis;
    }

    ProductionArtifactService artifacts() {
        return artifacts;
    }

    ProductionProcessService processes() {
        return processes;
    }

    HeronProductionProperties properties() {
        return properties;
    }

    HeronNewsProperties newsProperties() {
        return newsProperties;
    }

    private VideoRepairStage repairStage() {
        return new VideoRepairStage(processes, newsProperties, renderStage(), qualityStage());
    }

    VideoDirectorExecutionStage directorExecutionStage() {
        return new VideoDirectorExecutionStage(shotDirector, qualityReviewer, processes, artifacts,
            properties, renderStage(), referenceCards);
    }

    VideoQualityStage qualityStage() {
        return new VideoQualityStage(qualityReviewer);
    }

    private VideoAssetStage assetStage() {
        return new VideoAssetStage(mediaAssets, assetHttp, fetcher);
    }

    /** Vibe 下新闻文稿证据（kind=article）取证与执行分支；是否可用由 {@code news.article-enabled} 决定。 */
    public IProductionPipeline newsExplainer() {
        return lanes::newsExplainer;
    }

    /** 数据证据（kind=data_board）取证与执行分支：先取数快照，再写稿、评审与出片。 */
    public IProductionPipeline dataBoard() {
        return lanes::dataBoard;
    }

    /** 趋势证据（kind=trend）取证与执行分支：在看板链路上增加趋势分析与 trend 闸。 */
    public IProductionPipeline trendInsight() {
        return lanes::trendInsight;
    }

    /** 知识包证据（kind=knowledge_explainer）取证与执行分支：按知识包写稿，并追加引用闸。 */
    public IProductionPipeline knowledgeExplainer() {
        return lanes::knowledgeExplainer;
    }

    /** Vibe 创意队列（{@code vibe_video}）统一入口：按冻结 kind 选择证据来源适配器，进入同一创意交付。 */
    public IProductionPipeline vibeVideo() {
        return run -> {
            JsonNode snapshot = evidenceStage.frozenInput(run);
            var source = ProductionBizType.fromKind(snapshot.path("kind").asString(""));
            if (run.bizType() != ProductionBizType.vibe_video
                || !source.kind().equals(snapshot.path("kind").asString(""))
                || !VideoProductionDomain.sourceTypeOf(source, snapshot.path("evidence")).equals(snapshot.path("sourceType").asString(""))
                || !CreativeDirector.MODE.equals(snapshot.path("creativeMode").asString(""))) {
                throw new HeronBusinessException(409, "news_line_conflict", "统一产线缺少相符的冻结来源或创作协议");
            }
            return lanes.execute(run, source, evidenceStage.begin(run, source, snapshot));
        };
    }

    record LaneInput(JsonNode snapshot, ProfileRegistry.Profile profile, List<ProductionGate> gates) { }

    record DataInput(DatasetFetchService.Result fetched, JsonNode dataset, boolean digest, EditorialStory story) { }

    /**
     * 一次定向修复 + 复审。返回的 record 是最终结论，调用方必须落盘：
     * 自动发布只认这条记录，所以写最终 verdict，不是第一次 FAIL。
     */
    static final class ReviewOutcome {
        String script;
        String record;
        /** 最终稿选中标题的钩子类型；审稿修复换题后必须跟着换，不能沿用旧值。 */
        String hookType;
    }

    /** 阶段执行入口：只核对冻结快照，不再拿 evidence source 去比 Run 的队列类型。 */
    LaneInput beginStage(ProductionRunVo run, ProductionBizType source) {
        return evidenceStage.beginStage(run, source);
    }

    LaneInput begin(ProductionRunVo run, ProductionBizType expected) {
        return evidenceStage.begin(run, expected);
    }

    DataInput fetchData(ProductionRunVo run, LaneInput input) {
        return evidenceStage.fetchData(run, input);
    }

    static JsonNode validateDraft(LaneInput lane, ReviewOutcome review, DataInput evidence) {
        return VideoEvidenceStage.validateDraft(lane, review, evidence);
    }

    ReviewOutcome reviewScript(ProductionRunVo run, String scriptJson, String basisJson,
                               DatasetFetchService.Result datasetFetched,
                               String hookType, JsonNode trend, EditorialStory story,
                               IVideoScriptAuthor repairer,
                               String reviewKind) {
        return scriptReview.reviewScript(run, scriptJson, basisJson, datasetFetched, hookType, trend, story,
            repairer, reviewKind);
    }

    /** 新闻文稿证据审稿依据：只给抓到的证据片段与出处，不给模型自述。 */
    static String evidenceQuotes(JsonNode input) {
        return VideoScriptReviewStage.evidenceQuotes(input);
    }

    /**
     * 纯判定：快照里有 selection 就返回它，没有返回 null 表示要走兼容回退。
     * 单独抽出来是为了能直接断言「生产读的是冻结值」，不必真渲染一遍。
     */
    public static DatasetRouter.Route frozenSelection(JsonNode input) {
        return VideoEvidenceStage.frozenSelection(input);
    }

    /** 知识包按 sourceKey 从 data/knowledge 读取；selection.dataSourceKey 在知识证据来源里存的是它。 */
    KnowledgePack knowledgePack(JsonNode input) {
        return evidenceStage.knowledgePack(input);
    }

    /** 选题时定下的 entryId 列表；写稿只能引用这几条。 */
    static List<String> selecteds(JsonNode input) {
        return VideoEvidenceStage.selecteds(input);
    }

    /** 每段引用的 entryId，键是屏号（从 1 起）。 */
    public static Map<Integer, List<String>> sceneRefs(JsonNode script) {
        return VideoEvidenceStage.sceneRefs(script);
    }

    /**
     * 引用闸：引用可定位、清单一致、署名齐全、没有照抄原文。
     *
     * <p>四件事缺一不可：前三条是 CC BY 4.0 的许可义务，最后一条是平台原创度与「有修改」的边界。
     * 阈值可配，但只放宽不取消——照抄整段原文永远不能过。
     */
    public static ProductionGate citationGate(JsonNode script, String citationsJson, KnowledgePack pack, int maxVerbatim) {
        return VideoEvidenceStage.citationGate(script, citationsJson, pack, maxVerbatim);
    }

    /** 最长连续相同片段（按字符，去掉空白）：只用来判照抄，不做模糊相似度。 */
    public static long longestCommonRun(String left, String right) {
        return VideoEvidenceStage.longestCommonRun(left, right);
    }

    /** 稳定 scene_id 对应的零基下标；不存在或脚本形态畸形返回 -1。 */
    public static int sceneIndex(JsonNode script, String sceneId) {
        if (script == null || sceneId == null || !script.path("scenes").isArray()) {
            return -1;
        }
        for (int index = 0; index < script.path("scenes").size(); index++) {
            JsonNode scene = script.path("scenes").get(index);
            if (scene != null && scene.isObject()
                && sceneId.equals(scene.path("scene_id").asString(""))) {
                return index;
            }
        }
        return -1;
    }

    /** 只替换目标屏对象；不允许改变口播，否则旧字幕与时间轴会失去对应关系。 */
    public static JsonNode replaceSceneBySceneId(String sceneId, JsonNode previousScript, JsonNode replacement) {
        int index = sceneIndex(previousScript, sceneId);
        if (index < 0) {
            throw new HeronBusinessException(409, "scene_missing", "脚本没有 scene_id=" + sceneId);
        }
        if (replacement == null || !replacement.isObject()
            || !sceneId.equals(replacement.path("scene_id").asString(""))) {
            throw new HeronBusinessException(409, "scene_mismatch", "替换场景必须保留同一个 scene_id");
        }
        ObjectNode updated = (ObjectNode) previousScript.deepCopy();
        ((ArrayNode) updated.path("scenes")).set(index, replacement.deepCopy());
        return updated;
    }

    /** 音频渲染委托；保留原入口给流水线和测试。 */
    public SoundCueMixer.Result renderSoundCues(ProductionRunVo run, Path work,
                                                   List<VideoNarrationTiming.Span> timeline,
                                                   JsonNode subtitles, JsonNode script) {
        return new VideoAudioStage(processes, properties).renderSoundCues(run, work, timeline, subtitles, script);
    }

    /** 混音滤镜委托。 */
    public static String mixFilter(String envelope, double voiceGain, double bgmGain, boolean withBgm) {
        return VideoAudioStage.mixFilter(envelope, voiceGain, bgmGain, withBgm);
    }

    /** 配乐包络委托。 */
    public static String bgmEnvelope(VideoNarrationTiming.Span closing) {
        return VideoAudioStage.bgmEnvelope(closing);
    }

    /** 混音委托；保留原入口给流水线和测试。 */
    public void mixTo(ProductionRunVo run, Path work, Path bgm, String envelope,
                      double voiceGain, double bgmGain, Path sfxBed) {
        new VideoAudioStage(processes, properties).mixTo(run, work, bgm, envelope, voiceGain, bgmGain, sfxBed);
    }

    /** 混音委托（带字幕烧录）。 */
    public void mixTo(ProductionRunVo run, Path work, Path bgm, String envelope,
                      double voiceGain, double bgmGain, Path sfxBed, SubtitleBurn.Prepared subtitles) {
        new VideoAudioStage(processes, properties).mixTo(run, work, bgm, envelope, voiceGain, bgmGain, sfxBed, subtitles);
    }

    public static String templateVariables(JsonNode script) {
        return VideoCompositionStage.templateVariables(script);
    }

    public static String templateVariables(JsonNode script, Map<String, String> images) {
        return VideoCompositionStage.templateVariables(script, images);
    }

    public static String templateVariables(JsonNode script, Map<String, String> images, Set<String> declared) {
        return VideoCompositionStage.templateVariables(script, images, declared);
    }

    public static String dataTemplateVariables(JsonNode script, JsonNode dataset) {
        return VideoCompositionStage.dataTemplateVariables(script, dataset);
    }

    public static String dataTemplateVariables(JsonNode script, JsonNode dataset, Set<String> declared) {
        return VideoCompositionStage.dataTemplateVariables(script, dataset, declared);
    }

    public static String dataTemplateVariables(JsonNode script, JsonNode dataset, JsonNode trend, Set<String> declared) {
        return VideoCompositionStage.dataTemplateVariables(script, dataset, trend, declared);
    }

    public static String bindVariablesString(String html, String variablesJson) {
        return VideoCompositionStage.bindVariablesString(html, variablesJson);
    }

    public static String timeCompositionString(String html, JsonNode script, double totalSeconds, String vtt) {
        return VideoCompositionStage.timeCompositionString(html, script, totalSeconds, vtt);
    }

    public static String subtitleJson(String vtt) {
        return VideoCompositionStage.subtitleJson(vtt);
    }

    static String scriptToVtt(JsonNode script, double totalSeconds) {
        return VideoCompositionStage.scriptToVtt(script, totalSeconds);
    }

    static double estimateScriptSeconds(JsonNode script) {
        return VideoCompositionStage.estimateScriptSeconds(script);
    }

    static Set<String> declaredVariables(Path templateDir) {
        return VideoCompositionStage.declaredVariables(templateDir);
    }


    public static String gateJson(List<ProductionGate> gates) {
        return ProductionGates.gateJson(gates);
    }

    ProductionResultVo deliver(ProductionRunVo run, LaneInput lane, ReviewOutcome review, JsonNode script,
                               DataInput evidence, JsonNode trendDoc, String citations) {
        var pack = citations != null && CreativeDirector.MODE.equals(lane.snapshot().path("creativeMode").asString(""))
            ? knowledgePack(lane.snapshot()) : null;
        return orchestrator().deliver(run, lane, review, script, evidence, trendDoc, citations, pack);
    }

    /** 由配置注入 Run 绑定资产读取器；为空时阶段执行按“未绑定资产”处理。 */
    public void setRunAssets(RunAssetResolver runAssets) {
        this.runAssets = runAssets;
    }

    /** DAG 阶段执行入口：每个节点只跑自己的阶段，状态从数据库快照恢复。 */
    public org.dromara.heron.domain.vo.ProductionResultVo executeStage(
        org.dromara.heron.domain.vo.ProductionRunVo run, String nodeKey) {
        return executeStage(run, nodeKey, null);
    }

    /** 带上游状态快照的阶段执行入口；{@code priorStateJson} 为空时回退到工作目录缓存。 */
    public org.dromara.heron.domain.vo.ProductionResultVo executeStage(
        org.dromara.heron.domain.vo.ProductionRunVo run, String nodeKey, String priorStateJson) {
        return new VibeStageOrchestrator(this, runAssets).execute(run, nodeKey, priorStateJson);
    }

    VideoDeliveryOrchestrator orchestrator() {
        return new VideoDeliveryOrchestrator(artifacts, processes, properties, newsProperties, stages, shotDirector,
            repairAgent, treatmentDirector, beatAnalysis, renderStage(), new VideoAudioStage(processes, properties),
            assetStage(), directorExecutionStage(), qualityStage(), repairStage());
    }

    public static String coverUrl(long workId, long versionId, String artifactId) {
        return VideoDeliveryOrchestrator.coverUrl(workId, versionId, artifactId);
    }

}
