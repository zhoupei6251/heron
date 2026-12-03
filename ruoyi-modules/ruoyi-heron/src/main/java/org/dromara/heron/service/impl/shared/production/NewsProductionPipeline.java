package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.service.contract.NewsNarrationTiming;
import org.dromara.heron.service.contract.ProductionGate;
import org.dromara.heron.service.impl.shared.media.ImageChecks;
import org.dromara.heron.service.impl.shared.support.ProductionProcessService;
import org.dromara.heron.service.impl.shared.support.ProductionArtifactService;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.core.util.EscapeUtil;
import org.dromara.heron.agentscope.agent.DirectorRepairAgent;
import org.dromara.heron.agentscope.agent.ShotDirectorAgent;
import org.dromara.heron.agentscope.toolkit.ShotRenderTools;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.EditorialSelection;
import org.dromara.heron.domain.EditorialStory;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.MediaAssetLicensePolicy;
import org.dromara.heron.enums.ProductionBizType;
import org.dromara.heron.domain.bo.MediaAssetSelectionBo;
import org.dromara.heron.domain.bo.ProductionProcessBo;
import org.dromara.heron.domain.vo.MediaAssetGateVo;
import org.dromara.heron.domain.vo.MediaAssetSelectionVo;
import org.dromara.heron.domain.vo.ProductionArtifactVo;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.service.IProductionPipeline;
import org.dromara.heron.service.IMediaAssetService;
import org.dromara.heron.service.NewsScriptAuthor;
import org.dromara.heron.service.ProductionStageReporter;
import org.dromara.heron.service.impl.dataset.DatasetFetchService;
import org.dromara.heron.service.impl.dataset.DatasetPlaceholders;
import org.dromara.heron.service.impl.dataset.DatasetRouter;
import org.dromara.heron.service.impl.dataset.DatasetScriptAuthor;
import org.dromara.heron.service.impl.dataset.DatasetScriptContract;
import org.dromara.heron.service.impl.dataset.DatasetStoryContract;
import org.dromara.heron.service.impl.dataset.DatasetVisualFocus;
import org.dromara.heron.service.impl.dataset.DatasetWindowContract;
import org.dromara.heron.service.impl.knowledge.KnowledgePack;
import org.dromara.heron.service.impl.knowledge.KnowledgeScriptAuthor;
import org.dromara.heron.service.contract.NewsScriptContract;
import org.dromara.heron.service.impl.trend.TrendAnalysis;
import org.dromara.heron.service.impl.trend.TrendContract;
import org.dromara.heron.service.impl.shared.media.AudioLoudness;
import org.dromara.heron.service.impl.shared.media.BgmCatalog;
import org.dromara.heron.service.impl.shared.media.MediaAssetStorage;
import org.dromara.heron.service.impl.shared.media.NewsCover;
import org.dromara.heron.service.impl.shared.media.SoundCue;
import org.dromara.heron.service.impl.shared.media.SoundCueMixer;
import org.dromara.heron.service.impl.shared.media.SubtitleBurn;
import org.dromara.heron.service.impl.shared.quality.QualityCriteria;
import org.dromara.heron.service.impl.shared.quality.QualityReviewer;
import org.dromara.heron.service.impl.shared.quality.VideoSignalCheck;
import org.dromara.heron.service.impl.shared.research.ContentProfileWriter;
import org.dromara.heron.service.impl.shared.research.EditorialReviewer;
import org.dromara.heron.service.impl.shared.source.NewsSourceFetcher;
import org.dromara.heron.service.impl.shared.support.ModelJson;
import tools.jackson.databind.JsonNode;

import static org.dromara.heron.service.impl.shared.production.ProductionGates.*;
import static org.dromara.heron.service.impl.shared.production.NewsAudioStage.fmt;
import static org.dromara.heron.service.impl.shared.production.NewsAudioStage.round2;
import static org.dromara.heron.service.impl.shared.production.NewsAudioStage.size;
import static org.dromara.heron.service.impl.shared.production.NewsAudioStage.safeTail;
import static org.dromara.heron.service.impl.shared.production.NewsAudioStage.flat;
import static org.dromara.heron.service.impl.shared.production.DeliveryFiles.*;
import static org.dromara.heron.service.impl.shared.production.NewsDirectorStage.*;
import static org.dromara.heron.service.impl.shared.production.NewsCompositionStage.*;
import static org.dromara.heron.service.impl.shared.production.NewsCompositionStage.sceneText;
import static org.dromara.heron.service.impl.shared.production.NewsCompositionStage.applyTimeline;
import static org.dromara.heron.service.impl.shared.production.NewsRenderStage.relative;
import static org.dromara.heron.service.impl.shared.production.NewsRenderStage.copyDirectory;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 稿件只由模型给一次，之后每一步都是确定的外部效果：变量映射、磁盘上改写时间轴、配音、版式闸、渲染、解码、AIGC 元数据。
 * 任何一步失败即抛出，不给半份结果入库的路径；字幕只到 cue 级，因为 edge-tts 的 CLI 给不出词级。
 */
@lombok.extern.slf4j.Slf4j
public class NewsProductionPipeline {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration CHECK_TIMEOUT = Duration.ofSeconds(240);
    private static final String COMPOSITION_DIR = "composition";
    private static final String SHEET_FILE = "contact.png";
    private static final String BURNED_FINAL_FILE = "final-burned.mp4";
    private static final int MIN_AUDIO_SECONDS = 30;
    private static final Pattern STAMP = Pattern.compile(
        "(\\d+):(\\d+):(\\d+)[.,](\\d+) --> (\\d+):(\\d+):(\\d+)[.,](\\d+)");

    private final VideoLanePipelines lanes;
    private final ProductionProcessService processes;
    private final ProductionArtifactService artifacts;
    private final HeronProductionProperties properties;
    private final HeronNewsProperties newsProperties;
    private final ProductionStageReporter stages;
    private final DatasetRouter router;
    private final DatasetFetchService datasets;
    private final DatasetScriptAuthor datasetAuthor;
    private final EditorialReviewer reviewer;
    private final QualityReviewer qualityReviewer;
    private final DirectorRepairAgent repairAgent;
    private final ShotDirectorAgent shotDirector;
    private final TreatmentDirector treatmentDirector;
    private final BeatAnalysis beatAnalysis;
    private final ReferenceCardService referenceCards;
    private final NewsSourceFetcher fetcher;
    private final FrozenContextService contexts;
    private final IMediaAssetService mediaAssets;
    private final HttpClient assetHttp;
    /** 阶段执行时读取 Run 绑定资产；测试或未接 Spring 时为空，等价于没有绑定。 */
    private RunAssetResolver runAssets;

    public NewsProductionPipeline(NewsScriptAuthor author, KnowledgeScriptAuthor knowledgeAuthor,
                                  ProductionProcessService processes,
                                  ProductionArtifactService artifacts, HeronProductionProperties properties,
                                  ProductionStageReporter stages, DatasetRouter router,
                                  DatasetFetchService datasets, DatasetScriptAuthor datasetAuthor,
                                  EditorialReviewer reviewer, QualityReviewer qualityReviewer,
                                  NewsSourceFetcher fetcher, FrozenContextService contexts) {
        this(author, knowledgeAuthor, processes, artifacts, properties, stages, router, datasets, datasetAuthor,
            reviewer, qualityReviewer, fetcher, contexts, null);
    }

    public NewsProductionPipeline(NewsScriptAuthor author, KnowledgeScriptAuthor knowledgeAuthor,
                                  ProductionProcessService processes,
                                  ProductionArtifactService artifacts, HeronProductionProperties properties,
                                  ProductionStageReporter stages, DatasetRouter router,
                                  DatasetFetchService datasets, DatasetScriptAuthor datasetAuthor,
                                  EditorialReviewer reviewer, QualityReviewer qualityReviewer,
                                  NewsSourceFetcher fetcher, FrozenContextService contexts,
                                  IMediaAssetService mediaAssets) {
        this(author, knowledgeAuthor, processes, artifacts, properties, stages, router, datasets, datasetAuthor,
            reviewer, qualityReviewer, fetcher, contexts, mediaAssets, new HeronNewsProperties());
    }

    public NewsProductionPipeline(NewsScriptAuthor author, KnowledgeScriptAuthor knowledgeAuthor,
                                  ProductionProcessService processes,
                                  ProductionArtifactService artifacts, HeronProductionProperties properties,
                                  ProductionStageReporter stages, DatasetRouter router,
                                  DatasetFetchService datasets, DatasetScriptAuthor datasetAuthor,
                                  EditorialReviewer reviewer, QualityReviewer qualityReviewer,
                                  NewsSourceFetcher fetcher, FrozenContextService contexts,
                                  IMediaAssetService mediaAssets, HeronNewsProperties newsProperties) {
        this(author, knowledgeAuthor, processes, artifacts, properties, stages, router, datasets, datasetAuthor,
            reviewer, qualityReviewer, fetcher, contexts, mediaAssets, newsProperties, null, null, null, null, null);
    }

    public NewsProductionPipeline(NewsScriptAuthor author, KnowledgeScriptAuthor knowledgeAuthor,
                                  ProductionProcessService processes,
                                  ProductionArtifactService artifacts, HeronProductionProperties properties,
                                  ProductionStageReporter stages, DatasetRouter router,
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
        this.router = router;
        this.datasets = datasets;
        this.datasetAuthor = datasetAuthor;
        this.reviewer = reviewer;
        this.qualityReviewer = qualityReviewer;
        this.repairAgent = repairAgent;
        this.shotDirector = shotDirector;
        this.treatmentDirector = treatmentDirector;
        this.beatAnalysis = beatAnalysis;
        this.referenceCards = referenceCards;
        this.fetcher = fetcher;
        this.contexts = contexts;
        this.mediaAssets = mediaAssets;
        this.assetHttp = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    /**
     * 冻结输入的读取口径：有上下文行的任务必须与冻结 hash 吻合，没有的是迁移前的老任务。
     * 校验失败在这里就抛，不会走到任何取数/写稿步骤。
     */
    NewsRenderStage renderStage() {
        return new NewsRenderStage(processes, properties, artifacts);
    }

    /** 分阶段执行复用的共享入口。 */
    VideoLanePipelines lanes() {
        return lanes;
    }

    NewsAudioStage audioStage() {
        return new NewsAudioStage(processes, properties);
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

    private NewsRepairStage repairStage() {
        return new NewsRepairStage(processes, newsProperties, renderStage(), qualityStage());
    }

    NewsDirectorExecutionStage directorExecutionStage() {
        return new NewsDirectorExecutionStage(shotDirector, qualityReviewer, processes, artifacts,
            properties, renderStage(), referenceCards);
    }

    NewsQualityStage qualityStage() {
        return new NewsQualityStage(qualityReviewer);
    }

    private NewsAssetStage assetStage() {
        return new NewsAssetStage(mediaAssets, assetHttp, fetcher);
    }

    private JsonNode frozenInput(ProductionRunVo run) {
        contexts.verify(run.taskId(), run.inputJson());
        return JSON.readTree(run.inputJson());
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
            JsonNode snapshot = frozenInput(run);
            var source = ProductionBizType.fromKind(snapshot.path("kind").asString(""));
            if (run.bizType() != ProductionBizType.vibe_video
                || !source.kind().equals(snapshot.path("kind").asString(""))
                || !NewsProductionDomain.sourceTypeOf(source, snapshot.path("evidence")).equals(snapshot.path("sourceType").asString(""))
                || !CreativeDirector.MODE.equals(snapshot.path("creativeMode").asString(""))) {
                throw new HeronBusinessException(409, "news_line_conflict", "统一产线缺少相符的冻结来源或创作协议");
            }
            return lanes.execute(run, source, begin(run, source, snapshot));
        };
    }

    record LaneInput(JsonNode snapshot, ProfileRegistry.Profile profile, List<ProductionGate> gates) { }

    record DataInput(DatasetFetchService.Result fetched, JsonNode dataset, boolean digest, EditorialStory story) { }

    /**
     * 核对冻结快照与任务绑定的证据来源（{@code ProductionBizType}）及 kind，通过后再进入取证步骤。
     *
     * @param run      当前运行
     * @param expected 与冻结 kind 对应的证据来源枚举
     */
    /** 阶段执行入口：只核对冻结快照，不再拿 evidence source 去比 Run 的队列类型。 */
    LaneInput beginStage(ProductionRunVo run, ProductionBizType source) {
        return begin(run, source, frozenInput(run));
    }

    LaneInput begin(ProductionRunVo run, ProductionBizType expected) {
        JsonNode input = frozenInput(run);
        if (run.bizType() != expected || !expected.kind().equals(input.path("kind").asString(""))) {
            throw new HeronBusinessException(409, "news_line_conflict", "执行器与冻结产线不一致：" + expected);
        }
        return begin(run, expected, input);
    }

    private LaneInput begin(ProductionRunVo run, ProductionBizType expected, JsonNode input) {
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



    /**
     * Agent 镜头创作：每镜一个受控会话，产出独立 HTML 后嵌入主时间轴。
     *
     * <p>Agent 画面只替换通过静态检查的镜头，检查失败或 Agent 不可用时保留确定性画面——
     * Agent 是创作自由度，不是可用性依赖。检查整体失败时全部回退，不在半新半旧的时间轴上渲染。
     */

    /** 镜头任务卡：单镜信息 + 整片视觉世界 + 叙事母版 + Vibe 增补的完整拼装。 */

    /**
     * 单镜渲染反馈返工：渲一个镜头（用整片同款 HyperFrames 渲染器，只渲 shots/&lt;id&gt;.html），
     * 抽中间帧交视觉审稿；verdict=needs_review 时把 findings 写成 rework.json，
     * 同镜 Agent 在下一轮 read_rework_notes 里读到并修——只返工一轮，不无限循环。
     * 视觉审稿不可用或渲染失败时静默跳过（返工是质量增益不是可用性依赖）。
     */

    /** 从审稿回复里提取返工笔记；解析不出结构化 findings 就当没问题。 */

    /** Vibe 模式的镜头任务卡增补：无旁白/节拍标记交给镜头导演。 */

    /**
     * 整片视觉世界的镜头任务卡增补：母题、镜头语言要点、运动纪律必须传到每个镜头，
     * 否则各镜都不错但拼起来像几部不同的作品——这是整片统一性的关键约束。
     */

    /** 叙事母版的镜头任务卡增补：整片选了结构，每个镜头要知道自己在结构里的位置。 */





    /** 审稿不阻断草稿交付；已启用视觉审稿时，未通过的版本不走自动确认。 */

    /**
     * 每段的画面焦点。
     *
     * <p>焦点由同一份稿子推出来，所以它只能证明「引用可解析」，不能证明「画面讲了另一件事」——
     * 这层局限写在审稿报告的 reason 里，不假装能做画面比对。
     */

    // ---------- 十道闸 ----------

    /** 混音定稿的结果：成片位置与响度闸。 */
    /**
     * 一轮「混 → 测 → 修正」的結果。
     *
     * @param ok        是否达到交付口径
     * @param voiceGain 最后一次混音用的旁白增益
     * @param measured  最后一次成片的实测值
     * @param attempts  混了几次
     */






    /** 稳定 scene_id 对应的零基下标；不存在或脚本形态畸形返回 -1。 */


    /** 只替换目标屏对象；视觉返工不允许改变口播，否则旧字幕与时间轴会失去对应关系。 */

    /** 前段、目标屏、后段三段视频拼接；原音轨由外层 ffmpeg 直接 map，不参与重混。 */

    /** 目标屏声明过的文字变量必须逐项等于解析后的场景，避免检查了另一屏。 */

    /** 整片时长最多允许一帧量化误差；视频起点、音画偏移、帧数与音轨均必须保持不变。 */


    /**
     * 画面信号闸：黑屏与冻结帧。
     *
     * <p>黑场拦、冻结只记：整段纯黑一秒以上，画面上没有任何内容可讲，成片本身就不成立，
     * 这样的片不该走到审稿人面前（渲染已经跑完，拦下来不多花渲染的钱，只省下人工）。
     * 冻结帧不一样——静帧有时是刻意的表达，而且阈值需要先收一段量，暂不拦，只把数字记进 checks。
     */


    /** 模板没写 supportedSceneTypes 时返回空集，表示不做类型约束（老模板）。 */
    @SuppressWarnings("unchecked")


    /**
     * 数据闸：快照内部一致（facts、哈希、占位符已由取数链重算过），
     * 并且取数口径与冻结输入对得上。
     *
     * <p>口径不一致直接拒：那是「按另一条口径取的数据」，静默出片等于骗人。
     * 口径一致但上游数据变了（活的源每天都在变）不在这里拒——
     * 拒了每日看板线就出不了片——但两个哈希都要留在报告里，不许悄悄换一批数据。
     */



    /** 冻结输入里的策划结论；没有就是没有，老快照照旧生产。 */
    private static EditorialStory storyOf(JsonNode input) {
        JsonNode node = input.path("selection").path("story");
        if (node == null || !node.isObject() || node.isEmpty()) {
            return null;
        }
        return EditorialStory.fromJson(node);
    }

    /** 审稿发现表达与事实矛盾时定向改一次；改完还不合格就退出，不无限重试。 */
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

    ReviewOutcome reviewScript(ProductionRunVo run, String scriptJson, String basisJson,
                                       DatasetFetchService.Result datasetFetched,
                                       String hookType, JsonNode trend, EditorialStory story,
                                       NewsScriptAuthor repairer,
                                       String reviewKind) {
        EditorialReviewer.Verdict verdict = review(run, scriptJson, basisJson, story, reviewKind);
        if (!verdict.blocked()) {
            return reviewed(scriptJson, verdict, 0, reviewKind, hookType);
        }
        // 证据不够：改稿救不了。把核不住的断言删掉只会得到一条没有信息量的稿子，
        // 那不是自愈是降级凑数。这类失败交给槽位层换选题。
        if (verdict.evidenceProblem()) {
            throw reviewBlocked(verdict, "证据不足以支持核心断言");
        }
        // 文案跑在证据前面（夸大、因果、时态）：改一轮再说
        String repaired = scriptJson;
        String repairedHook = hookType;
        if (datasetFetched == null) {
            repaired = repairer.repair(run, scriptJson, verdict.blockingNotes());
        } else {
            // 趋势稿改稿必须带着判定一起改，否则修完方向词又跑回机器结论之外
            DatasetScriptAuthor.Result result = trend == null
                ? datasetAuthor.repair(run, datasetFetched.json(), scriptJson, verdict.blockingNotes(), story)
                : datasetAuthor.repairTrend(run, datasetFetched.json(), JSON.writeValueAsString(trend),
                    scriptJson, verdict.blockingNotes());
            repaired = result.script();
            repairedHook = result.hookType();
        }
        EditorialReviewer.Verdict again = review(run, repaired, basisJson, story, reviewKind);
        if (again.blocked()) {
            throw reviewBlocked(again, "改稿后仍未通过");
        }
        return reviewed(repaired, again, 1, reviewKind, repairedHook);
    }

    private EditorialReviewer.Verdict review(ProductionRunVo run, String scriptJson, String basisJson,
                                             EditorialStory story, String reviewKind) {
        return "evidence-review".equals(reviewKind)
            ? reviewer.reviewEvidence(run, scriptJson, basisJson)
            : reviewer.review(run, scriptJson, basisJson, story);
    }

    private ReviewOutcome reviewed(String script, EditorialReviewer.Verdict verdict,
                                   int attempts, String reviewKind, String hookType) {
        ReviewOutcome outcome = new ReviewOutcome();
        outcome.script = script;
        outcome.hookType = hookType;
        outcome.record = verdict.toRecord(attempts, reviewKind, LocalDateTime.now(ZoneOffset.UTC));
        return outcome;
    }

    /**
     * 审稿没过：用 code 把「换选题能救」和「改稿能救」分开。
     * 槽位层据此决定重试还是放弃，不必再解析自然语言。
     *
     * <p>message 带上 coreFacts 与问题条目：审稿失败不会留下可发布的版本记录，
     * 日志是唯一的现场，看不出是哪一档失败就没法判断该改稿还是换选题。
     */
    private static HeronBusinessException reviewBlocked(EditorialReviewer.Verdict verdict, String what) {
        String code = verdict.unverifiable() ? "editorial_review_unverifiable"
            : verdict.evidenceProblem() ? "editorial_review_unsupported"
            : "editorial_review_blocked";
        String facts = verdict.coreFacts() == null ? "未标注" : verdict.coreFacts();
        return new HeronBusinessException(409, code,
            what + "（coreFacts=" + facts + "）：" + String.join("；", verdict.blockingNotes()));
    }

    /** 新闻文稿证据审稿依据：只给抓到的证据片段与出处，不给模型自述。 */
    static String evidenceQuotes(JsonNode input) {
        ArrayNode quotes = JsonNodeFactory.instance.arrayNode();
        for (JsonNode item : input.path("evidence").path("items")) {
            ObjectNode quote = quotes.addObject();
            quote.put("title", item.path("title").asString(""));
            quote.put("summary", item.path("summary").asString(""));
            quote.put("sourceUrl", item.path("sourceUrl").asString(""));
            quote.put("fetchedAt", item.path("fetchedAt").asString(""));
        }
        return quotes.toString();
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
    public static DatasetRouter.Route frozenSelection(JsonNode input) {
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
    public static Map<Integer, List<String>> sceneRefs(JsonNode script) {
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
    public static ProductionGate citationGate(JsonNode script, String citationsJson, KnowledgePack pack, int maxVerbatim) {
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
    public static long longestCommonRun(String left, String right) {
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













    // ---------- 外部命令 ----------

    private Path work(ProductionRunVo run) {
        return artifacts.prepareWorkDirectory(run);
    }

    /** 三段视频硬切拼接，原音轨直接复制；AIGC 标签随新容器重新写入。 */


    /** 对压缩音轨做逐包哈希；只有视频重编码时该值才应前后一致。 */




    /** HyperFrames 的 audio clip 必须可读；从旧成片提取临时音轨，最终拼接仍复制旧音轨。 */




    /**
     * 混音定稿：先测后调，混完再复测，不达标就修正增益重来。
     *
     * <p>三步走的原因：配乐过去是固定增益直接叠加，而仓库里 6 首 BGM 自身响度差了 8 dB，
     * 最响的那首在片尾实测压过旁白 1.3 dB；{@code amix normalize=0} 的直接叠加也没有任何
     * 检测会拦住峰值越界。现在按目标响度反算增益，混完复测，超标就处理。
     *
     * <p>为什么必须「混完再测」：EBU R128 的整体响度是门控后的均值，配乐填进旁白的停顿之后，
     * 原来被整段排除的静音变成了 −28 LUFS 的底噪，测得的整体响度会比旁白自身低 2 dB 上下。
     * 只按旁白算增益、成片一定不达标。所以增益以成片的实测值为准来修正。
     *
     * <p>失败分两级：旁白自身不达标是内容主体的问题，直接阻塞出片；
     * 配乐导致超标则去掉配乐重混——音乐是加分项，不该为它卡住一条片子。
     */

    /**
     * 混一次、测一次，不达标就按实测差值修正旁白增益再混。
     *
     * <p>增益与实测响度近似线性（限幅器没介入时），所以第二轮一般就收敛；
     * 限幅器介入后关系会被压平，再多试也上不去，那就该按「旁白不达标」处理。
     */

    /** 混音与 AIGC 元数据一条命令完成；BGM 为空时就是只贴标签。 */




    /**
     * 响度闸：把两侧的实测值都留痕，让人能复核这条片子为什么是现在这个响度。
     */


    /**
     * 选配乐：曲库清单 + 编辑线过滤 + 故事计划情绪节奏加权 + 权重摇号。
     *
     * <p>摇号的种子取自冻结输入，不用 {@code Math.random}：同一个任务重跑必须选到同一首，
     * 否则成片指纹、审稿结论与返工基线三处都会对不上。
     *
     * <p>曲库不可用（没有目录/没有清单/清单写坏）时退化成无配乐，
     * 并把原因写进闸报告——降级要留痕，不能静悄悄。
     */






    // ---------- 变量映射与时间轴补丁 ----------

    /** 稿件 → 变量：只搬文本；时长一律走磁盘补丁，因为根时长编译期就读一次。 */

    /**
     * @param images 场景序号 → 已落到工作目录的相对文件名；没有图的场景不出键，
     *               模板据此决定是否展开图片区，避免留一块空白。
     */

    /**
     * @param declared 模板声明过的变量名；空集表示模板没声明能力，全部输出（旧模板与预览用）。
     *                 非空时只输出声明过的键——多给的变量会被 --strict-variables 判成未声明并中止渲染。
     */

    /**
     * 把稿子里引用的图片落到工作目录。只认稿子里声明的 asset_id → source_url 对应关系，
     * 不扫描正文重抽一遍：那样会和模型写稿时看到的清单不一致，出现「稿子里说的图」和「画面上放的图」不是同一张。
     *
     * <p>取不到的图直接跳过，场景退化成纯文字。一张配图失败不该让整条片子报废。
     */

    /** V5：只解析传入场景；返工未改屏不调用 selector，也不重新下载素材。 */

    /** 可替换的下载边界；生产只接受 HTTP(S)，不跟随重定向，并限制到素材登记的大小。 */








    /** 证据里的图片清单：asset_id → source_url，模型只回 asset_id 时用它补地址。 */


    /** 数据看板变量：沿用文章线文本变量，再补图表类型与整份快照（模板自己解析）。 */



    /**
     * 模板声明过的变量名，取自 index.html 的 data-composition-variables。
     * 读不到就返回空集，交给调用方按「未声明」处理（不因为读不到就拒绝渲染）。
     */

    /** 把真实输入写入工作副本的默认声明，让不支持 variables-file 的 check 也验证同一份内容。 */

    /** 使用配音字幕的真实句界写入时间轴，声明时长只作写稿预算。 */



    /** 模板可能没有这个常驻层（文章模板没有 chart-slot），存在才补时间轴。 */




    /** 模板根目录下的单个模板；key 只允许锁定的字符集，避免拼出目录穿越。 */

    /**
     * Profile 根目录：字幕/封面画布与令牌的真源（导演架构 S0b）。
     * 冻结快照 assets.styleKey 指向风格 id（article/data-board/...）；缺省回退 article（解说线既有令牌）。
     */

    /** 弹药库根目录：镜头配方/风格配方/官方组件的参照资产，与 Profile 根平级（data/creative-knowledge）。目录缺失时返回 null，镜头 Agent 照常创作。 */

    /** 冻结快照 kind → 编辑线（BgmCatalog 按线过滤用），与 NewsProductionDomain.kindOfLine 同一口径。 */









    // ---------- 小工具 ----------


    /** 上一版结果里的 script 必须与已校验产物逐字段完全相等，不能只验证 manifest 自洽。 */






    private static int blankSingleFrame(Path frame) {
        try {
            return ImageChecks.blankCells(ImageIO.read(frame.toFile()), 1, 1);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }


    private static String safeHead(String text) {
        String flat = flat(text);
        return flat.length() > 1400 ? flat.substring(0, 1400) : flat;
    }





    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 无旁白模式：时长按脚本各段 duration_s 之和加结尾估算，缺字段时按字数兜底（中文约 4 字/秒）。 */

    /** 无旁白模式：字幕不来自 TTS，直接用脚本段落文本生成与 TTS 同格式的 VTT。 */


    /** 无旁白模式：静音音轨占位（render 需要 narration.mp3 存在），混音时 BGM 是唯一音源。 */

    private static Path write(Path file, String content) {
        try {
            return Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
    /** 音频渲染委托；保留原入口给流水线和测试。 */
    public SoundCueMixer.Result renderSoundCues(ProductionRunVo run, Path work,
                                                   List<NewsNarrationTiming.Span> timeline,
                                                   JsonNode subtitles, JsonNode script) {
        return new NewsAudioStage(processes, properties).renderSoundCues(run, work, timeline, subtitles, script);
    }

    /** 混音滤镜委托。 */
    public static String mixFilter(String envelope, double voiceGain, double bgmGain, boolean withBgm) {
        return NewsAudioStage.mixFilter(envelope, voiceGain, bgmGain, withBgm);
    }

    /** 配乐包络委托。 */
    public static String bgmEnvelope(NewsNarrationTiming.Span closing) {
        return NewsAudioStage.bgmEnvelope(closing);
    }

    /** 混音委托；保留原入口给流水线和测试。 */
    public void mixTo(ProductionRunVo run, Path work, Path bgm, String envelope,
                      double voiceGain, double bgmGain, Path sfxBed) {
        new NewsAudioStage(processes, properties).mixTo(run, work, bgm, envelope, voiceGain, bgmGain, sfxBed);
    }

    /** 混音委托（带字幕烧录）。 */
    public void mixTo(ProductionRunVo run, Path work, Path bgm, String envelope,
                      double voiceGain, double bgmGain, Path sfxBed, SubtitleBurn.Prepared subtitles) {
        new NewsAudioStage(processes, properties).mixTo(run, work, bgm, envelope, voiceGain, bgmGain, sfxBed, subtitles);
    }

    public static String templateVariables(JsonNode script) {
        return NewsCompositionStage.templateVariables(script);
    }

    public static String templateVariables(JsonNode script, Map<String, String> images) {
        return NewsCompositionStage.templateVariables(script, images);
    }

    public static String templateVariables(JsonNode script, Map<String, String> images, Set<String> declared) {
        return NewsCompositionStage.templateVariables(script, images, declared);
    }

    public static String dataTemplateVariables(JsonNode script, JsonNode dataset) {
        return NewsCompositionStage.dataTemplateVariables(script, dataset);
    }

    public static String dataTemplateVariables(JsonNode script, JsonNode dataset, Set<String> declared) {
        return NewsCompositionStage.dataTemplateVariables(script, dataset, declared);
    }

    public static String dataTemplateVariables(JsonNode script, JsonNode dataset, JsonNode trend, Set<String> declared) {
        return NewsCompositionStage.dataTemplateVariables(script, dataset, trend, declared);
    }

    public static String bindVariablesString(String html, String variablesJson) {
        return NewsCompositionStage.bindVariablesString(html, variablesJson);
    }

    public static String timeCompositionString(String html, JsonNode script, double totalSeconds, String vtt) {
        return NewsCompositionStage.timeCompositionString(html, script, totalSeconds, vtt);
    }

    public static String subtitleJson(String vtt) {
        return NewsCompositionStage.subtitleJson(vtt);
    }

    static String scriptToVtt(JsonNode script, double totalSeconds) {
        return NewsCompositionStage.scriptToVtt(script, totalSeconds);
    }

    static double estimateScriptSeconds(JsonNode script) {
        return NewsCompositionStage.estimateScriptSeconds(script);
    }

    static Set<String> declaredVariables(Path templateDir) {
        return NewsCompositionStage.declaredVariables(templateDir);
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

    NewsDeliveryOrchestrator orchestrator() {
        return new NewsDeliveryOrchestrator(artifacts, processes, properties, newsProperties, stages, shotDirector,
            repairAgent, treatmentDirector, beatAnalysis, renderStage(), new NewsAudioStage(processes, properties),
            assetStage(), directorExecutionStage(), qualityStage(), repairStage());
    }

    public static String coverUrl(long workId, long versionId, String artifactId) {
        return NewsDeliveryOrchestrator.coverUrl(workId, versionId, artifactId);
    }

}
