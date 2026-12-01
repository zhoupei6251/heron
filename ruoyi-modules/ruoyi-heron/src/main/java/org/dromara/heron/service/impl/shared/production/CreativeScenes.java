package org.dromara.heron.service.impl.shared.production;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.agentscope.agent.ShotDirectorAgent;
import org.dromara.heron.agentscope.research.ResearchBudget;
import org.dromara.heron.agentscope.toolkit.ShotRenderTools;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.service.impl.shared.media.SubtitleBurn;
import org.dromara.heron.service.impl.shared.quality.QualityReviewer;
import org.dromara.heron.service.impl.shared.quality.VideoSignalCheck;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.domain.CreativeContracts.*;
import static org.dromara.heron.service.impl.shared.production.DeliveryFiles.*;
import static org.dromara.heron.service.impl.shared.production.NewsRenderStage.relative;

/** 确定性逐镜渲染。只组合通过 QA 的 MP4，不能退回占位图。 */
@Slf4j
final class CreativeScenes {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final java.util.regex.Pattern HEX = java.util.regex.Pattern.compile("#[0-9a-fA-F]{6}\\b");
    static final int OPENING_MS = 12_000;
    private static final int ATTEMPTS = 3;
    /** Chromium 的内存峰值与模型并发分开控制。 */
    private static final java.util.concurrent.Semaphore SHOT_RENDER_SLOT = new java.util.concurrent.Semaphore(1, true);
    /** 整片不合格时允许的镜头组返工轮次：只重拍被指出的镜头，不再从头创作。 */
    static final int GROUP_ROUNDS = 2;
    /** 镜头数超过此值时按组审片，一张联系表覆盖太多镜会看不清问题。 */
    private static final int GROUP_SIZE = 4;
    private final ShotDirectorAgent agent;
    private final QualityReviewer reviewer;
    private final NewsRenderStage render;
    private final NewsAudioStage audio;
    private final Path references;
    /** 逐镜续跑：已通过检查的镜头带 manifest 落盘，重跑时复用，只有失败镜头重新创作。 */
    private final boolean resume;
    /** 可选的场景修订器：声明式镜头审片不过时，先让它按意见改一版，再考虑退回 HTML。 */
    private final CreativeDirector sceneDirector;
    /** 同一任务的外部进程共享监护身份文件，模型生成可并行，媒体工具必须串行。 */
    private final java.util.concurrent.locks.ReentrantLock taskProcess = new java.util.concurrent.locks.ReentrantLock();

    CreativeScenes(ShotDirectorAgent agent, QualityReviewer reviewer, NewsRenderStage render,
                   NewsAudioStage audio, Path references) {
        this(agent, reviewer, render, audio, references, false);
    }

    CreativeScenes(ShotDirectorAgent agent, QualityReviewer reviewer, NewsRenderStage render,
                   NewsAudioStage audio, Path references, boolean resume) {
        this(agent, reviewer, render, audio, references, resume, null);
    }

    CreativeScenes(ShotDirectorAgent agent, QualityReviewer reviewer, NewsRenderStage render,
                   NewsAudioStage audio, Path references, boolean resume, CreativeDirector sceneDirector) {
        this.agent = agent;
        this.reviewer = reviewer;
        this.render = render;
        this.audio = audio;
        this.references = references;
        this.resume = resume;
        this.sceneDirector = sceneDirector;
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
        Files.copy(composition.resolve(ProfileRegistry.FONT), dir.resolve(ProfileRegistry.FONT),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.copy(composition.resolve(ProfileRegistry.GSAP), dir.resolve(ProfileRegistry.GSAP),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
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
        // 候选镜头在 composition 外独立渲染，通过技术与视觉审片后才进入整片时间轴。
        var storyboard = plan.storyboard();
        List<ShotPlan> shots = storyboard.body().shots();
        List<Artifact<SceneManifest>> scenes = new ArrayList<>();
        List<Artifact<QualityReport>> reviews = new ArrayList<>();
        Map<String, String> sources = new LinkedHashMap<>();
        var previewShots = shots.stream().filter(shot -> shot.startMs() < OPENING_MS).toList();
        for (ShotPlan shot : previewShots) {
            completeShot(run, work, dir, shot, plan, dataset, withWorld(tokens, plan, shot))
                .collect(scenes, reviews, sources);
        }
        compose(composition, previewShots, OPENING_MS);
        renderCreative(run, work, COMPOSITION_DIR, "opening-raw.mp4");
        Path opening = audio.mixOpening(run, work, OPENING_MS, music, sfx, subtitles);
        var samples = previewShots.size() <= GROUP_SIZE ? CreativeReview.samples(previewShots, 0, OPENING_MS, 3)
            : CreativeReview.filmSamples(previewShots, OPENING_MS, 6);
        Path sheet = render.contactSheet(run, work, opening, work.resolve("opening.png"), samples, 3,
            Math.max(1, Math.ceilDiv(samples.size(), 3)), 280);
        var result = review(run, "opening", storyboard.id(), plan, previewShots, sheet, samples);
        reviews.add(freeze("QualityReport", result, ProductionGates.sha256(sheet), scenes.stream().map(Artifact::id).toList()));
        requirePass(result);

        List<ShotPlan> tail = shots.subList(previewShots.size(), shots.size());
        // tokens 在上面按片级色板和字体拼接过，不是 effectively final；并行任务要用拼接后的那一份。
        String filmTokens = tokens;
        if (!tail.isEmpty()) {
            try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                try {
                    var pending = tail.stream().map(shot -> pool.submit(() ->
                        completeShot(run, work, dir, shot, plan, dataset, withWorld(filmTokens, plan, shot)))).toList();
                    for (var future : pending) {
                        awaitShot(future).collect(scenes, reviews, sources);
                    }
                } finally {
                    pool.shutdownNow();
                }
            }
        }
        compose(composition, shots, plan.music().body().durationMs());
        Files.writeString(composition.resolve("storyboard.json"), JSON.writeValueAsString(storyboard));
        // 整片与镜头组审片延后到成片混音后（finalReview / repairGroups），这里只交付镜头。
        return new Result(scenes, List.copyOf(reviews), sources, opening);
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
                                       CreativeDirector.Plan plan, JsonNode dataset, String tokens) throws IOException {
        var reviews = new ArrayList<Artifact<QualityReport>>();
        var manifest = produceShot(run, work, dir, shot, plan, dataset, tokens, reviews);
        return new CompletedShot(manifest, Files.readString(dir.resolve(shot.shotId() + ".html")), reviews);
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

    /** 本镜色彩世界的一句话说明：不给它，镜头导演就退回"浅底 + 小元素"的默认画法。 */
    private static String worldLine(CreativeDirector.Plan plan, ShotPlan shot) {
        return plan.visual().body().worlds().stream().filter(world -> world.id().equals(shot.world())).findFirst()
            .map(world -> "本镜色彩世界「" + world.name() + "」：底色/前景/强调 " + world.palette()
                + "，光：" + world.lighting() + "，材质：" + world.material() + "，情绪：" + world.mood()
                + "。画面要比底色暗或亮出整块层次，主体横或竖至少占到画面一半，不要小物件浮在大片空处。")
            .orElse("");
    }

    /** 本镜在分镜里点名的参考卡；只报 id，精读仍走 read_reference_card。 */
    private static String cardLine(ShotPlan shot) {
        return shot.recipeRefs().isEmpty() ? ""
            : "本镜推荐参考卡：" + String.join("、", shot.recipeRefs()) + "；最多精读两张，先读再写。";
    }

    /**
     * 按本镜所属世界覆盖三色变量；世界缺失或色板不全时退回片级色板，不让脏数据染进渲染。
     *
     * @param tokens 片级 tokens.css 文本
     * @param plan   已冻结的视觉圣经
     * @param shot   当前镜头
     * @return 追加了世界色板覆盖的 tokens 文本
     */
    private static String withWorld(String tokens, CreativeDirector.Plan plan, ShotPlan shot) {
        var worlds = plan.visual().body().worlds();
        String palette = worlds.stream().filter(world -> world.id().equals(shot.world()))
            .map(World::palette).findFirst().orElse(plan.visual().body().palette());
        var colors = HEX.matcher(palette == null ? "" : palette).results().limit(3)
            .map(java.util.regex.MatchResult::group).toList();
        return colors.size() == 3 ? tokens + "\n" + worldOverrides(colors) + "\n" : tokens;
    }

    /**
     * 世界只给三色；其余语义色必须跟着底色重算。
     *
     * <p>Profile 的 {@code --muted} 是按暖纸浅底调的灰，直接用在上深色世界上，
     * 标签对比度会掉到 2.78:1 被 {@code contrast_aa_failure} 打回。这里按前景/底色混出
     * 次级文字与描边色，换世界就不必再逐个改令牌。
     */
    private static String worldOverrides(List<String> colors) {
        String bg = colors.get(0);
        String fg = colors.get(1);
        String accent = colors.get(2);
        String rgb = rgb(fg);
        return ":root{--bg:" + bg + ";--fg:" + fg + ";--accent:" + accent
            + ";--muted:" + mix(fg, bg, .62) + ";--muted-2:" + mix(fg, bg, .75) + ";--body:" + mix(fg, bg, .88)
            + ";--legend:" + fg
            + ";--rule-faint:rgba(" + rgb + ",.12);--rule-soft:rgba(" + rgb + ",.22)"
            + ";--rule-strong:rgba(" + rgb + ",.78);--panel:rgba(" + rgb + ",.045)}";
    }

    /** 把 {@code #RRGGBB} 拆成 r,g,b 供 rgba() 使用。 */
    private static String rgb(String hex) {
        int value = Integer.parseInt(hex.substring(1), 16);
        return (value >> 16 & 0xff) + "," + (value >> 8 & 0xff) + "," + (value & 0xff);
    }

    /** 按比例在两色之间插值，{@code t} 为靠近 {@code first} 的权重。 */
    private static String mix(String first, String second, double t) {
        int a = Integer.parseInt(first.substring(1), 16);
        int b = Integer.parseInt(second.substring(1), 16);
        int r = (int) Math.round((a >> 16 & 0xff) * t + (b >> 16 & 0xff) * (1 - t));
        int g = (int) Math.round((a >> 8 & 0xff) * t + (b >> 8 & 0xff) * (1 - t));
        int bl = (int) Math.round((a & 0xff) * t + (b & 0xff) * (1 - t));
        return String.format("#%02x%02x%02x", r, g, bl);
    }

    private Artifact<SceneManifest> produceShot(ProductionRunVo run, Path work, Path dir, ShotPlan shot,
                                                CreativeDirector.Plan plan, JsonNode dataset, String tokens,
                                                List<Artifact<QualityReport>> reviews) throws IOException {
        Artifact<SceneManifest> resumed = resumeShot(run, dir, shot, plan, tokens, reviews);
        if (resumed != null) {
            return resumed;
        }
        String feedback = "";
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                Artifact<SceneManifest> manifest = attemptShot(run, work, dir, shot, plan, dataset, tokens, feedback, attempt, reviews);
                publishShot(work, dir, shot, manifest, reviews.getLast());
                return manifest;
            } catch (HeronBusinessException e) {
                // 只有任务取消才立刻中止。视觉 REJECT 也是可修的：审片员对“主体过小”“画面静止”
                // 这类硬伤同样给 REJECT，直接终止等于一次判死，返工预算根本没机会用。
                if (Thread.currentThread().isInterrupted()) {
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

    /**
     * 已通过的镜头直接复用：manifest、HTML、MP4 三者一致且时长未漂移才认。
     * 任何一项对不上就丢弃缓存重拍，避免把旧画面当成这一版分镜的产物。
     */
    private Artifact<SceneManifest> resumeShot(ProductionRunVo run, Path dir, ShotPlan shot, CreativeDirector.Plan plan,
                                               String tokens, List<Artifact<QualityReport>> reviews) {
        if (!resume) {
            return null;
        }
        Path manifestFile = dir.resolve(shot.shotId() + ".manifest.json");
        Path reviewFile = dir.resolve(shot.shotId() + ".review.json");
        Path html = dir.resolve(shot.shotId() + ".html");
        Path clip = dir.resolve(shot.shotId() + ".mp4");
        if (!Files.isRegularFile(manifestFile) || !Files.isRegularFile(reviewFile)
            || !Files.isRegularFile(html) || !Files.isRegularFile(clip)) {
            return null;
        }
        try {
            Artifact<SceneManifest> manifest = readArtifact(manifestFile, SceneManifest.class);
            Artifact<QualityReport> review = readArtifact(reviewFile, QualityReport.class);
            boolean intact = shot.shotId().equals(manifest.body().shotId())
                && "rendered".equals(manifest.body().renderStatus())
                && manifest.body().codeHash().equals(ProductionGates.sha256(html))
                && manifest.parentArtifactIds().equals(List.of(plan.storyboard().id()))
                && intact(manifest, sceneInput(tokens, brief(plan, List.of(shot)), clip))
                && review.parentArtifactIds().equals(List.of(manifest.id()))
                && review.body().verdict() == Verdict.PASS && !review.body().dimensions().isEmpty()
                && Math.abs(render.probeDuration(run, clip) - (shot.endMs() - shot.startMs()) / 1000.0) <= .05;
            if (!intact) {
                discardResume(manifestFile, reviewFile);
                return null;
            }
            reviews.add(review);
            log.info("创意镜头续跑：version={} shot={} attempt={}", run.versionId(), shot.shotId(), manifest.body().attempt());
            return manifest;
        } catch (IOException | RuntimeException e) {
            log.warn("创意镜头续跑文件不可用，重拍 shot={} version={}：{}", shot.shotId(), run.versionId(), e.toString());
            discardResume(manifestFile, reviewFile);
            return null;
        }
    }

    private static <T> Artifact<T> readArtifact(Path file, Class<T> type) throws IOException {
        var parametric = JSON.getTypeFactory().constructParametricType(Artifact.class, type);
        return JSON.readValue(Files.readString(file), parametric);
    }

    private static void writeArtifact(Path file, Artifact<?> artifact) throws IOException {
        Files.writeString(file, JSON.writeValueAsString(artifact));
    }

    private static void discardResume(Path manifestFile, Path reviewFile) {
        try {
            Files.deleteIfExists(manifestFile);
            Files.deleteIfExists(reviewFile);
        } catch (IOException e) {
            log.warn("创意镜头续跑缓存不可清理：{}", e.toString());
        }
    }

    /** 一次完整尝试：技术检查 + 单镜审片；技术或视觉未过都抛出，由调用方决定是否再拍。 */
    private Artifact<SceneManifest> attemptShot(ProductionRunVo run, Path work, Path dir, ShotPlan shot,
                                                CreativeDirector.Plan plan, JsonNode dataset, String tokens,
                                                String feedback, int attempt, List<Artifact<QualityReport>> reviews) {
        Path stage = work.resolve("creative-staging").resolve(shot.shotId());
        Path html = stage.resolve("index.html");
        Path clip = stage.resolve("candidate.mp4");
        Path frameSheet = stage.resolve(shot.shotId() + ".png");
        int duration = shot.endMs() - shot.startMs();
        String brief = brief(plan, List.of(shot));
        // 任务卡直接进目标，省掉一次“读任务卡”往返：单镜最多四次模型调用，往返越少越不容易撞超时。
        String goal = "Vibe 无旁白。Java 会按计划烧字幕，不要重复铺同一整句。镜头本地时刻 = 全片 timeMs 减 startMs。"
            + "镜头 ID=" + shot.shotId() + "，时长=" + duration / 1000.0 + "秒；只用任务卡中的事实，局部 CSS 用片级令牌。"
            + "任务卡：" + brief + "。先直接调用 write_shot_html 交付一版完整 HTML（哪怕粗糙），"
            + "需要参考卡再读一张并覆盖重写；回复文本不算交付。HTML 控制在 400 行以内，CSS 用令牌、不写注释。"
            + "按 shot-director.md 的 HyperFrames 骨架写：CSS 不写 transform，所有变换用 fromTo，"
            + "同一元素同一属性只动一次；否则检查会以 transform 冲突打回。"
            + "交付完整 HTML 文档（DOCTYPE/html/body），不是片段。"
            + "首帧就要有标题或主图；字幕按 6 字/秒加 0.6 秒入场，读不完会被契约打回。"
            + "每镜最多两个文字块，标签 ≥24px；放不下就删字或改图形，不要堆 14px 小字。"
            + "整镜必须持续有可见变化，最后一个变化落在片尾前 1 秒内；静止超过 2 秒会被冻结检查打回。"
            + worldLine(plan, shot) + cardLine(shot);
        long started = System.nanoTime();
        prepareCandidate(dir, stage, tokens);
        List<String> components = List.of();
        try {
            if (shot.scene() != null && attempt == 1) {
                var compiled = CreativeSceneCompiler.compile(shot);
                components = compiled.components();
                Files.writeString(html, compiled.html());
            } else if (shot.scene() != null && attempt == 2 && !feedback.isBlank() && sceneDirector != null) {
                // 声明式场景审片不过时先让它改一版：比退回自由 HTML 稳得多。
                var revised = sceneDirector.revise(run, plan.visual().body(), shot, feedback);
                var compiled = CreativeSceneCompiler.compile(revised);
                components = compiled.components();
                Files.writeString(html, compiled.html());
                shot = revised;
            } else {
                var budget = new ResearchBudget(8, 160_000, Duration.ofSeconds(300), Clock.systemUTC(), null);
                var tools = new ShotRenderTools(stage, dataset, Map.of("canvas", "1080x1920", "durationMs", duration), tokens,
                    brief, shot.shotId(), budget, references);
                Path submitted = stage.resolve(shot.shotId() + ".html");
                Files.deleteIfExists(submitted);
                if (!feedback.isBlank()) {
                    Files.writeString(stage.resolve(shot.shotId() + ".rework.json"), JSON.writeValueAsString(List.of(feedback)));
                }
                if (!agent.direct(run, tools, goal + feedback, submitted, budget)) {
                    throw new HeronBusinessException(409, "creative_scene_missing", "镜头 Agent 未交付代码");
                }
                if (!submitted.equals(html)) {
                    Files.move(submitted, html, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException e) {
            throw new HeronBusinessException(503, "creative_scene_io", "镜头入口文件不可写", e);
        }
        long authored = System.nanoTime();
        var samples = CreativeReview.shotSamples(shot);
        try {
            taskProcess.lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HeronBusinessException(409, "creative_render_interrupted", "镜头已取消：" + shot.shotId(), e);
        }
        long rendered;
        try {
            renderCreative(run, work, relative(work, stage), relative(work, clip));
            double seconds = render.probeDuration(run, clip);
            if (Math.abs(seconds - duration / 1000.0) > .05) {
                throw new HeronBusinessException(409, "creative_scene_duration", "本镜成片时长与分镜相差超过一帧");
            }
            var motion = VideoSignalCheck.run(render.processes, run, work, relative(work, clip), seconds);
            if (!motion.black().isEmpty() || motion.longestFreeze() > 3) {
                throw new HeronBusinessException(409, "creative_scene_motion", "镜头存在黑场或超过 3 秒静止");
            }
            render.contactSheet(run, work, clip, frameSheet, samples, 3, Math.ceilDiv(samples.size(), 3), 320);
            rendered = System.nanoTime();
        } finally {
            taskProcess.unlock();
        }
        String implementation = components.isEmpty() ? "HTML" : "SCENE_SPEC";
        var manifest = freeze("SceneManifest", new SceneManifest(shot.shotId(), implementation, "shots/" + shot.shotId() + ".html",
            "shot", components, shot.assetRefs(), ProductionGates.sha256(html), duration, attempt, "rendered"),
            sceneInput(tokens, brief, clip), List.of(plan.storyboard().id()));
        var reviewed = review(run, "shot", shot.shotId(), plan, List.of(shot), frameSheet, samples);
        reviews.add(freeze("QualityReport", reviewed, ProductionGates.sha256(frameSheet), List.of(manifest.id())));
        log.info("creative-shot version={} shot={} attempt={} implementation={} authorMs={} renderMs={} qaMs={} bytes={} verdict={}",
            run.versionId(), shot.shotId(), attempt, implementation, (authored - started) / 1_000_000,
            (rendered - authored) / 1_000_000, (System.nanoTime() - rendered) / 1_000_000, clip.toFile().length(), reviewed.verdict());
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

    QualityReport finalReview(ProductionRunVo run, CreativeDirector.Plan plan, Path sheet,
                              List<DirectorVisualRework.Sample> samples) {
        return review(run, "full-film", plan.storyboard().id(), plan, plan.storyboard().body().shots(), sheet, samples);
    }

    record RepairBatch(List<Artifact<QualityReport>> reviews, int replaced) { }

    /** 每组逐镜前、中、后取样，只有明确点名并通过复检的候选镜头进入时间轴。 */
    RepairBatch repairGroups(ProductionRunVo run, Path work, Path composition, CreativeDirector.Plan plan,
                             JsonNode dataset, Result production, Path finalFile, int round) throws IOException {
        List<Artifact<QualityReport>> extra = new ArrayList<>();
        List<ShotPlan> shots = plan.storyboard().body().shots();
        Path shotDir = composition.resolve("shots");
        int replaced = 0;
        for (int start = 0; start < shots.size(); start += GROUP_SIZE) {
            var group = shots.subList(start, Math.min(start + GROUP_SIZE, shots.size()));
            var samples = CreativeReview.samples(group, 0, group.getLast().endMs(), 3);
            String groupId = "g" + (start / GROUP_SIZE + 1);
            Path sheet = render.contactSheet(run, work, finalFile, work.resolve("repair-" + round + "-" + groupId + ".png"),
                samples, 3, group.size(), 240);
            var reviewed = review(run, "shot-group", groupId, plan, group, sheet, samples);
            extra.add(freeze("QualityReport", reviewed, ProductionGates.sha256(sheet), List.of(plan.storyboard().id())));
            if (reviewed.verdict() == Verdict.REJECT) {
                requirePass(reviewed);
            }
            if (reviewed.verdict() == Verdict.REPAIR) {
                for (ShotPlan shot : group) {
                    if (reviewed.repairTargets().contains(shot.shotId())
                        && rerenderShot(run, work, shotDir, shot, plan, dataset, production, reviewed, extra)) {
                        replaced++;
                    }
                }
            }
        }
        return new RepairBatch(List.copyOf(extra), replaced);
    }

    private boolean rerenderShot(ProductionRunVo run, Path work, Path dir, ShotPlan shot, CreativeDirector.Plan plan,
                                 JsonNode dataset, Result production, QualityReport reviewed,
                                 List<Artifact<QualityReport>> extra) throws IOException {
        int index = plan.storyboard().body().shots().indexOf(shot);
        int attempt = production.scenes().get(index).body().attempt() + 1;
        String tokens = withWorld(Files.readString(dir.resolve("tokens.css")), plan, shot);
        var candidateReviews = new ArrayList<Artifact<QualityReport>>();
        Artifact<SceneManifest> manifest;
        try {
            manifest = attemptShot(run, work, dir, shot, plan, dataset, tokens,
                "；整片审片意见：" + reviewed.findings().stream().map(QualityFinding::description).toList(),
                attempt, candidateReviews);
        } catch (HeronBusinessException e) {
            if (Thread.currentThread().isInterrupted()) {
                throw e;
            }
            log.warn("镜头组返工未通过，保留已审镜头 shot={} version={} code={}：{}",
                shot.shotId(), run.versionId(), e.getCode(), e.getMessage());
            if (candidateReviews.isEmpty()) {
                var failed = new QualityReport(shot.shotId(), "technical", Verdict.REPAIR, null,
                    List.of(new QualityFinding(e.getCode(), "MAJOR", e.getMessage(), shot.shotId(), "render")), List.of(shot.shotId()));
                candidateReviews.add(freeze("QualityReport", failed, Integer.toString(attempt), List.of(plan.storyboard().id())));
            }
            extra.addAll(candidateReviews);
            return false;
        }
        publishShot(work, dir, shot, manifest, candidateReviews.getLast());
        extra.addAll(candidateReviews);
        production.scenes().set(index, manifest);
        production.sources().put(shot.shotId(), Files.readString(dir.resolve(shot.shotId() + ".html")));
        return true;
    }

    private QualityReport review(ProductionRunVo run, String scope, String target, CreativeDirector.Plan plan,
                                 List<ShotPlan> shots, Path sheet, List<DirectorVisualRework.Sample> samples) {
        var frames = samples.stream().map(sample -> new ReviewFrame(sample.shotId(), sample.atMs())).toList();
        var worldIds = shots.stream().map(ShotPlan::world).toList();
        var visual = plan.visual().body();
        var facts = shots.stream().flatMap(shot -> shot.evidenceRefs().stream()).collect(java.util.stream.Collectors.toSet());
        var input = new LinkedHashMap<String, Object>();
        input.put("reviewScope", scope);
        // 实现方式决定画面该按什么标准看：声明式是几何示意，不是写实摄影。
        input.put("shots", shots.stream().map(shot -> {
            var view = new java.util.LinkedHashMap<String, Object>();
            view.put("shotId", shot.shotId());
            view.put("startMs", shot.startMs());
            view.put("endMs", shot.endMs());
            view.put("caption", shot.caption());
            view.put("composition", shot.composition());
            view.put("world", shot.world());
            view.put("actions", shot.actions());
            view.put("implementation", shot.scene() == null ? "HTML" : "SCENE_SPEC");
            return view;
        }).toList());
        input.put("samples", frames);
        input.put("facts", plan.direction().knowledge().body().facts().stream().filter(fact -> facts.contains(fact.id())).toList());
        input.put("worlds", visual.worlds().stream().filter(world -> worldIds.contains(world.id())).toList());
        if ("full-film".equals(scope)) {
            input.put("story", plan.direction().creative().body());
            input.put("continuityRules", visual.continuityRules());
        } else if ("opening".equals(scope)) {
            input.put("hook", plan.direction().creative().body().hook());
        }
        String raw = reviewer.reviewCreativeFrames(run, scope, JSON.writeValueAsString(input), sheet);
        try {
            return CreativeReview.parse(scope, target, shots, sheet, frames, raw);
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "creative_review_invalid", scope + " " + target + "：视觉质量结论不合法：" + e.getMessage(), e);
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

    /** 每个候选项目有独立目录，但同一进程只运行一个创意渲染。 */
    JsonNode renderCreative(ProductionRunVo run, Path work, String composition, String output) {
        try {
            SHOT_RENDER_SLOT.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HeronBusinessException(409, "creative_render_interrupted", "等待创意渲染时任务已取消", e);
        }
        try {
            JsonNode check = render.checkComposition(run, work, composition);
            render.render(run, work, false, composition, output);
            return check;
        } finally {
            SHOT_RENDER_SLOT.release();
        }
    }

    private static String sceneInput(String tokens, String brief, Path clip) {
        return DigestUtil.sha256Hex(tokens + brief) + ":" + ProductionGates.sha256(clip);
    }

    private static void prepareCandidate(Path assets, Path stage, String tokens) {
        try {
            Files.createDirectories(stage.resolve("fonts"));
            Files.createDirectories(stage.resolve("vendor"));
            Files.copy(assets.resolve(ProfileRegistry.FONT), stage.resolve(ProfileRegistry.FONT), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.copy(assets.resolve(ProfileRegistry.GSAP), stage.resolve(ProfileRegistry.GSAP), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(stage.resolve("tokens.css"), tokens);
            Files.deleteIfExists(stage.resolve("candidate.mp4"));
        } catch (IOException e) {
            throw new HeronBusinessException(503, "creative_scene_io", "镜头工作目录不可写：" + stage.getFileName(), e);
        }
    }

    /** 已通过的候选件才可替换当前镜头，manifest 最后落盘作为续跑边界。 */
    private static void publishShot(Path work, Path dir, ShotPlan shot, Artifact<SceneManifest> manifest,
                                    Artifact<QualityReport> review) throws IOException {
        String id = shot.shotId();
        Path stage = work.resolve("creative-staging").resolve(id);
        Files.move(stage.resolve("index.html"), dir.resolve(id + ".html"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.move(stage.resolve("candidate.mp4"), dir.resolve(id + ".mp4"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.copy(stage.resolve(id + ".png"), dir.resolve(id + ".png"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        writeArtifact(dir.resolve(id + ".review.json"), review);
        writeArtifact(dir.resolve(id + ".manifest.json"), manifest);
    }

    private static void compose(Path composition, List<ShotPlan> shots, int duration) throws IOException {
        Files.writeString(composition.resolve("index.html"), CreativeTimeline.html(shots, duration));
        Files.writeString(composition.resolve("index.motion.json"), JSON.writeValueAsString(Map.of("duration", duration / 1000.0,
            "assertions", List.of(Map.of("kind", "appearsBy", "selector", "#aigc-badge", "bySec", .2),
                Map.of("kind", "staysInFrame", "selector", "#aigc-badge")))));
    }
}
