package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.media.ReferenceCardService;
import org.dromara.heron.video.director.AttentionContract;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.video.director.ShotDirectorAgent;
import org.dromara.heron.domain.creative.*;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.dromara.heron.kernel.visual.VisualRenderer;
import org.dromara.heron.video.media.SubtitleBurn;
import org.dromara.heron.video.quality.QualityReviewer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.domain.creative.CreativeContracts.*;
import static org.dromara.heron.video.pipeline.CreativeShotProduction.findingsForShot;
import static org.dromara.heron.video.pipeline.CreativeShotProduction.withWorld;
import static org.dromara.heron.video.pipeline.DeliveryFiles.*;

/** 确定性逐镜渲染。只组合通过 QA 的 MP4，不能退回占位图。 */
@Slf4j
final class CreativeScenes {

    static final JsonMapper JSON = JsonMapper.builder().build();
    /**
     * 开场审片 REPAIR 时的逐镜返工轮数上限；REJECT 或未点名镜头仍按旧规则中止。
     * 2026-12-02 Golden：计划本身错误（纯文字卡片开场）时 10 轮也不会收敛，磨轮数只是烧钱；
     * 4 轮足够证明「重拍能不能解决」，不能就失败关闭、改计划重跑。
     * 2026-12-02 Golden 重跑 22：开场返工已累积历轮意见（防打地鼠），多两轮让多镜同时返工有收敛机会。
     * 2026-12-03 psychology 第 8 跑：每轮重画仍是随机波动（主体时大时小、跨镜尺度断裂），再给两轮覆盖随机性。
     */
    static final int OPENING_ROUNDS = 8;
    /** 镜头货架 HeronKit：仓库自有的外链脚本，随 gsap 一起复制进每个候选镜头目录（设计见 docs/plans/2026-12-01-shared-drawing-kit-design.md）。 */
    static final String KIT = "vendor/heron-kit.js";
    /** 整片不合格时允许的镜头组返工轮次：只重拍被指出的镜头，不再从头创作。 */
    static final int GROUP_ROUNDS = 2;
    /** 镜头数超过此值时按组审片，一张联系表覆盖太多镜会看不清问题。 */
    private static final int GROUP_SIZE = 4;
    private final ShotDirectorAgent agent;
    private final QualityReviewer reviewer;
    private final VideoRenderStage render;
    private final VideoAudioStage audio;
    /** 指标出口：契约拒绝、修复类别与出片结果都从这里记录；单测默认 noop。 */
    private final RunMetrics metrics;
    private final ReviewMode reviewMode;
    private final CreativeSceneReview sceneReview;
    private final CreativeShotProduction shotProduction;
    /** 评委结论解析失败时的质量类型：技术类失败，不判 PASS，由整片闸失败关闭。 */
    static final String REVIEW_PARSE_FAILED = "review_parse_failed";

    CreativeScenes(ShotDirectorAgent agent, QualityReviewer reviewer, VideoRenderStage render,
                   VideoAudioStage audio, Path references) {
        this(agent, reviewer, render, audio, references, false);
    }

    CreativeScenes(ShotDirectorAgent agent, QualityReviewer reviewer, VideoRenderStage render,
                   VideoAudioStage audio, Path references, boolean resume) {
        this(agent, reviewer, render, audio, references, resume, null);
    }

    /** 参考卡走任务快照；HeronKit 脚本仍从原目录装配。 */
    CreativeScenes(ShotDirectorAgent agent, QualityReviewer reviewer, VideoRenderStage render,
                   VideoAudioStage audio, Path references, boolean resume,
                   Map<String, ReferenceCardService.Card> fileShelf) {
        this(agent, reviewer, render, audio, references, resume, fileShelf, RunMetrics.noop());
    }

    /** 参考卡走任务快照；HeronKit 脚本仍从原目录装配；指标出口可替换为宿主注入的 RunMetrics。 */
    CreativeScenes(ShotDirectorAgent agent, QualityReviewer reviewer, VideoRenderStage render,
                   VideoAudioStage audio, Path references, boolean resume,
                   Map<String, ReferenceCardService.Card> fileShelf, RunMetrics metrics) {
        this(agent, reviewer, render, audio, references, resume, fileShelf, metrics, null);
    }

    /** 可注入共享静态视觉渲染器；未注入时声明了 visualSpec 的镜头记 WARN 后走现有 SceneSpec/HTML 路径。 */
    CreativeScenes(ShotDirectorAgent agent, QualityReviewer reviewer, VideoRenderStage render,
                   VideoAudioStage audio, Path references, boolean resume,
                   Map<String, ReferenceCardService.Card> fileShelf, RunMetrics metrics, VisualRenderer visualRenderer) {
        this(agent, reviewer, render, audio, references, resume, fileShelf, metrics, visualRenderer,
            ReviewMode.AI_VISION);
    }

    /** 带审片模式构造：HUMAN_REVIEW 跳过视觉模型调用，只记确定性技术检查后的待人工审片状态。 */
    CreativeScenes(ShotDirectorAgent agent, QualityReviewer reviewer, VideoRenderStage render,
                   VideoAudioStage audio, Path references, boolean resume,
                   Map<String, ReferenceCardService.Card> fileShelf, RunMetrics metrics, VisualRenderer visualRenderer,
                   ReviewMode reviewMode) {
        this.agent = agent;
        this.reviewer = reviewer;
        this.render = render;
        this.audio = audio;
        this.metrics = metrics == null ? RunMetrics.noop() : metrics;
        this.reviewMode = reviewMode == null ? ReviewMode.AI_VISION : reviewMode;
        this.sceneReview = new CreativeSceneReview(reviewer, this.metrics, this.reviewMode);
        this.shotProduction = new CreativeShotProduction(agent, render, sceneReview, references, resume, fileShelf,
            visualRenderer, this.reviewMode);
    }

    /** 当前实例的审片模式。 */
    ReviewMode reviewMode() {
        return reviewMode;
    }

    record Result(List<Artifact<SceneManifest>> scenes, List<Artifact<QualityReport>> reviews, Map<String, String> sources,
                  Path opening) { }

    /** 跨阶段续跑时保留「审片解析失败」：任何范围没拿到有效裁决，整片都不能以 PASS 收尾。 */
    String reviewParseFailure() {
        return sceneReview.reviewParseFailure();
    }

    void restoreReviewParseFailure(String reason) {
        sceneReview.restoreReviewParseFailure(reason);
    }

    /** 开场阶段结果：已过审镜头、世界锚点与开场试片；后段阶段接着用同一份状态。 */
    record OpeningState(List<ShotPlan> shots, List<ShotPlan> previewShots, List<ShotPlan> tail,
                        List<Artifact<SceneManifest>> scenes, List<Artifact<QualityReport>> reviews,
                        Map<String, String> sources, Map<String, Anchor> anchors, Path opening,
                        OpeningCandidate candidate, String tokens, HeronBusinessException failure) { }

    /** 首段至少 12 秒经审核通过后才投资剩余镜头。 */
    Result produce(ProductionRunVo run, Path work, Path composition, CreativeDirector.Plan plan,
                   CreativeDirector director, JsonNode dataset,
                   Path music, Path sfx, SubtitleBurn.Prepared subtitles) throws IOException {
        OpeningState opening = produceOpening(run, work, composition, plan, director, dataset, music, sfx, subtitles, true);
        return produceScenes(run, work, composition, plan, director, dataset, opening, true);
    }

    /**
     * 开场段：渲染开场镜头、混开场试片并跑开场审片/返工循环。
     *
     * @param keepGoing true 时开场失败也返回状态供后段续跑；false 时直接抛出
     */
    OpeningState produceOpening(ProductionRunVo run, Path work, Path composition, CreativeDirector.Plan plan,
                                CreativeDirector director, JsonNode dataset, Path music, Path sfx,
                                SubtitleBurn.Prepared subtitles, boolean keepGoing) throws IOException {
        OpeningState rendered = renderOpening(run, work, composition, plan, director, dataset, music, sfx, subtitles);
        return reviewOpeningStage(run, work, composition, plan, director, dataset, music, sfx, subtitles,
            rendered, keepGoing);
    }

    /** 开场渲染：拍开场镜头并合成候选，不跑审片；可由 DAG 的 opening.render 单独调用。 */
    OpeningState renderOpening(ProductionRunVo run, Path work, Path composition, CreativeDirector.Plan plan,
                               CreativeDirector director, JsonNode dataset, Path music, Path sfx,
                               SubtitleBurn.Prepared subtitles) throws IOException {
        if (agent == null || !agent.enabled() || reviewer == null) {
            throw new HeronBusinessException(503, "creative_scene_unavailable", "创意镜头阶段要求镜头 Agent 与视觉审稿均可用");
        }
        Path dir = composition.resolve("shots");
        String tokens = shotProduction.prepareWorkspace(composition, dir, plan);
        // 候选镜头在 composition 外独立渲染，通过技术与视觉审片后才进入整片时间轴。
        var storyboard = plan.storyboard();
        List<ShotPlan> shots = storyboard.body().shots();
        List<Artifact<SceneManifest>> scenes = new ArrayList<>();
        List<Artifact<QualityReport>> reviews = new ArrayList<>();
        Map<String, String> sources = new LinkedHashMap<>();
        var previewShots = shots.stream().filter(shot -> shot.startMs() < OPENING_MS).toList();
        // 世界锚点：每个世界第一个过审镜头的样式块与场景，后续同世界镜头沿用其画法。
        var anchors = new java.util.concurrent.ConcurrentHashMap<String, Anchor>();
        for (ShotPlan shot : previewShots) {
            completeShot(run, work, dir, shot, plan, director, dataset, withWorld(tokens, plan, shot), anchors)
                .collect(scenes, reviews, sources);
            rememberAnchor(anchors, shot, sources.get(shot.shotId()));
        }
        var candidate = renderOpeningCandidate(run, work, composition, plan, music, sfx, subtitles, previewShots);
        List<ShotPlan> tail = shots.subList(previewShots.size(), shots.size());
        return new OpeningState(shots, previewShots, tail, scenes, reviews, sources, anchors, candidate.opening(),
            candidate, tokens, null);
    }

    /** 开场审片：消费 {@link #renderOpening} 的候选，跑审片与定点返工。 */
    OpeningState reviewOpeningStage(ProductionRunVo run, Path work, Path composition, CreativeDirector.Plan plan,
                                    CreativeDirector director, JsonNode dataset, Path music, Path sfx,
                                    SubtitleBurn.Prepared subtitles, OpeningState rendered,
                                    boolean keepGoing) throws IOException {
        HeronBusinessException openingFailure = null;
        Path opening;
        try {
            opening = reviewOpeningCandidate(run, work, composition, plan, director, dataset, music, sfx, subtitles,
                rendered.previewShots(), rendered.candidate(), rendered.scenes(), rendered.reviews(), rendered.sources());
        } catch (HeronBusinessException e) {
            if (!keepGoing || Thread.currentThread().isInterrupted()) {
                throw e;
            }
            // 开场没过先别中止：后段镜头照常拍完落盘，下次续跑只重拍开场，不整条重付。
            log.warn("开场审片未通过，继续拍摄后段以便续跑复用：{}", e.getMessage());
            openingFailure = e;
            opening = work.resolve("opening.mp4");
        }
        return new OpeningState(rendered.shots(), rendered.previewShots(), rendered.tail(), rendered.scenes(),
            rendered.reviews(), rendered.sources(), rendered.anchors(), opening, rendered.candidate(),
            rendered.tokens(), openingFailure);
    }

    /**
     * 后段镜头：只拍开场之外的镜头，再合成整片时间轴并落分镜。
     *
     * @param keepGoing true 时开场失败仍先拍完后段再抛出；false 时直接抛出开场失败
     */
    Result produceScenes(ProductionRunVo run, Path work, Path composition, CreativeDirector.Plan plan,
                         CreativeDirector director, JsonNode dataset, OpeningState opening,
                         boolean keepGoing) throws IOException {
        if (opening.failure() != null && !keepGoing) {
            throw opening.failure();
        }
        Path dir = composition.resolve("shots");
        List<ShotPlan> shots = opening.shots();
        List<Artifact<SceneManifest>> scenes = opening.scenes();
        List<Artifact<QualityReport>> reviews = opening.reviews();
        Map<String, String> sources = opening.sources();
        Map<String, Anchor> anchors = opening.anchors();
        List<ShotPlan> tail = opening.tail();
        // tokens 在开场阶段按片级色板和字体拼接过，不是 effectively final；并行任务要用拼接后的那一份。
        String filmTokens = opening.tokens();
        if (!tail.isEmpty()) {
            try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                try {
                    // 两波调度：首波给尚无锚点的世界各拍一镜，第二波等锚点齐了再并行跑其余镜头。
                    var first = firstWave(tail, anchors);
                    var firstIds = first.stream().map(ShotPlan::shotId).collect(java.util.stream.Collectors.toSet());
                    var rest = tail.stream().filter(shot -> !firstIds.contains(shot.shotId())).toList();
                    runWave(pool, first, run, work, dir, plan, director, dataset, filmTokens, anchors, scenes, reviews, sources);
                    runWave(pool, rest, run, work, dir, plan, director, dataset, filmTokens, anchors, scenes, reviews, sources);
                    // 两波完成时间不同，manifests 可能乱序；返工按分镜下标替换，先恢复原序避免错位。
                    var order = new java.util.HashMap<String, Integer>();
                    for (int i = 0; i < shots.size(); i++) {
                        order.put(shots.get(i).shotId(), i);
                    }
                    scenes.sort(java.util.Comparator.comparingInt(scene -> order.get(scene.body().shotId())));
                } finally {
                    pool.shutdownNow();
                }
            }
        }
        if (opening.failure() != null) {
            // 后段已落盘可续跑；开场仍是失败状态，整条片不进入合成与交付。
            writeSceneGaps(work, composition);
            throw opening.failure();
        }
        compose(composition, shots, plan.music().body().durationMs());
        Files.writeString(composition.resolve("storyboard.json"), JSON.writeValueAsString(plan.storyboard()));
        writeSceneGaps(work, composition);
        // 整片与镜头组审片延后到成片混音后（finalReview / repairGroups），这里只交付镜头。
        return new Result(scenes, List.copyOf(reviews), sources, opening.opening());
    }

    /**
     * 开场返工目标：REPAIR 且点名了本段镜头时返回被点名的（按时间轴顺序），否则空列表（含 REJECT 与未点名）。
     *
     * @param previewShots 开场段镜头
     * @param result       开场审片结论
     * @return 要重拍的镜头
     */
    static List<ShotPlan> openingReworkTargets(List<ShotPlan> previewShots, QualityReport result) {
        if (result.verdict() != Verdict.REPAIR) {
            return List.of();
        }
        return previewShots.stream().filter(shot -> result.repairTargets().contains(shot.shotId())).toList();
    }

    /**
     * 开场熔断判据：同一镜连续两轮被同一句「看到」点名，说明重拍没有改变审片看到的事实。
     * findings 格式是 {@code shotId｜看到：事实｜改成：修法｜保留：母题}；只比较「看到」段，忽略改法与保留的措辞变化。
     *
     * @param previous 上一轮审片
     * @param current  本轮审片
     * @return true 表示存在同一镜、同一句「看到」的事实
     */
    static boolean sameOpeningComplaint(QualityReport previous, QualityReport current) {
        if (previous == null || current == null) {
            return false;
        }
        var prior = openingSeen(previous);
        for (String fact : openingSeen(current)) {
            if (prior.contains(fact)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> openingSeen(QualityReport report) {
        var seen = new java.util.ArrayList<String>();
        for (QualityFinding finding : report.findings()) {
            String text = finding.description();
            if (text == null) {
                continue;
            }
            int cut = text.indexOf("｜改成");
            String head = (cut > 0 ? text.substring(0, cut) : text).replaceAll("\\s+", " ").trim();
            if (head.length() > 8) {
                seen.add(head.length() > 160 ? head.substring(0, 160) : head);
            }
        }
        return List.copyOf(seen);
    }

    /** 开场候选：合成试片、版式闸与联络表；审片阶段只消费这份状态。 */
    record OpeningCandidate(Path opening, Path sheet, int columns, int rows, int tileWidth, JsonNode check) { }

    /** 兼容旧调用：渲染开场候选并立刻审片。 */
    Path reviewOpening(ProductionRunVo run, Path work, Path composition, CreativeDirector.Plan plan,
                       CreativeDirector director, JsonNode dataset,
                       Path music, Path sfx, SubtitleBurn.Prepared subtitles, List<ShotPlan> previewShots,
                       List<Artifact<SceneManifest>> scenes, List<Artifact<QualityReport>> reviews,
                       Map<String, String> sources) throws IOException {
        var candidate = renderOpeningCandidate(run, work, composition, plan, music, sfx, subtitles, previewShots);
        return reviewOpeningCandidate(run, work, composition, plan, director, dataset, music, sfx, subtitles,
            previewShots, candidate, scenes, reviews, sources);
    }

    /** 合成已逐镜过审的开场候选并混音，返回联络表；失败时保留已记录的审片报告。 */
    OpeningCandidate renderOpeningCandidate(ProductionRunVo run, Path work, Path composition,
                                            CreativeDirector.Plan plan, Path music, Path sfx,
                                            SubtitleBurn.Prepared subtitles, List<ShotPlan> previewShots) throws IOException {
        compose(composition, previewShots, OPENING_MS);
        JsonNode check = renderCreative(run, work, COMPOSITION_DIR, "opening-raw.mp4");
        requireOpeningLayout(check, "opening");
        Path opening = audio.mixOpening(run, work, OPENING_MS, music, sfx, subtitles);
        var samples = CreativeReview.openingSamples(previewShots);
        int columns = samples.size() <= 12 ? 3 : 4;
        int rows = Math.max(1, Math.ceilDiv(samples.size(), columns));
        int tileWidth = samples.size() > 24 ? 200 : 280;
        Path sheet = render.contactSheet(run, work, opening, work.resolve("opening.png"), samples, columns, rows, tileWidth);
        return new OpeningCandidate(opening, sheet, columns, rows, tileWidth, check);
    }

    /** 开场审片与定点返工；只消费 {@link OpeningCandidate}，不改分镜与镜头产物。 */
    Path reviewOpeningCandidate(ProductionRunVo run, Path work, Path composition, CreativeDirector.Plan plan,
                                CreativeDirector director, JsonNode dataset,
                                Path music, Path sfx, SubtitleBurn.Prepared subtitles, List<ShotPlan> previewShots,
                                OpeningCandidate candidate, List<Artifact<SceneManifest>> scenes,
                                List<Artifact<QualityReport>> reviews, Map<String, String> sources) throws IOException {
        var storyboard = plan.storyboard();
        Path dir = composition.resolve("shots");
        Path opening = candidate.opening();
        Path sheet = candidate.sheet();
        var samples = CreativeReview.openingSamples(previewShots);
        // 确定性注意力契约先于模型审片：承诺/钩子/构图/动作/封面是否跨对象兑现，不依赖评委打分。
        AttentionContract.Result attention = evaluateAttention(plan, previewShots);
        QualityReport result = attention.rejected()
            ? contractReport(attention, previewShots, storyboard.id())
            : sceneReview.review(run, "opening", storyboard.id(), plan, previewShots, sheet, samples, renderedImplementations(scenes));
        if (attention.rejected()) {
            metrics.attentionContractRejected(attention.code(),
                attention.category() == null ? null : attention.category().name());
        }
        sceneReview.recordRepairCategory(result);
        reviews.add(freeze("QualityReport", result, ProductionGates.sha256(sheet), scenes.stream().map(Artifact::id).toList()));
        // 开场不再一票否决：REPAIR 且点名了镜头时只重拍被点名的，重混再审；REJECT 或没点名才中止。
        var production = new Result(scenes, reviews, sources, opening);
        QualityReport previous = result;
        // 历轮意见累积：每轮任务卡只带当轮意见会让导演满足第 N 轮就丢第 N-1 轮，画面在两轮要求间打地鼠。
        var history = new ArrayList<QualityFinding>();
        for (int round = 1; round <= OPENING_ROUNDS; round++) {
            var targets = openingReworkTargets(previewShots, result);
            if (targets.isEmpty()) {
                break;
            }
            String diagnosis = sceneReview.reflectFeedback(run, "opening", result, sheet);
            log.warn("开场审片未过（第 {}/{} 轮），重拍镜头 {}：{}", round, OPENING_ROUNDS,
                targets.stream().map(ShotPlan::shotId).toList(),
                result.findings().stream().map(QualityFinding::description).toList());
            boolean replacedAny = false;
            for (ShotPlan shot : targets) {
                String carried = String.join("\n", findingsForShot(history, shot));
                replacedAny |= shotProduction.rerenderShot(run, work, dir, shot, plan, director, dataset, production, result, reviews, diagnosis, carried);
            }
            history.addAll(result.findings());
            if (!replacedAny) {
                // 一镜都没换成，重混只会得到同一份画面；再送审也只会拿到同一份意见。
                log.warn("开场返工第 {} 轮没有任何镜头替换成功，提前停止重拍", round);
                break;
            }
            compose(composition, previewShots, OPENING_MS);
            JsonNode check = renderCreative(run, work, COMPOSITION_DIR, "opening-raw.mp4");
            requireOpeningLayout(check, "opening round " + round);
            opening = audio.mixOpening(run, work, OPENING_MS, music, sfx, subtitles);
            // 上一轮意见点名了镜内时刻（shotId@atSec）就把它补成联络表取样帧，复审能直接看到那一刻。
            samples = CreativeReview.withFindingTimes(samples, previewShots, result, OPENING_MS);
            int columns = samples.size() <= 12 ? 3 : 4;
            int rows = Math.max(1, Math.ceilDiv(samples.size(), columns));
            int tileWidth = samples.size() > 24 ? 200 : 280;
            // 只重拍点名镜头，但开场闸必须核对这些镜头与未改镜头的接续。
            sheet = render.contactSheet(run, work, opening, work.resolve("opening-" + round + ".png"), samples,
                columns, rows, tileWidth);
            attention = evaluateAttention(plan, previewShots);
            result = attention.rejected()
                ? contractReport(attention, previewShots, storyboard.id())
                : sceneReview.review(run, "opening", storyboard.id(), plan, previewShots, sheet, samples, renderedImplementations(scenes));
            if (attention.rejected()) {
                metrics.attentionContractRejected(attention.code(),
                    attention.category() == null ? null : attention.category().name());
            }
            sceneReview.recordRepairCategory(result);
            reviews.add(freeze("QualityReport", result, ProductionGates.sha256(sheet), scenes.stream().map(Artifact::id).toList()));
            // 熔断：同一镜连续两轮被同一句「看到」点名 = 重拍没有改变审片看到的事实，计划与口径在打架，再拍无益。
            if (sameOpeningComplaint(previous, result)) {
                log.warn("开场熔断：同一镜连续两轮收到相同审片事实，提前停止重拍（第 {}/{} 轮）", round, OPENING_ROUNDS);
                break;
            }
            previous = result;
        }
        log.info("创意开场审片 version={} shots={} verdict={}", run.versionId(),
            previewShots.stream().map(ShotPlan::shotId).toList(), result.verdict());
        // 契约拒绝是确定性硬门：返工预算耗尽后仍不兑现承诺，失败关闭，不把计划级问题留到成片阶段。
        if (attention.rejected()) {
            throw new HeronBusinessException(409, attention.code(),
                "开场注意力契约未通过：" + String.join("；", attention.reasons()));
        }
        // 解析失败已经写成失败报告：镜头与成片继续生产，整片审片会失败关闭，不在这里中止整个题材。
        if (!REVIEW_PARSE_FAILED.equals(result.qualityType())) {
            requireAccepted(result);
        }
        return opening;
    }

    /** HUMAN_REVIEW 的正式结论是待人工审片；AI_VISION 仍只接受视觉 PASS。 */
    private void requireAccepted(QualityReport report) {
        if (report.verdict() == Verdict.PASS
            || (reviewMode == ReviewMode.HUMAN_REVIEW && report.verdict() == Verdict.HUMAN_REVIEW)) {
            return;
        }
        throw new HeronBusinessException(409, "failed_quality", report.qualityType() + " 未过："
            + report.findings().stream().map(QualityFinding::description).toList());
    }

    /** 跑确定性注意力契约；旧片无 HookPlan 时契约直接放行。 */
    private AttentionContract.Result evaluateAttention(CreativeDirector.Plan plan, List<ShotPlan> previewShots) {
        HookPlan hook = plan.direction().creative().body().hookPlan();
        return AttentionContract.check(hook, previewShots, null);
    }

    /** 把契约拒绝写成一份开场 REPAIR 报告：返工目标为全部首镜，进入既有开场返工循环，预算仍由 OPENING_ROUNDS 卡住。 */
    private QualityReport contractReport(AttentionContract.Result contract, List<ShotPlan> previewShots,
                                         String storyboardId) {
        String firstShot = previewShots.stream().map(ShotPlan::shotId).findFirst().orElse(null);
        List<QualityFinding> findings = contract.reasons().stream()
            .map(reason -> new QualityFinding(contract.code(), "MAJOR", reason, firstShot, "attention_contract"))
            .toList();
        List<String> targets = previewShots.stream().map(ShotPlan::shotId).toList();
        return new QualityReport(storyboardId, "opening", Verdict.REPAIR, null, findings, targets);
    }

    /**
     * 开场版式闸：与全片 {@link ProductionGates#visualGate} 同判据，读 node check 的 {@code ok}
     * 与各段 {@code errorCount}，在混音与审片前拦下裁字、遮挡这类版式错误。
     *
     * <p>空白格检查依赖混音后的联络表，开场不在这里判；全片 visualGate 仍会覆盖成片。
     *
     * @param check 开场 composition 的 node check JSON
     * @param scope 失败定位（opening / opening round N）
     */
    private static void requireOpeningLayout(JsonNode check, String scope) {
        int errors = ProductionGates.checkErrors(check);
        boolean ok = check.path("ok").asBoolean(false);
        if (ok && errors == 0) {
            return;
        }
        var failing = layoutFailures(check);
        throw new HeronBusinessException(409, "creative_layout_invalid",
            scope + "：版式闸未过（check.ok=" + ok + "，errors=" + errors
                + (failing.isEmpty() ? "" : "，" + String.join(" ", failing)) + "）");
    }

    /** 版式检查里有错误计数的分项（如 {@code layout=2}）；没有检查结果时为空。 */
    static List<String> layoutFailures(JsonNode check) {
        var failing = new ArrayList<String>();
        if (check == null) {
            return failing;
        }
        for (String section : List.of("lint", "runtime", "layout", "contrast", "craft", "audio")) {
            int count = check.path(section).path("errorCount").asInt(0);
            if (count > 0) {
                failing.add(section + "=" + count);
            }
        }
        return failing;
    }

    private record CompletedShot(Artifact<SceneManifest> manifest, String source, List<Artifact<QualityReport>> reviews) {
        void collect(List<Artifact<SceneManifest>> manifests, List<Artifact<QualityReport>> allReviews,
                     Map<String, String> sources) {
            manifests.add(manifest);
            allReviews.addAll(reviews);
            sources.put(manifest.body().shotId(), source);
        }
    }

    private CompletedShot completeShot(ProductionRunVo run, Path work, Path dir, ShotPlan shot,
                                       CreativeDirector.Plan plan, CreativeDirector director, JsonNode dataset,
                                       String tokens, Map<String, Anchor> anchors) throws IOException {
        var reviews = new ArrayList<Artifact<QualityReport>>();
        var manifest = shotProduction.produceShot(run, work, dir, shot, plan, director, dataset, tokens, anchors, reviews);
        return new CompletedShot(manifest, Files.readString(dir.resolve(shot.shotId() + ".html")), reviews);
    }

    /** 一波镜头并行拍摄并落库；过审镜头的世界锚点就地登记，下一波即可引用。 */
    private void runWave(java.util.concurrent.ExecutorService pool, List<ShotPlan> wave, ProductionRunVo run, Path work,
                         Path dir, CreativeDirector.Plan plan, CreativeDirector director, JsonNode dataset,
                         String tokens, Map<String, Anchor> anchors, List<Artifact<SceneManifest>> scenes,
                         List<Artifact<QualityReport>> reviews, Map<String, String> sources) throws IOException {
        var pending = wave.stream().map(shot -> pool.submit(() ->
            completeShot(run, work, dir, shot, plan, director, dataset, withWorld(tokens, plan, shot), anchors))).toList();
        for (int i = 0; i < pending.size(); i++) {
            awaitShot(pending.get(i)).collect(scenes, reviews, sources);
            rememberAnchor(anchors, wave.get(i), sources.get(wave.get(i).shotId()));
        }
    }

    private static void rememberAnchor(Map<String, Anchor> anchors, ShotPlan shot, String source) {
        anchors.putIfAbsent(shot.world(), anchor(shot.world(), shot, source));
    }

    /** 世界锚点：worldId、产生它的已过审镜头、截断后的样式与场景文本。 */
    record Anchor(String worldId, String shotId, String value) { }

    /** 锚点上限：HTML 镜头最多 400 行，整文件塞进任务卡会挤占审片反馈的上下文。 */
    static final int ANCHOR_BUDGET = 4000;

    /**
     * 从已过审镜头提取世界锚点：该镜 HTML 的 &lt;style&gt; 块加声明式场景 JSON，截断到预算。
     *
     * @param worldId 世界 id
     * @param shot    已过审镜头（取其 scene 的 JSON）
     * @param source  该镜交付的 HTML 源码
     * @return 锚点记录
     */
    static Anchor anchor(String worldId, ShotPlan shot, String source) {
        StringBuilder value = new StringBuilder();
        if (source != null) {
            java.util.regex.Matcher style = java.util.regex.Pattern.compile("(?s)<style>.*?</style>")
                .matcher(source);
            if (style.find()) {
                value.append(style.group());
            }
        }
        if (shot.scene() != null) {
            if (!value.isEmpty()) {
                value.append('\n');
            }
            value.append("scene-spec:").append(JSON.writeValueAsString(shot.scene()));
        }
        String text = value.toString();
        return new Anchor(worldId, shot.shotId(), text.length() > ANCHOR_BUDGET ? text.substring(0, ANCHOR_BUDGET) : text);
    }

    /**
     * 首波镜头：尚无锚点的世界各取顺序第一镜；已有锚点的世界留给第二波，让它们能引用锚点样式。
     *
     * @param tail    尾段镜头（顺序稳定）
     * @param anchors 已登记锚点
     * @return 首波镜头列表
     */
    static List<ShotPlan> firstWave(List<ShotPlan> tail, Map<String, Anchor> anchors) {
        var picked = new java.util.HashSet<String>();
        return tail.stream().filter(shot -> !anchors.containsKey(shot.world()) && picked.add(shot.world())).toList();
    }

    /** 同世界后续镜头的锚点指令：点名已过审镜头并要求沿用其类名、渐变、阴影与母题画法；无锚点或不同世界返回空串。 */
    static String anchorLine(Map<String, Anchor> anchors, ShotPlan shot) {
        Anchor anchor = anchors.get(shot.world());
        if (anchor != null && !anchor.value().isBlank()) {
            return "。同世界已过审镜头 " + anchor.shotId() + " 的样式如下，沿用其类名、渐变、阴影与母题画法，不要另起一套："
                + anchor.value();
        }
        // 新世界还没有锚点：沿用最近已过审镜头的母题几何，只换配色——否则每个新世界都会重新发明一套画法，整片母题漂移。
        anchor = anchors.values().stream().filter(value -> !value.value().isBlank()).findFirst().orElse(null);
        if (anchor == null) {
            return "";
        }
        return "。本镜进入新色彩世界：母题几何沿用已过审镜头 " + anchor.shotId()
            + " 的画法（同一形状、同一比例关系），只把配色换成当前世界的 --bg/--fg/--accent，样式如下："
            + anchor.value();
    }

    private static CompletedShot awaitShot(java.util.concurrent.Future<CompletedShot> future) throws IOException {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HeronBusinessException(409, "creative_render_interrupted", "等待镜头时任务已取消", e);
        } catch (java.util.concurrent.ExecutionException e) {
            switch (e.getCause()) {
                case IOException io -> throw io;
                case RuntimeException runtime -> throw runtime;
                case Error error -> throw error;
                default -> throw new IOException("并行镜头未完成", e.getCause());
            }
        }
    }

    /**
     * 汇总本片回落镜头到 {@code scene-gaps.json}：扫描 staging 下每镜的缺口记录，按 shotId 排序。
     * 写失败只告警，不影响出片；golden 登记用它算回落率。
     *
     * @param work        本次运行工作目录
     * @param composition 合成产物目录
     */
    private static void writeSceneGaps(Path work, Path composition) {
        try {
            var gaps = new ArrayList<JsonNode>();
            Path staging = work.resolve("creative-staging");
            if (Files.isDirectory(staging)) {
                try (var dirs = Files.list(staging)) {
                    for (Path dir : dirs.sorted().toList()) {
                        Path gap = dir.resolve("scene-gap.json");
                        if (Files.isRegularFile(gap)) {
                            gaps.add(JSON.readTree(Files.readString(gap)));
                        }
                    }
                }
            }
            Files.writeString(composition.resolve("scene-gaps.json"), JSON.writeValueAsString(gaps));
            if (!gaps.isEmpty()) {
                log.info("声明式场景回落汇总 gaps={} path={}", gaps.size(), composition.resolve("scene-gaps.json"));
            }
        } catch (Exception e) {
            log.warn("声明式场景回落汇总不可写，忽略：{}", e.toString());
        }
    }

    QualityReport finalReview(ProductionRunVo run, CreativeDirector.Plan plan, Path sheet,
                              List<DirectorVisualRework.Sample> samples) {
        return sceneReview.finalReview(run, plan, sheet, samples);
    }

    /** 整片审片；运动曲线随输入进评委，缺省时与旧调用一致。 */
    QualityReport finalReview(ProductionRunVo run, CreativeDirector.Plan plan, Path sheet,
                              List<DirectorVisualRework.Sample> samples, JsonNode motionProfile) {
        return sceneReview.finalReview(run, plan, sheet, samples, motionProfile);
    }

    record RepairBatch(List<Artifact<QualityReport>> reviews, int replaced) { }

    /**
     * 每组逐镜前、中、后取样，只有明确点名并通过复检的候选镜头进入时间轴。
     * 整片 REPAIR 点名的镜头直接进入返工（携带整片意见原文），不再等小组重审一遍——
     * psychology 第 12 跑里 s13 所在小组已 PASS，整片因 s13 结尾不过，返工却看不到整片意见。
     */
    RepairBatch repairGroups(ProductionRunVo run, Path work, Path composition, CreativeDirector.Plan plan,
                             CreativeDirector director, JsonNode dataset, Result production, Path finalFile, int round,
                             QualityReport fullFilm) throws IOException {
        List<Artifact<QualityReport>> extra = new ArrayList<>();
        List<ShotPlan> shots = plan.storyboard().body().shots();
        Path shotDir = composition.resolve("shots");
        int replaced = 0;
        // 整片意见常只写 findings 行首的镜头、不填 repairTargets，两种定位都要认。
        var namedIds = new java.util.HashSet<String>(fullFilm == null ? List.of() : fullFilm.repairTargets());
        if (fullFilm != null) {
            fullFilm.findings().stream().map(QualityFinding::affectedShotId).filter(java.util.Objects::nonNull)
                .forEach(namedIds::add);
        }
        List<ShotPlan> named = shots.stream().filter(shot -> namedIds.contains(shot.shotId())).toList();
        if (!named.isEmpty()) {
            String diagnosis = sceneReview.reflectFeedback(run, "full-film", fullFilm, null);
            for (ShotPlan shot : named) {
                if (shotProduction.rerenderShot(run, work, shotDir, shot, plan, director, dataset, production, fullFilm, extra, diagnosis, null)) {
                    replaced++;
                }
            }
            return new RepairBatch(List.copyOf(extra), replaced);
        }
        for (int start = 0; start < shots.size(); start += GROUP_SIZE) {
            var group = shots.subList(start, Math.min(start + GROUP_SIZE, shots.size()));
            var samples = CreativeReview.samples(group, 0, group.getLast().endMs(), 3);
            String groupId = "g" + (start / GROUP_SIZE + 1);
            Path sheet = render.contactSheet(run, work, finalFile, work.resolve("repair-" + round + "-" + groupId + ".png"),
                samples, 3, group.size(), 240);
            var reviewed = sceneReview.review(run, "shot-group", groupId, plan, group, sheet, samples, Map.of());
            extra.add(freeze("QualityReport", reviewed, ProductionGates.sha256(sheet), List.of(plan.storyboard().id())));
            // 解析失败已经写成失败报告：不在这里中止，继续审其余组，整片审片会失败关闭。
            if (reviewed.verdict() == Verdict.REJECT && !REVIEW_PARSE_FAILED.equals(reviewed.qualityType())) {
                requirePass(reviewed);
            }
            if (reviewed.verdict() == Verdict.REPAIR) {
                String diagnosis = sceneReview.reflectFeedback(run, "shot-group", reviewed, sheet);
                for (ShotPlan shot : group) {
                    if (reviewed.repairTargets().contains(shot.shotId())
                        && shotProduction.rerenderShot(run, work, shotDir, shot, plan, director, dataset, production, reviewed, extra, diagnosis, null)) {
                        replaced++;
                    }
                }
            }
        }
        return new RepairBatch(List.copyOf(extra), replaced);
    }

    /** 开场取实际已交付的实现，不能用原分镜的 scene 字段猜测。 */
    private static Map<String, String> renderedImplementations(List<Artifact<SceneManifest>> scenes) {
        return scenes.stream().map(Artifact::body).collect(java.util.stream.Collectors.toMap(
            SceneManifest::shotId, SceneManifest::implementationType));
    }

    /** 审片要按实际渲染方式给标准：计划里带 scene 不代表这一版真是声明式（第 2–4 次尝试走 HTML）。 */
    static String implementation(ShotPlan shot, Map<String, String> rendered) {
        return rendered.getOrDefault(shot.shotId(), shot.scene() == null ? "HTML" : "SCENE_SPEC");
    }

    QualityReport reviewWithRetry(ProductionRunVo run, String scope, String target, List<ShotPlan> shots,
                                  Path sheet, List<ReviewFrame> frames, String input) {
        return sceneReview.reviewWithRetry(run, scope, target, shots, sheet, frames, input);
    }

    static void requirePass(QualityReport report) {
        if (report.verdict() != Verdict.PASS) {
            throw new HeronBusinessException(409, "failed_quality", report.qualityType() + " 未过："
                + report.findings().stream().map(QualityFinding::description).toList());
        }
    }

    /** 任务卡只保留本镜引用的母题；没引用就给空列表，镜头不必硬画。 */
    static VisualBible forShots(VisualBible visual, List<ShotPlan> shots) {
        var cited = shots.stream().flatMap(shot -> shot.motifRefs().stream()).collect(java.util.stream.Collectors.toSet());
        var motifs = visual.motifs().stream().filter(motif -> cited.contains(motif.id())).toList();
        return motifs.size() == visual.motifs().size() ? visual : visual.withMotifs(motifs);
    }

    static String motifLine(VisualBible visual, ShotPlan shot) {
        return CreativeShotProduction.motifLine(visual, shot);
    }

    static String reworkNotes(List<String> failures) {
        return CreativeShotProduction.reworkNotes(failures);
    }

    /** 上一版产物：HTML 正文 + 它自己留下的谱系。两者一起决定返工送什么，不靠猜。 */
    record RepairSource(String html, CreativeSceneCompiler.Provenance provenance) { }

    static int repairSourceLimit(RepairSource source, ShotPlan shot) {
        return CreativeShotProduction.repairSourceLimit(source, shot);
    }

    static String repairBase(RepairSource source, ShotPlan shot) {
        return CreativeShotProduction.repairBase(source, shot);
    }

    JsonNode renderCreative(ProductionRunVo run, Path work, String composition, String output) {
        return shotProduction.renderCreative(run, work, composition, output);
    }

    private static void compose(Path composition, List<ShotPlan> shots, int duration) throws IOException {
        Files.writeString(composition.resolve("index.html"), CreativeTimeline.html(shots, duration));
        Files.writeString(composition.resolve("index.motion.json"), JSON.writeValueAsString(Map.of("duration", duration / 1000.0,
            "assertions", List.of(Map.of("kind", "appearsBy", "selector", "#aigc-badge", "bySec", .2),
                Map.of("kind", "staysInFrame", "selector", "#aigc-badge")))));
    }
}
