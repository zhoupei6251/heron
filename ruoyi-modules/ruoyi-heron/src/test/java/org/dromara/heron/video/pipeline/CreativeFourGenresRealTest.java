package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.director.ProfileRegistry;
import org.dromara.heron.video.director.BeatAnalysis;
import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.video.director.ShotDirectorAgent;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.creative.*;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.persistence.mapper.HeronUsageRecordMapper;
import org.dromara.heron.video.media.BgmCatalog;
import org.dromara.heron.video.media.SubtitleBurn;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.kernel.support.ProductionProcessService;
import org.dromara.heron.kernel.support.ProductionUsageService;
import org.dromara.heron.support.TestPaths;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.dromara.heron.domain.creative.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 多题材真实生产（数学/心理/历史/经济/AI）：真音乐量测、真分镜、真镜头 Agent、真渲染与混音。
 *
 * <p>需要真实模型凭据（{@code HERON_REAL_MODEL_KEY}）。视觉审片默认使用真实模型，
 * 只有显式设置 {@code HERON_REAL_VISION=off} 才运行替身冒烟并输出 smoke 文件。
 */
@Tag("real")
class CreativeFourGenresRealTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @BeforeAll
    static void jsonContext() {
        var context = new org.springframework.context.support.GenericApplicationContext();
        context.registerBean(JsonMapper.class, () -> JsonMapper.builder().build());
        context.refresh();
        new org.dromara.common.core.utils.SpringUtils().setApplicationContext(context);
    }

    @Test
    void producesMathPsychologyHistoryEconomics() throws Exception {
        String key = System.getenv("HERON_REAL_MODEL_KEY");
        String openingReplay = System.getenv("HERON_OPENING_REPLAY_SOURCE");
        String planSource = System.getenv("HERON_ACCEPTANCE_PLAN_SOURCE");
        if (openingReplay != null || planSource != null) {
            assertTrue(key != null && !key.isBlank(), "固定输入验收要求真实模型凭据");
            assertTrue(openingReplay == null || planSource == null, "固定镜头回放与固定分镜验收只能选一种");
        }
        assumeTrue(key != null && !key.isBlank(), "缺少 HERON_REAL_MODEL_KEY，跳过四题材真链路");

        // 验收只验证创作与渲染能力，不让镜头 Agent 在推理上耗尽时间预算。
        System.setProperty("heron.agent.reasoning-effort", "off");
        System.setProperty("heron.model.reasoning-effort", "off");
        Path repo = Path.of("../..").toAbsolutePath().normalize();
        Path cli = repo.resolve("data/tools/node_modules/hyperframes/bin/hyperframes.mjs");
        String model = System.getenv().getOrDefault("HERON_REAL_MODEL", "deepseek/deepseek-v4.1-flash");
        // 用户只授权这两个模型；验收不允许通过环境变量绕过白名单。
        if (!java.util.Set.of("typesafe/jev", "deepseek/deepseek-v4.1-flash").contains(model)) {
            throw new IllegalStateException("模型不在允许清单内：" + model + "（只允许 typesafe/jev 与 deepseek/deepseek-v4.1-flash）");
        }
        String base = System.getenv().getOrDefault("HERON_REAL_MODEL_BASE", "https://api.commandcode.ai/provider/v1");
        // 验收默认开真审片：没有模型看画面时审美问题一律 PASS，等于画面没人把关。HERON_REAL_VISION=off 可退回替身。
        String visionSetting = System.getenv().getOrDefault("HERON_REAL_VISION", model);
        String vision = "off".equalsIgnoreCase(visionSetting) ? "" : visionSetting;
        var modelConfig = new java.util.HashMap<String, Object>(java.util.Map.of(
            "heron.model.base-url", base, "heron.model.name", model, "heron.model.api-key", key));
        if (!vision.isBlank()) {
            if (!java.util.Set.of("typesafe/jev", "deepseek/deepseek-v4.1-flash").contains(vision)) {
                throw new IllegalStateException("视觉模型不在允许清单内：" + vision);
            }
            modelConfig.put("heron.model.quality-vision-name", vision);
        }
        var environment = new org.springframework.core.env.StandardEnvironment();
        environment.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("real", modelConfig));
        var config = mock(org.dromara.system.api.ConfigService.class);
        when(config.getConfigValue(anyString())).thenReturn(null);
        var usage = mock(ProductionUsageService.class);
        when(usage.start(any(), anyString(), anyString(), anyString(), anyString())).thenReturn(true);
        when(usage.complete(any(), anyString(), any(), any(), any(), anyLong())).thenReturn(true);
        when(usage.fail(any(), anyString(), anyString(), anyLong())).thenReturn(true);
        var client = new org.dromara.heron.kernel.support.OpenAiModelClient(config, environment, usage);

        var properties = new HeronProductionProperties();
        properties.setDataRoot(TestPaths.renderRoot());
        properties.setNewsProfile(repo.resolve("data/profiles"));
        properties.setNewsTemplate(repo.resolve("data/templates"));
        properties.setHyperframes(cli.toString());
        properties.setGuardEnabled(false);
        properties.setNode(System.getenv().getOrDefault("HERON_TEST_NODE", "node"));
        var artifacts = new ProductionArtifactService(properties, null);
        var processes = new ProductionProcessService(properties, artifacts);
        var render = new VideoRenderStage(processes, properties, artifacts);
        var audio = new VideoAudioStage(processes, properties);
        var agent = new ShotDirectorAgent(modelProvider(base, model, key), usage);
        org.dromara.heron.video.quality.QualityReviewer reviewer;
        // jev 仲裁：HERON_REAL_JEV=1 时给真审片接上 typesafe/jev 独立裁决（未设则旁路）。
        java.util.function.Supplier<org.springframework.beans.factory.ObjectProvider<io.agentscope.extensions.judge.jev.JevClient>>
            jevProvider = () -> "1".equals(System.getenv("HERON_REAL_JEV"))
                ? new org.springframework.beans.factory.ObjectProvider<>() {
                    @Override public io.agentscope.extensions.judge.jev.JevClient getObject() {
                        return io.agentscope.extensions.judge.jev.JevClient.builder()
                            .apiKey(key).baseUrl(base).model("typesafe/jev").build();
                    }
                    @Override public io.agentscope.extensions.judge.jev.JevClient getObject(Object... args) { return getObject(); }
                    @Override public io.agentscope.extensions.judge.jev.JevClient getIfAvailable() { return getObject(); }
                    @Override public io.agentscope.extensions.judge.jev.JevClient getIfUnique() { return getObject(); }
                    @Override public java.util.Iterator<io.agentscope.extensions.judge.jev.JevClient> iterator() {
                        return java.util.List.<io.agentscope.extensions.judge.jev.JevClient>of(getObject()).iterator();
                    }
                }
                : null;
        if (vision.isBlank()) {
            reviewer = mock(org.dromara.heron.video.quality.QualityReviewer.class);
            when(reviewer.reviewCreativeFrames(any(), anyString(), anyString(), any(Path.class)))
                .thenReturn("""
                    {"verdict":"PASS","dimensions":{"visualEvent":85,"composition":85,"continuity":85,"pacing":85},
                    "hard":[],"findings":[],"repairTargets":[]}
                    """);
        } else {
            // 配置了视觉模型就用真审片；未配置才退化为固定裁决，并在验收输出里标注。
            reviewer = new org.dromara.heron.video.quality.QualityReviewer(client);
        }
        if (jevProvider.get() != null) {
            // 反射注入 jev Provider：仅验收用；生产路径由 Spring 自动装配。
            java.lang.reflect.Field field = org.dromara.heron.video.quality.QualityReviewer.class.getDeclaredField("jevClient");
            field.setAccessible(true);
            field.set(reviewer, jevProvider.get());
            System.out.println("JEV_ARBITRATION=on provider=typesafe/jev");
        }
        var director = new CreativeDirector(client);
        var scenes = new CreativeScenes(agent, reviewer, render, audio,
            repo.resolve("data/creative-knowledge"), true);
        Path bgmDir = repo.resolve("data/audio/bgm");
        if (openingReplay != null) {
            assertFalse(vision.isBlank(), "固定开场回放不能用替身审片");
            replayOpening(Path.of(openingReplay).toRealPath(), bgmDir, artifacts, scenes, vision);
            return;
        }
        var beats = new BeatAnalysis(processes);
        String filter = System.getenv().getOrDefault("HERON_GENRE_FILTER", "");
        Path frozenPlanSource = planSource == null ? null : Path.of(planSource).toRealPath();
        boolean fresh = "1".equals(System.getenv("HERON_ACCEPTANCE_FRESH"));
        var selected = GENRES.stream().filter(item -> filter.isBlank() || List.of(filter.split("[, ]+")).contains(item.name())).toList();
        assertFalse(selected.isEmpty(), "未命中验收题材：" + filter);
        if (frozenPlanSource != null) {
            assertFalse(vision.isBlank(), "固定分镜验收不能用替身审片");
            assertEquals(1, selected.size(), "固定分镜验收需要指定一个题材");
        }
        assertAll("真实题材验收", selected.stream().map(genre -> (org.junit.jupiter.api.function.Executable) () -> {
            long started = System.nanoTime();
            System.out.println("GENRE_START[" + genre.name() + "]=vision=" + (vision.isBlank() ? "stub" : vision));
            var imported = frozenPlanSource == null ? null : importPlan(frozenPlanSource, genre);
            // 固定计划按内容隔离续跑；FRESH=1 时仍可从空目录验证完整链路。
            String planKey = imported == null ? "" : ":" + imported.storyboard().id();
            var run = run(genre, fresh, planKey);
            Path work = artifacts.prepareWorkDirectory(run);
            CreativeDirector.Plan plan = imported != null ? imported : fresh ? null : loadPlan(work);
            BgmCatalog.Pick bgm;
            if (plan == null) {
                bgm = BgmCatalog.pick(BgmCatalog.load(bgmDir), bgmDir, "KNOWLEDGE_EXPLAINER", "好奇", "递进", genre.topic());
                assertNotNull(bgm.file(), genre.topic() + " 没有可用配乐");
                var knowledge = new KnowledgeBrief(genre.topic(), genre.question(), genre.thesis(),
                    List.of(new Fact("f1", genre.fact(), List.of("e1"))),
                    List.of(new Evidence("e1", "fixture:heron-acceptance", genre.fact())), List.of());
                var direction = director.brief(run, knowledge);
                var music = beats.analyzeMusic(run, work, bgm.file(), bgm.track().key(),
                    "fixture:heron-acceptance", "acceptance-only", "preview-only", direction.creative().body().durationMs());
                plan = director.plan(run, direction, music, DigestUtil.sha256Hex(Files.readAllBytes(bgm.file())),
                    org.dromara.heron.video.director.ShotRenderTools.candidates(repo.resolve("data/creative-knowledge")),
                    List.of());
                savePlan(work, plan);
            } else {
                bgm = resumePick(bgmDir, plan.music().body().musicAssetId());
                if (frozenPlanSource != null) {
                    savePlan(work, plan);
                    System.out.println("PLAN_IMPORT[" + genre.name() + "]=" + work);
                } else {
                    System.out.println("PLAN_RESUME[" + genre.name() + "]=" + plan.storyboard().body().shots().size() + " shots");
                }
            }
            var profile = new ProfileRegistry(properties).load(ProductionBizType.knowledge_explainer, "knowledge",
                ProfileRegistry.voice("default"));
            var composition = DirectorPipeline.prepare(work, profile);
            var subtitles = org.dromara.heron.video.media.SubtitleBurn.prepare(work, composition,
                CreativeTimeline.vtt(plan.storyboard().body()));
            // 正式流水线在 produce 前会写旁白或静音音轨；验收测试也要先放这条，否则组合根引用 narration.mp3 会缺文件。
            render.writeSilentAudio(run, work, composition.resolve("narration.mp3"),
                plan.music().body().durationMs() / 1000.0);
            var produced = scenes.produce(run, work, composition, plan, director, null, bgm.file(), null, subtitles);
            scenes.renderCreative(run, work, "composition", "raw.mp4");
            var mixed = audio.mixAndTag(run, work, CreativeTimeline.spans(plan.storyboard().body()).getLast(),
                null, subtitles, bgm, true);
            Path finalFile = mixed.finalFile();
            var shots = plan.storyboard().body().shots();
            var samples = CreativeReview.filmSamples(shots, plan.music().body().durationMs(), 6);
            Path sheet = work.resolve("acceptance-sheet.png");
            var finalReview = scenes.finalReview(run, plan, render.contactSheet(run, work, finalFile, sheet, samples), samples);
            var repairs = new java.util.ArrayList<Artifact<QualityReport>>();
            for (int round = 1; round <= CreativeScenes.GROUP_ROUNDS && finalReview.verdict() == Verdict.REPAIR; round++) {
                var batch = scenes.repairGroups(run, work, composition, plan, director, null, produced, finalFile, round, finalReview);
                repairs.addAll(batch.reviews());
                if (batch.replaced() == 0) {
                    break;
                }
                scenes.renderCreative(run, work, "composition", "raw.mp4");
                finalFile = audio.mixAndTag(run, work, CreativeTimeline.spans(plan.storyboard().body()).getLast(),
                    null, subtitles, bgm, true).finalFile();
                finalReview = scenes.finalReview(run, plan, render.contactSheet(run, work, finalFile, sheet, samples), samples);
            }
            Files.writeString(work.resolve("acceptance-qa.json"), JSON.writeValueAsString(Map.of(
                "vision", vision.isBlank() ? "stub" : vision, "elapsedMs", (System.nanoTime() - started) / 1_000_000,
                "scenes", produced.scenes(), "reviews", produced.reviews(), "repairs", repairs, "finalReview", finalReview)));
            CreativeScenes.requirePass(finalReview);
            CreativeBeatCheck.gate(processes, run, work, "final.mp4", CreativeTimeline.hardCuts(shots));
            double seconds = render.probeDuration(run, finalFile);
            assertTrue(seconds >= 60 && seconds <= 90, genre.name() + " 成片时长不在 60–90 秒：" + seconds);
            assertTrue(render.aigcMetadataGate(run, finalFile).passed());
            var signal = org.dromara.heron.video.quality.VideoSignalCheck.run(processes, run,
                work, "final.mp4", seconds);
            assertTrue(signal.black().isEmpty(), genre.name() + " 存在黑场");
            assertTrue(produced.scenes().size() >= 2, genre.name() + " 镜头数过少");
            Path report = work.resolve((vision.isBlank() ? "smoke-" : "acceptance-") + genre.name() + ".mp4");
            Files.copy(finalFile, report, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            System.out.println((vision.isBlank() ? "SMOKE_VIDEO[" : "REAL_VIDEO[") + genre.name() + "]=" + report
                + " shots=" + produced.scenes().size() + " bpm=" + plan.music().body().bpm()
                + " elapsedMs=" + (System.nanoTime() - started) / 1_000_000 + " score=" + finalReview.score());
        }));
    }

    /** 固定逐镜过审产物，只验证生产开场闸；不经过续跑缓存，也不碰原始工作目录。 */
    private static void replayOpening(Path source, Path bgmDir, ProductionArtifactService artifacts, CreativeScenes scenes,
                                      String vision) throws IOException {
        var plan = loadPlan(source);
        assertNotNull(plan, "开场回放需要完整的冻结计划");
        var genre = GENRES.stream().filter(g -> g.topic().equals(plan.direction().knowledge().body().topic()))
            .findFirst().orElseThrow();
        var run = run(genre, true, "");
        Path work = artifacts.prepareWorkDirectory(run);
        System.out.println("OPENING_REPLAY_WORK=" + work);
        Path original = source.resolve("composition");
        Path composition = Files.createDirectory(work.resolve("composition"));
        for (String file : List.of("tokens.css", "caption.css", "profile.json", "skeleton-rules.json", "narration.mp3")) {
            Files.copy(original.resolve(file), composition.resolve(file));
        }
        for (String dir : List.of("fonts", "vendor", "shots")) {
            VideoRenderStage.copyDirectory(original.resolve(dir), composition.resolve(dir));
        }
        var previewShots = plan.storyboard().body().shots().stream().filter(s -> s.startMs() < OPENING_MS).toList();
        var manifests = new java.util.ArrayList<Artifact<SceneManifest>>();
        var reviews = new java.util.ArrayList<Artifact<QualityReport>>();
        var sources = new java.util.LinkedHashMap<String, String>();
        for (var shot : previewShots) {
            String id = shot.shotId();
            Path dir = composition.resolve("shots");
            var manifest = readArtifact(dir.resolve(id + ".manifest.json"), SceneManifest.class);
            var review = readArtifact(dir.resolve(id + ".review.json"), QualityReport.class);
            assertEquals(id, manifest.body().shotId());
            assertEquals(List.of(plan.storyboard().id()), manifest.parentArtifactIds());
            assertEquals(List.of(manifest.id()), review.parentArtifactIds());
            assertEquals(Verdict.PASS, review.body().verdict());
            assertEquals(manifest.body().codeHash(), ProductionGates.sha256(dir.resolve(id + ".html")));
            assertEquals(-1L, Files.mismatch(original.resolve("shots/" + id + ".mp4"), dir.resolve(id + ".mp4")));
            manifests.add(manifest);
            sources.put(id, Files.readString(dir.resolve(id + ".html")));
            System.out.println("OPENING_REPLAY_SEED[" + id + "]=" + manifest.body().implementationType()
                + " attempt=" + manifest.body().attempt() + " verdict=" + review.body().verdict());
        }
        var initialManifests = List.copyOf(manifests);
        var bgm = resumePick(bgmDir, plan.music().body().musicAssetId());
        var subtitles = SubtitleBurn.prepare(work, composition, CreativeTimeline.vtt(plan.storyboard().body()));
        try {
            Path opening = scenes.reviewOpening(run, work, composition, plan, null, null, bgm.file(), null, subtitles,
                previewShots, manifests, reviews, sources);
            System.out.println("OPENING_REPLAY_VIDEO=" + opening);
        } finally {
            Path report = work.resolve("opening-replay-qa.json");
            Files.writeString(report, JSON.writeValueAsString(Map.of("vision", vision,
                "initialManifests", initialManifests, "finalManifests", manifests, "reviews", reviews)));
            System.out.println("OPENING_REPLAY_REPORT=" + report);
        }
    }

    private static org.springframework.beans.factory.ObjectProvider<io.agentscope.core.model.Model> modelProvider(
        String base, String name, String key) {
        io.agentscope.core.model.Model model = io.agentscope.extensions.model.openai.OpenAIChatModel.builder()
            .baseUrl(base).modelName(name).apiKey(key)
            .generateOptions(org.dromara.heron.app.config.AgentRuntimeConfig.generateOptions(
                new org.springframework.core.env.StandardEnvironment()))
            .build();
        return new org.springframework.beans.factory.ObjectProvider<io.agentscope.core.model.Model>() {
            @Override public io.agentscope.core.model.Model getObject() { return model; }
            @Override public io.agentscope.core.model.Model getObject(Object... args) { return model; }
            @Override public io.agentscope.core.model.Model getIfAvailable() { return model; }
            @Override public io.agentscope.core.model.Model getIfUnique() { return model; }
            @Override public java.util.Iterator<io.agentscope.core.model.Model> iterator() { return List.of(model).iterator(); }
        };
    }

    private static ProductionRunVo run(Genre genre, boolean fresh, String planKey) {
        // runToken 必须是 UUID；稳定种子让同题材的不同固定计划分目录、同计划可续跑。
        String token = fresh ? UUID.randomUUID().toString()
            : UUID.nameUUIDFromBytes(("heron-acceptance-" + genre.name() + planKey).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        return new ProductionRunVo(8000L, ProductionBizType.vibe_video, 20L, 6L, 1, token,
            "{\"topic\":\"" + genre.topic() + "\"}");
    }

    /** 沿用知识与音乐，为本地视觉和分镜变体重新冻结身份；旧镜头和审片结论不随之导入。 */
    private static CreativeDirector.Plan importPlan(Path source, Genre genre) {
        var seed = loadPlan(source);
        assertNotNull(seed, "固定分镜需要完整、可校验的验收计划");
        assertEquals(genre.topic(), seed.direction().knowledge().body().topic(), "计划题材与验收题材不一致");
        var storyboard = seed.storyboard().body();
        validateOpeningActions(storyboard);
        var visual = freeze("VisualBible", seed.visual().body(), "acceptance-import:" + seed.visual().id(),
            List.of(seed.direction().creative().id()));
        var imported = freeze("Storyboard", storyboard, "acceptance-import:" + seed.storyboard().id(),
            List.of(seed.direction().creative().id(), visual.id(), seed.music().id()));
        return new CreativeDirector.Plan(seed.direction(), visual, seed.music(), imported);
    }

    /** 分镜/视觉/音乐/知识四件计划落盘；重跑时先读它，避免再调一遍导演模型。 */
    private static CreativeDirector.Plan loadPlan(Path work) {
        Path dir = work.resolve("acceptance-plan");
        if (!Files.isDirectory(dir)) {
            return null;
        }
        try {
            var knowledge = readArtifact(dir.resolve("knowledge.json"), KnowledgeBrief.class);
            var creative = readArtifact(dir.resolve("creative.json"), CreativeBrief.class);
            var visual = readArtifact(dir.resolve("visual.json"), VisualBible.class);
            var music = readArtifact(dir.resolve("music.json"), MusicMap.class);
            var storyboard = readArtifact(dir.resolve("storyboard.json"), Storyboard.class);
            validate(knowledge.body(), creative.body(), visual.body(), music.body(), storyboard.body());
            return new CreativeDirector.Plan(new CreativeDirector.Direction(knowledge, creative), visual, music, storyboard);
        } catch (IOException | RuntimeException e) {
            System.out.println("PLAN_RESUME_MISS[" + work.getFileName() + "]=" + e.getMessage());
            return null;
        }
    }

    private static void savePlan(Path work, CreativeDirector.Plan plan) throws IOException {
        Path dir = work.resolve("acceptance-plan");
        Files.createDirectories(dir);
        writeArtifact(dir.resolve("knowledge.json"), plan.direction().knowledge());
        writeArtifact(dir.resolve("creative.json"), plan.direction().creative());
        writeArtifact(dir.resolve("visual.json"), plan.visual());
        writeArtifact(dir.resolve("music.json"), plan.music());
        writeArtifact(dir.resolve("storyboard.json"), plan.storyboard());
    }

    /** 续跑时按已冻结的 musicAssetId 找回同一首配乐，不重新摇号。 */
    private static BgmCatalog.Pick resumePick(Path bgmDir, String key) {
        var track = BgmCatalog.load(bgmDir).stream().filter(item -> item.key().equals(key)).findFirst()
            .orElseThrow(() -> new IllegalStateException("续跑找不到已冻结配乐：" + key));
        return new BgmCatalog.Pick(track, bgmDir.resolve(track.file()), "续跑沿用已冻结配乐", Map.of());
    }

    private static <T> Artifact<T> readArtifact(Path file, Class<T> type) throws IOException {
        var parametric = JSON.getTypeFactory().constructParametricType(Artifact.class, type);
        return JSON.readValue(Files.readString(file), parametric);
    }

    private static void writeArtifact(Path file, Artifact<?> artifact) throws IOException {
        Files.writeString(file, JSON.writeValueAsString(artifact));
    }

    private record Genre(String name, String topic, String question, String thesis, String fact) { }

    private static final List<Genre> GENRES = List.of(
        new Genre("math", "指数增长", "为什么一张纸对折四十几次就能到月球？",
            "增长真正可怕的地方是时间，不是倍数。", "每对折一次厚度翻倍，约 0.1 毫米的纸对折 42 次已超过地月距离。"),
        new Genre("psychology", "损失厌恶", "为什么丢掉一百块的痛感远大于捡到一百块？",
            "人对损失的敏感度大约是同等收益的两倍。", "行为经济学实验显示，损失的痛感约为同等收益快感的两倍。"),
        new Genre("history", "文字如何改变文明", "为什么文字出现后，人类才真正开始积累知识？",
            "文字让知识能跨越人的寿命传递。", "文字把知识从口耳相传变成可保存、可复核的记录，使其跨代累积。"),
        new Genre("economics", "货币的流动", "钱躺在账户里，为什么经济会变冷？",
            "货币的价值来自流动，而不是静止。", "同一笔钱被反复用于交换，会放大整体交易规模。"),
        // AI 题材补「黑箱机制 + 概率 + 分层抽象」，与数学的尺度、心理的实验不是同一种知识形状。
        new Genre("ai", "AI 为什么会一本正经地胡说？", "为什么大模型能写论文，却会编造不存在的引用？",
            "它在预测下一个词，不是在查事实。",
            "大语言模型按上下文概率逐个生成 token，没有内置的事实核查步骤；训练数据不足或提示超出范围时，它会生成看似合理但错误的内容。"));
}
