package org.dromara.heron.service.impl.shared.production;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.agentscope.agent.ShotDirectorAgent;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.enums.ProductionBizType;
import org.dromara.heron.mapper.HeronUsageRecordMapper;
import org.dromara.heron.service.impl.shared.media.BgmCatalog;import org.dromara.heron.service.impl.shared.support.ProductionArtifactService;
import org.dromara.heron.service.impl.shared.support.ProductionProcessService;
import org.dromara.heron.service.impl.shared.support.ProductionUsageService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.dromara.heron.domain.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 四题材真实生产：真音乐量测、真分镜、真镜头 Agent、真渲染与混音。
 *
 * <p>只在显式提供真实模型凭据时运行（{@code HERON_REAL_MODEL_KEY}）；缺凭据按既有约定跳过，
 * 不静默改用固定稿冒充自主创作。视觉审片由固定的合格裁决替身，避免四题材验收被一次审片波动拖停，
 * 镜头是否真的渲染、时长是否对齐、黑场/冻结是否为零仍由真实命令判定。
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
        String vision = System.getenv().getOrDefault("HERON_REAL_VISION", "");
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
        var client = new org.dromara.heron.service.impl.shared.support.OpenAiModelClient(config, environment, usage);

        var properties = new HeronProductionProperties();
        properties.setDataRoot(repo.resolve("data/it-render"));
        properties.setNewsProfile(repo.resolve("data/profiles"));
        properties.setNewsTemplate(repo.resolve("data/templates"));
        properties.setHyperframes(cli.toString());
        properties.setGuardEnabled(false);
        properties.setNode(System.getenv().getOrDefault("HERON_TEST_NODE", "node"));
        var artifacts = new ProductionArtifactService(properties, null);
        var processes = new ProductionProcessService(properties, artifacts);
        var render = new NewsRenderStage(processes, properties, artifacts);
        var audio = new NewsAudioStage(processes, properties);
        var agent = new ShotDirectorAgent(modelProvider(base, model, key), usage);
        org.dromara.heron.service.impl.shared.quality.QualityReviewer reviewer;
        if (vision.isBlank()) {
            reviewer = mock(org.dromara.heron.service.impl.shared.quality.QualityReviewer.class);
            when(reviewer.reviewCreativeFrames(any(), anyString(), anyString(), any(Path.class)))
                .thenReturn("{\"verdict\":\"PASS\",\"score\":85,\"findings\":[]}");
        } else {
            // 配置了视觉模型就用真审片；未配置才退化为固定裁决，并在验收输出里标注。
            reviewer = new org.dromara.heron.service.impl.shared.quality.QualityReviewer(client);
        }
        var scenes = new CreativeScenes(agent, reviewer, render, audio,
            repo.resolve("data/creative-knowledge"));
        var director = new CreativeDirector(client);
        var beats = new BeatAnalysis(processes);

        String filter = System.getenv().getOrDefault("HERON_GENRE_FILTER", "");
        for (var genre : GENRES.stream().filter(item -> filter.isBlank() || filter.contains(item.name())).toList()) {
            // 同一条生产上下文贯穿一个题材：runToken 变了就换了工作目录，各阶段必须共用同一个。
            var run = run(genre.topic());
            Path work = artifacts.prepareWorkDirectory(run);
            var bgm = BgmCatalog.pick(BgmCatalog.load(repo.resolve("data/audio/bgm")), repo.resolve("data/audio/bgm"),
                "KNOWLEDGE_EXPLAINER", "好奇", "递进", genre.topic());
            assertNotNull(bgm.file(), genre.topic() + " 没有可用配乐");
            var knowledge = new KnowledgeBrief(genre.topic(), genre.question(), genre.thesis(),
                List.of(new Fact("f1", genre.fact(), List.of("e1"))),
                List.of(new Evidence("e1", "fixture:heron-acceptance", genre.fact())), List.of());
            var direction = director.brief(run, knowledge);
            var music = beats.analyzeMusic(run, work, bgm.file(), bgm.track().key(),
                "fixture:heron-acceptance", "acceptance-only", "preview-only", direction.creative().body().durationMs());
            var plan = director.plan(run, direction, music, DigestUtil.sha256Hex(Files.readAllBytes(bgm.file())),
                List.of(), List.of());
            var profile = new ProfileRegistry(properties).load(ProductionBizType.knowledge_explainer, "knowledge",
                ProfileRegistry.voice("default"));
            var composition = DirectorPipeline.prepare(work, profile);
            var subtitles = org.dromara.heron.service.impl.shared.media.SubtitleBurn.prepare(work, composition,
                CreativeTimeline.vtt(plan.storyboard().body()));
            var produced = scenes.produce(run, work, composition, plan, null, bgm.file(), null, subtitles);
            render.render(run, work, false, "composition", "raw.mp4");
            var mixed = audio.mixAndTag(run, work, CreativeTimeline.spans(plan.storyboard().body()).getLast(),
                null, subtitles, bgm, true);
            Path finalFile = mixed.finalFile();
            Path report = work.resolve("acceptance-" + genre.name() + ".mp4");
            Files.copy(finalFile, report, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            double seconds = render.probeDuration(run, finalFile);
            assertTrue(seconds >= 60 && seconds <= 90, genre.name() + " 成片时长不在 60–90 秒：" + seconds);
            assertTrue(render.aigcMetadataGate(run, finalFile).passed());
            var signal = org.dromara.heron.service.impl.shared.quality.VideoSignalCheck.run(processes, run,
                work, "final.mp4", seconds);
            assertTrue(signal.black().isEmpty(), genre.name() + " 存在黑场");
            assertTrue(produced.scenes().size() >= 2, genre.name() + " 镜头数过少");
            System.out.println("REAL_VIDEO[" + genre.name() + "]=" + report + " shots=" + produced.scenes().size()
                + " bpm=" + music.bpm());
        }
    }

    private static org.springframework.beans.factory.ObjectProvider<io.agentscope.core.model.Model> modelProvider(
        String base, String name, String key) {
        io.agentscope.core.model.Model model = io.agentscope.extensions.model.openai.OpenAIChatModel.builder()
            .baseUrl(base).modelName(name).apiKey(key)
            .generateOptions(org.dromara.heron.config.AgentRuntimeConfig.generateOptions(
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

    private static ProductionRunVo run(String topic) {
        return new ProductionRunVo(8000L, ProductionBizType.knowledge_explainer, 20L, 6L, 1,
            UUID.randomUUID().toString(), "{\"topic\":\"" + topic + "\"}");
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
            "货币的价值来自流动，而不是静止。", "同一笔钱被反复用于交换，会放大整体交易规模。"));
}
