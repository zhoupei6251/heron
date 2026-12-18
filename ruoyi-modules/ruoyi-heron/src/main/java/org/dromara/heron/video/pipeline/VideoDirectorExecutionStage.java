package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.director.ProfileRegistry;
import org.dromara.heron.video.director.BeatAnalysis;
import org.dromara.heron.video.media.ReferenceCardService;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.video.director.ShotDirectorAgent;
import org.dromara.heron.video.director.ShotRenderTools;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.creative.RecipeCard;
import org.dromara.heron.domain.bo.ProductionProcessBo;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.video.quality.QualityReviewer;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.kernel.support.ProductionProcessService;
import org.dromara.heron.kernel.visual.VisualRenderer;
import org.dromara.common.core.utils.SpringUtils;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.dromara.heron.video.pipeline.DeliveryFiles.PACKAGE_TIMEOUT;
import static org.dromara.heron.video.pipeline.DeliveryFiles.RENDER_TIMEOUT;
import static org.dromara.heron.video.pipeline.VideoDirectorStage.parseShotFindings;
import static org.dromara.heron.video.pipeline.VideoDirectorStage.shotGoal;
import static org.dromara.heron.video.pipeline.VideoDirectorStage.visualWorldGoal;
import static org.dromara.heron.video.pipeline.VideoRenderStage.relative;

/** 导演执行：Agent 镜头创作、单镜返工与知识根定位。 */
@Slf4j
public final class VideoDirectorExecutionStage {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ShotDirectorAgent shotDirector;
    private final QualityReviewer qualityReviewer;
    private final ProductionProcessService processes;
    private final ProductionArtifactService artifacts;
    private final HeronProductionProperties properties;
    private final VideoRenderStage renderStage;
    private final ReferenceCardService referenceCards;
    private Map<String, ReferenceCardService.Card> fileShelf;

    /** 装配本任务的执行阶段；本地测试可不绑定参考卡货架。 */
    public VideoDirectorExecutionStage(ShotDirectorAgent shotDirector, QualityReviewer qualityReviewer,
                                      ProductionProcessService processes, ProductionArtifactService artifacts,
                                      HeronProductionProperties properties, VideoRenderStage renderStage,
                                      ReferenceCardService referenceCards) {
        this.shotDirector = shotDirector;
        this.qualityReviewer = qualityReviewer;
        this.processes = processes;
        this.artifacts = artifacts;
        this.properties = properties;
        this.renderStage = renderStage;
        this.referenceCards = referenceCards;
    }

    private Path work(ProductionRunVo run) {
        return artifacts.prepareWorkDirectory(run);
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static Path write(Path file, String content) {
        try {
            return Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    void composeAgentShots(ProductionRunVo run, Path composition, ProfileRegistry.Profile profile,
                           JsonNode script, JsonNode dataset, List<DirectorPipeline.Shot> shots,
                           TreatmentDirector.Treatment treatment, BeatAnalysis.Beats beats) {
        for (DirectorPipeline.Shot shot : shots) {
            Path shotDir = composition.resolve("shots");
            try {
                Files.createDirectories(shotDir);
                var shotBudget = new org.dromara.heron.intake.research.agentscope.research.ResearchBudget(6, 40_000,
                    Duration.ofSeconds(60), java.time.Clock.systemDefaultZone(), null);
                var tools = new ShotRenderTools(shotDir, dataset, Map.of(
                    "profileId", profile.id(), "canvas", profile.width() + "x" + profile.height(),
                    "mode", profile.mode(), "renderMode", profile.renderMode(), "line", profile.line()),
                    read(composition.resolve("tokens.css")), DirectorPipeline.shotBrief(script, shot), shot.id(),
                    shotBudget, creativeKnowledgeRoot(), fileShelf());
                String goal = shotGoal(shot, script, treatment, beats);
                shotDirector.direct(run, tools, goal, shotDir.resolve(shot.id() + ".html"), shotBudget);
                // 单镜渲染反馈闭环：Agent 写完就渲这一个镜头、抽帧给视觉审稿，
                // 有问题把返工笔记写进 rework.json，同一个 Agent 读笔记修自己的 HTML（最多一轮）
                reworkShotOnce(run, composition, shotDir, shot, tools, goal, treatment);
            } catch (IOException | RuntimeException e) {
                log.warn("镜头 {} 的 Agent 创作未完成，保留确定性画面: {}", shot.id(), e.toString());
            }
        }
        int written = (int) shots.stream().filter(shot -> Files
            .isRegularFile(composition.resolve("shots").resolve(shot.id() + ".html"))).count();
        try {
            DirectorPipeline.compose(composition, profile, script, dataset, shots, null, written > 0);
            JsonNode check = renderStage.checkComposition(run, composition.getParent(), "composition");
            if (check.path("ok").asBoolean(false)) {
                log.info("Agent 创作镜头 {}/{} 通过静态检查", written, shots.size());
            } else {
                DirectorPipeline.compose(composition, profile, script, dataset, shots);
                log.info("Agent 画面检查未过，回退确定性画面");
            }
        } catch (RuntimeException e) {
            DirectorPipeline.compose(composition, profile, script, dataset, shots);
            log.warn("Agent 画面静态检查失败，回退确定性画面: {}", e.toString());
        }
    }

    private void reworkShotOnce(ProductionRunVo run, Path composition, Path shotDir, DirectorPipeline.Shot shot,
                                ShotRenderTools tools, String goal, TreatmentDirector.Treatment treatment) {
        Path shotHtml = shotDir.resolve(shot.id() + ".html");
        Path shotClip = shotDir.resolve(shot.id() + ".rework.mp4");
        try {
            double duration = (shot.endMs() - shot.startMs()) / 1000.0;
            ProductionProcessVo renderResult = processes.run(run, new ProductionProcessBo("node",
                List.of(renderStage.cliEntry(), "render", "composition/shots/" + shot.id() + ".html",
                    "--fps", "30", "--quality", "looks", "--workers", "1", "--no-best-effort", "--quiet",
                    "--output", "composition/shots/" + shot.id() + ".rework.mp4"),
                work(run), RENDER_TIMEOUT));
            if (renderResult.exitCode() != 0 || !Files.isRegularFile(shotClip)) {
                log.debug("镜头 {} 单镜渲染失败，跳过视觉返工", shot.id());
                return;
            }
            // 抽中间一帧作为这一镜的联络帧
            Path frame = shotDir.resolve(shot.id() + ".rework.png");
            ProductionProcessVo extract = processes.run(run, new ProductionProcessBo("ffmpeg",
                List.of("-y", "-loglevel", "error", "-ss", String.format(Locale.ROOT, "%.2f", duration / 2),
                    "-i", relative(work(run), shotClip), "-frames:v", "1", relative(work(run), frame)),
                work(run), PACKAGE_TIMEOUT));
            if (extract.exitCode() != 0 || !Files.isRegularFile(frame)) {
                return;
            }
            // 视觉审稿只评这一帧：构图、可读性、母题一致性
            String review = qualityReviewer.reviewShotFrame(run, shot.id(), shot.title(),
                visualWorldGoal(treatment), frame);
            if (review == null || !review.contains("needs_review")) {
                return;
            }
            // 写返工笔记：同镜 Agent 下一轮 read_rework_notes 读到
            List<String> findings = parseShotFindings(review);
            if (findings.isEmpty()) {
                return;
            }
            write(shotDir.resolve(shot.id() + ".rework.json"), JSON.writeValueAsString(Map.of("notes", findings)));
            log.info("镜头 {} 视觉返工：{} 条问题，同镜 Agent 重写", shot.id(), findings.size());
            // 同镜 Agent 修自己的 HTML：预算再加一轮
            var reworkBudget = new org.dromara.heron.intake.research.agentscope.research.ResearchBudget(6, 40_000,
                Duration.ofSeconds(60), java.time.Clock.systemDefaultZone(), null);
            shotDirector.direct(run, tools, goal + "；这是返工轮：先 read_rework_notes，按报告逐条修画面。",
                shotHtml, reworkBudget);
        } catch (RuntimeException e) {
            log.debug("镜头 {} 视觉返工未完成，保留首轮画面: {}", shot.id(), e.toString());
        }
    }

    CreativeScenes creativeScenes(VideoAudioStage audio) {
        return creativeScenes(audio, false);
    }

    /** 阶段 DAG 重试时复用已过审镜头；缓存键包含分镜 id 与场景输入，不会串到另一份分镜。 */
    CreativeScenes creativeScenes(VideoAudioStage audio, boolean resume) {
        return creativeScenes(audio, resume, ReviewMode.AI_VISION);
    }

    /** 按冻结的审片模式构建阶段执行：HUMAN_REVIEW 不调用视觉评委。 */
    CreativeScenes creativeScenes(VideoAudioStage audio, boolean resume, ReviewMode reviewMode) {
        return new CreativeScenes(shotDirector, qualityReviewer, renderStage, audio, creativeKnowledgeRoot(), resume,
            fileShelf(), null, visualRenderer(), reviewMode);
    }

    /**
     * 共享静态视觉渲染器按需查找：应用上下文里由 P3a 注册；测试或未装配时返回 null，
     * 镜头生产会把声明了 visualSpec 的镜头回落到现有 SceneSpec/HTML 路径。
     */
    private static VisualRenderer visualRenderer() {
        try {
            ApplicationContext context = SpringUtils.context();
            if (context == null) {
                return null;
            }
            return context.getBeanProvider(VisualRenderer.class).getIfAvailable();
        } catch (RuntimeException e) {
            log.warn("静态视觉渲染器不可用，镜头静态信息图资产将回落现有路径：{}", e.toString());
            return null;
        }
    }

    /** 导演选卡的候选清单：id + 一句话摘要，让「本片该用哪几张」这步真的发生。 */
    List<RecipeCard> recipeCards() {
        return ShotRenderTools.candidates(creativeKnowledgeRoot(), fileShelf());
    }

    /** 每个任务只读货架一次，保证分镜挑出的卡与后面的逐镜读卡、返工使用同一版本。 */
    private Map<String, ReferenceCardService.Card> fileShelf() {
        if (referenceCards != null && fileShelf == null) {
            fileShelf = referenceCards.loadShelf();
        }
        return fileShelf;
    }

    private Path creativeKnowledgeRoot() {
        Path root = properties.getNewsProfile();
        return root == null ? null : root.toAbsolutePath().normalize().resolveSibling("creative-knowledge");
    }
}
