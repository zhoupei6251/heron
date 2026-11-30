package org.dromara.heron.service.impl.shared.production;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.agentscope.agent.ShotDirectorAgent;
import org.dromara.heron.agentscope.research.ResearchBudget;
import org.dromara.heron.agentscope.toolkit.ShotRenderTools;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.bo.ProductionProcessBo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.service.impl.shared.media.SubtitleBurn;
import org.dromara.heron.service.impl.shared.quality.QualityReviewer;
import org.dromara.heron.service.impl.shared.quality.VideoSignalCheck;
import org.dromara.heron.service.impl.shared.support.ModelJson;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.dromara.heron.domain.CreativeContracts.*;
import static org.dromara.heron.service.impl.shared.production.DeliveryFiles.*;
import static org.dromara.heron.service.impl.shared.production.NewsRenderStage.relative;

/** 确定性逐镜渲染。只组合通过 QA 的 MP4，不能退回占位图。 */
@Slf4j
final class CreativeScenes {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final int OPENING_MS = 12_000;
    private static final int ATTEMPTS = 4;
    /** 整片不合格时允许的镜头组返工轮次：只重拍被指出的镜头，不再从头创作。 */
    static final int GROUP_ROUNDS = 2;
    /** 镜头数超过此值时按组审片，一张联系表覆盖太多镜会看不清问题。 */
    private static final int GROUP_SIZE = 4;
    private final ShotDirectorAgent agent;
    private final QualityReviewer reviewer;
    private final NewsRenderStage render;
    private final NewsAudioStage audio;
    private final Path references;

    CreativeScenes(ShotDirectorAgent agent, QualityReviewer reviewer, NewsRenderStage render,
                   NewsAudioStage audio, Path references) {
        this.agent = agent;
        this.reviewer = reviewer;
        this.render = render;
        this.audio = audio;
        this.references = references;
    }

    record Result(List<Artifact<SceneManifest>> scenes, List<Artifact<QualityReport>> reviews, Map<String, String> sources,
                  Path opening) { }
    /** 首段至少 12 秒经审核通过后才投资剩余镜头。 */
    Result produce(ProductionRunVo run, Path work, Path composition, CreativeDirector.Plan plan, JsonNode dataset,
                   Path music, Path sfx, SubtitleBurn.Prepared subtitles) throws IOException {
        if (agent == null || !agent.enabled() || reviewer == null) {
            throw new HeronBusinessException(503, "creative_scene_unavailable", "创意镜头阶段要求镜头 Agent 与视觉审稿均可用");
        }
        Path dir = composition.resolve("shots");
        Files.createDirectories(dir.resolve("fonts"));
        Files.createDirectories(dir.resolve("vendor"));
        Files.copy(composition.resolve(ProfileRegistry.FONT), dir.resolve(ProfileRegistry.FONT));
        Files.copy(composition.resolve(ProfileRegistry.GSAP), dir.resolve(ProfileRegistry.GSAP));
        String tokens = Files.readString(composition.resolve("tokens.css"));
        // HyperFrames 要求每个命名字体都有 @font-face；Profile 的 tokens.css 只声明变量，不声明字体文件。
        if (!tokens.contains("@font-face")) {
            tokens += "\n@font-face{font-family:\"Noto Sans SC\";src:url(\"fonts/NotoSansSC-Regular.otf\") format(\"opentype\");font-weight:400;font-style:normal;}\n";
        }
        var colors = java.util.regex.Pattern.compile("#[0-9a-fA-F]{6}\\b").matcher(plan.visual().body().palette()).results()
            .limit(3).map(java.util.regex.MatchResult::group).toList();
        if (colors.size() == 3) {
            tokens += "\n:root{--bg:" + colors.get(0) + ";--fg:" + colors.get(1) + ";--accent:" + colors.get(2) + ";}\n";
        }
        Files.writeString(dir.resolve("tokens.css"), tokens);
        // 单镜校验/渲染放进独立项目目录：同一目录同时有 s1.html 与 index.html 会被判为多个根组合。
        Path stage = dir.resolve("_stage");
        Files.createDirectories(stage.resolve("fonts"));
        Files.createDirectories(stage.resolve("vendor"));
        Files.copy(dir.resolve(ProfileRegistry.FONT), stage.resolve(ProfileRegistry.FONT));
        Files.copy(dir.resolve(ProfileRegistry.GSAP), stage.resolve(ProfileRegistry.GSAP));
        Files.writeString(stage.resolve("tokens.css"), tokens);
        var storyboard = plan.storyboard();
        List<ShotPlan> shots = storyboard.body().shots();
        List<Artifact<SceneManifest>> scenes = new ArrayList<>();
        List<Artifact<QualityReport>> reviews = new ArrayList<>();
        Map<String, String> sources = new LinkedHashMap<>();
        Path opening = null;
        for (ShotPlan shot : shots) {
            var scene = produceShot(run, work, dir, shot, plan, dataset, tokens, reviews);
            scenes.add(scene);
            sources.put(shot.shotId(), Files.readString(dir.resolve(shot.shotId() + ".html")));
            if (opening == null && shot.endMs() >= OPENING_MS) {
                compose(composition, shots, OPENING_MS);
                render.checkComposition(run, work, COMPOSITION_DIR);
                render.render(run, work, false, COMPOSITION_DIR, "opening-raw.mp4");
                opening = audio.mixOpening(run, work, OPENING_MS, music, sfx, subtitles);
                Path sheet = sheet(run, work, opening, work.resolve("opening.png"), OPENING_MS);
                var result = review(run, "opening", storyboard.id(), plan, shots.stream().filter(s -> s.startMs() < OPENING_MS).toList(), sheet);
                reviews.add(freeze("QualityReport", result, ProductionGates.sha256(sheet), scenes.stream().map(Artifact::id).toList()));
                requirePass(result);
            }
        }
        compose(composition, shots, plan.music().body().durationMs());
        Files.writeString(composition.resolve("storyboard.json"), JSON.writeValueAsString(storyboard));
        // 整片与镜头组审片延后到成片混音后（finalReview / repairGroups），这里只交付镜头。
        return new Result(List.copyOf(scenes), List.copyOf(reviews), Map.copyOf(sources), opening);
    }

    private Artifact<SceneManifest> produceShot(ProductionRunVo run, Path work, Path dir, ShotPlan shot,
                                                CreativeDirector.Plan plan, JsonNode dataset, String tokens,
                                                List<Artifact<QualityReport>> reviews) throws IOException {
        String feedback = "";
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                return attemptShot(run, work, dir, shot, plan, dataset, tokens, feedback, attempt, reviews);
            } catch (HeronBusinessException e) {
                if (Thread.currentThread().isInterrupted() || "creative_shot_rejected".equals(e.getCode())) {
                    throw e;
                }
                feedback = e.getMessage();
                log.warn("创意镜头返工: version={} shot={} attempt={} code={} reason={}", run.versionId(), shot.shotId(),
                    attempt, e.getCode(), e.getMessage());
                var failed = new QualityReport(shot.shotId(), "technical", Verdict.REPAIR, null,
                    List.of(new QualityFinding(e.getCode(), "MAJOR", feedback, shot.shotId(), "render")), List.of(shot.shotId()));
                reviews.add(freeze("QualityReport", failed, Integer.toString(attempt), List.of(plan.storyboard().id())));
            }
        }
        throw new HeronBusinessException(409, "failed_quality", "镜头 " + shot.shotId() + " 返工预算耗尽：" + feedback);
    }

    /** 一次完整尝试：技术检查 + 单镜审片；技术或视觉未过都抛出，由调用方决定是否再拍。 */
    private Artifact<SceneManifest> attemptShot(ProductionRunVo run, Path work, Path dir, ShotPlan shot,
                                                CreativeDirector.Plan plan, JsonNode dataset, String tokens,
                                                String feedback, int attempt, List<Artifact<QualityReport>> reviews) {
        Path html = dir.resolve(shot.shotId() + ".html");
        Path clip = dir.resolve(shot.shotId() + ".mp4");
        Path frameSheet = dir.resolve(shot.shotId() + ".png");
        int duration = shot.endMs() - shot.startMs();
        String brief = brief(plan, List.of(shot));
        // 任务卡直接进目标，省掉一次“读任务卡”往返：单镜最多四次模型调用，往返越少越不容易撞超时。
        String goal = "Vibe 无旁白。Java 会按计划烧字幕，不要重复铺同一整句。镜头本地时刻 = 全片 timeMs 减 startMs。"
            + "镜头 ID=" + shot.shotId() + "，时长=" + duration / 1000.0 + "秒；只用任务卡中的事实，局部 CSS 用片级令牌。"
            + "任务卡：" + brief + "。先直接调用 write_shot_html 交付一版完整 HTML（哪怕粗糙），"
            + "需要参考卡再读一张并覆盖重写；回复文本不算交付。HTML 控制在 400 行以内，CSS 用令牌、不写注释。";
        try {
            Files.deleteIfExists(html);
            Files.deleteIfExists(clip);
        } catch (IOException e) {
            throw new HeronBusinessException(503, "creative_scene_io", "镜头工作文件不可清理", e);
        }
        // 单镜要读完任务卡、最多一张参考卡，再写一整份 HTML；40k token 会在写回前就耗尽预算。
        var budget = new ResearchBudget(8, 160_000, Duration.ofSeconds(300), Clock.systemUTC(), null);
        var tools = new ShotRenderTools(dir, dataset, Map.of("canvas", "1080x1920", "durationMs", duration), tokens,
            brief, shot.shotId(), budget, references);
        if (!agent.direct(run, tools, goal + feedback, html, budget)) {
            throw new HeronBusinessException(409, "creative_scene_missing", "镜头 Agent 未交付代码");
        }
        Path stage = dir.resolve("_stage");
        try {
            // 每个镜头复制到唯一项目目录再检查/渲染，避免与其它镜头的 HTML 并列为多个根组合。
            Files.copy(html, stage.resolve("index.html"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new HeronBusinessException(503, "creative_scene_io", "镜头入口文件不可写", e);
        }
        render.checkComposition(run, work, relative(work, stage));
        render.render(run, work, false, relative(work, stage), relative(work, clip));
        double seconds = render.probeDuration(run, clip);
        if (Math.abs(seconds - duration / 1000.0) > .05) {
            throw new HeronBusinessException(409, "creative_scene_duration", "本镜成片时长与分镜相差超过一帧");
        }
        var motion = VideoSignalCheck.run(render.processes, run, work, relative(work, clip), seconds);
        if (!motion.black().isEmpty() || motion.longestFreeze() > 3) {
            throw new HeronBusinessException(409, "creative_scene_motion", "镜头存在黑场或超过 3 秒静止");
        }
        sheet(run, work, clip, frameSheet, duration);
        var manifest = freeze("SceneManifest", new SceneManifest(shot.shotId(), "HTML", "shots/" + shot.shotId() + ".html",
            "shot", List.of(), shot.assetRefs(), ProductionGates.sha256(html), duration, attempt, "rendered"),
            DigestUtil.sha256Hex(tokens + brief), List.of(plan.storyboard().id()));
        var reviewed = review(run, "shot", shot.shotId(), plan, List.of(shot), frameSheet);
        reviews.add(freeze("QualityReport", reviewed, ProductionGates.sha256(frameSheet), List.of(manifest.id())));
        if (reviewed.verdict() == Verdict.PASS) {
            return manifest;
        }
        if (reviewed.verdict() == Verdict.REJECT) {
            throw new HeronBusinessException(409, "creative_shot_rejected", "镜头 " + shot.shotId() + " 被审片拒绝："
                + reviewed.findings().stream().map(QualityFinding::description).toList());
        }
        throw new HeronBusinessException(409, "failed_quality", "镜头 " + shot.shotId() + " 视觉审片未过："
            + reviewed.findings().stream().map(QualityFinding::description).toList());
    }

    QualityReport finalReview(ProductionRunVo run, CreativeDirector.Plan plan, Path sheet) {
        return review(run, "full-film", plan.storyboard().id(), plan, plan.storyboard().body().shots(), sheet);
    }

    /**
     * 整片不合格时按镜头组定位再返工：镜头多则先分小段审片，只重拍被指出的组；
     * 每轮重渲后整片复检，最多 {@link #GROUP_ROUNDS} 轮。返回追加的审片记录。
     */
    List<Artifact<QualityReport>> repairGroups(ProductionRunVo run, Path work, Path composition, CreativeDirector.Plan plan,
                                               JsonNode dataset, List<Artifact<SceneManifest>> scenes, Map<String, String> sources,
                                               QualityReport full, Path finalFile) {
        List<Artifact<QualityReport>> extra = new ArrayList<>();
        if (full.verdict() == Verdict.PASS) {
            return extra;
        }
        List<ShotPlan> shots = plan.storyboard().body().shots();
        Path shotDir = composition.resolve("shots");
        int totalMs = plan.music().body().durationMs();
        if (shots.size() > GROUP_SIZE) {
            for (int start = 0; start < shots.size(); start += GROUP_SIZE) {
                List<ShotPlan> group = shots.subList(start, Math.min(start + GROUP_SIZE, shots.size()));
                Path groupSheet = sheet(run, work, finalFile, work.resolve("group-" + (start / GROUP_SIZE) + ".png"), totalMs);
                QualityReport reviewed = review(run, "shot-group", "g" + (start / GROUP_SIZE + 1), plan, group, groupSheet);
                extra.add(freeze("QualityReport", reviewed, ProductionGates.sha256(groupSheet), List.of(plan.storyboard().id())));
                if (reviewed.verdict() == Verdict.REPAIR) {
                    Set<String> targets = new HashSet<>(reviewed.repairTargets());
                    if (targets.isEmpty()) {
                        group.forEach(shot -> targets.add(shot.shotId()));
                    }
                    for (ShotPlan shot : group) {
                        if (targets.contains(shot.shotId())) {
                            rerenderShot(run, work, shotDir, shot, plan, dataset, sources, scenes,
                                reviewed.findings().stream().map(QualityFinding::description).toList());
                        }
                    }
                }
            }
        } else {
            for (ShotPlan shot : shots) {
                Path shotSheet = sheet(run, work, shotDir.resolve(shot.shotId() + ".mp4"),
                    work.resolve(shot.shotId() + "-repair.png"), shot.endMs() - shot.startMs());
                QualityReport reviewed = review(run, "shot", shot.shotId(), plan, List.of(shot), shotSheet);
                extra.add(freeze("QualityReport", reviewed, ProductionGates.sha256(shotSheet), List.of(plan.storyboard().id())));
                if (reviewed.verdict() == Verdict.REPAIR) {
                    rerenderShot(run, work, shotDir, shot, plan, dataset, sources, scenes,
                        reviewed.findings().stream().map(QualityFinding::description).toList());
                }
            }
        }
        if (!extra.isEmpty()) {
            try {
                compose(composition, shots, totalMs);
            } catch (IOException e) {
                throw new HeronBusinessException(503, "creative_scene_io", "镜头组返工后无法重写时间轴", e);
            }
        }
        return extra;
    }

    /** 用同一镜头预算重拍一次，替换场景清单与源码留档；失败保留上一版，整片复检会再次判它。 */
    private void rerenderShot(ProductionRunVo run, Path work, Path dir, ShotPlan shot, CreativeDirector.Plan plan,
                              JsonNode dataset, Map<String, String> sources, List<Artifact<SceneManifest>> scenes,
                              List<String> findings) {
        try {
            String tokens = Files.readString(dir.resolve("tokens.css"));
            Artifact<SceneManifest> previous = scenes.stream().filter(scene -> scene.body().shotId().equals(shot.shotId()))
                .reduce((first, second) -> second).orElseThrow();
            int attempt = previous.body().attempt() + 1;
            var manifest = attemptShot(run, work, dir, shot, plan, dataset, tokens,
                "；整片审片意见：" + String.join("；", findings), attempt, new ArrayList<>());
            scenes.removeIf(scene -> scene.body().shotId().equals(shot.shotId()));
            scenes.add(manifest);
            sources.put(shot.shotId(), Files.readString(dir.resolve(shot.shotId() + ".html")));
        } catch (IOException | RuntimeException e) {
            log.warn("镜头组返工未完成，保留上一版 shot={} version={}：{}", shot.shotId(), run.versionId(), e.toString());
        }
    }

    private QualityReport review(ProductionRunVo run, String scope, String target, CreativeDirector.Plan plan,
                                 List<ShotPlan> shots, Path sheet) {
        String raw = reviewer.reviewCreativeFrames(run, scope, brief(plan, shots), sheet);
        try {
            JsonNode node = JSON.readTree(ModelJson.unwrap(raw));
            Verdict verdict = Verdict.valueOf(node.path("verdict").asString(""));
            double score = node.path("score").asDouble(-1);
            JsonNode issues = node.path("findings");
            if (!node.path("score").isNumber() || !(score >= 0 && score <= 100) || !issues.isArray()
                || (verdict == Verdict.PASS && (score < 80 || !issues.isEmpty())) || (verdict != Verdict.PASS && issues.isEmpty())) {
                throw new IllegalArgumentException("verdict/score/findings 不一致");
            }
            List<QualityFinding> findings = new ArrayList<>();
            for (JsonNode issue : issues) {
                String text = issue.asString("").strip();
                if (!issue.isString() || text.isEmpty()) {
                    throw new IllegalArgumentException("问题描述为空");
                }
                findings.add(new QualityFinding("creative_visual", "MAJOR", text.substring(0, Math.min(300, text.length())),
                    "shot".equals(scope) ? target : null, sheet.getFileName().toString()));
            }
            return new QualityReport(target, scope, verdict, score, findings,
                verdict == Verdict.REPAIR && "shot".equals(scope) ? List.of(target) : List.of());
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "creative_review_invalid", scope + "：视觉质量结论不合法", e);
        }
    }

    static void requirePass(QualityReport report) {
        if (report.verdict() != Verdict.PASS) {
            throw new HeronBusinessException(409, "failed_quality", report.qualityType() + " 未过："
                + report.findings().stream().map(QualityFinding::description).toList());
        }
    }

    private static String brief(CreativeDirector.Plan plan, List<ShotPlan> shots) {
        var refs = shots.stream().flatMap(s -> s.evidenceRefs().stream()).collect(java.util.stream.Collectors.toSet());
        return JSON.writeValueAsString(Map.of("story", plan.direction().creative().body(), "visual", plan.visual().body(),
            "facts", plan.direction().knowledge().body().facts().stream().filter(f -> refs.contains(f.id())).toList(), "shots", shots));
    }

    private Path sheet(ProductionRunVo run, Path work, Path clip, Path target, int duration) {
        int frames = Math.max(3, duration * 30 / 1000);
        int lead = frames / 6;
        String filter = "select=eq(n\\," + lead + ")+eq(n\\," + frames / 2 + ")+eq(n\\," + (frames - 1 - lead)
            + "),scale=360:-2,tile=3x1";
        var result = render.processes.run(run, new ProductionProcessBo("ffmpeg", List.of("-y", "-loglevel", "error",
            "-i", relative(work, clip), "-vf", filter, "-frames:v", "1", relative(work, target)), work, PACKAGE_TIMEOUT));
        if (result.exitCode() != 0 || !Files.isRegularFile(target)) {
            throw new HeronBusinessException(503, "creative_sheet_failed", "创意审片联系表生成失败：" + clip.getFileName());
        }
        return target;
    }

    private static void compose(Path composition, List<ShotPlan> shots, int duration) throws IOException {
        Files.writeString(composition.resolve("index.html"), CreativeTimeline.html(shots, duration));
        Files.writeString(composition.resolve("index.motion.json"), JSON.writeValueAsString(Map.of("duration", duration / 1000.0,
            "assertions", List.of(Map.of("kind", "appearsBy", "selector", "#aigc-badge", "bySec", .2),
                Map.of("kind", "staysInFrame", "selector", "#aigc-badge")))));
    }
}
