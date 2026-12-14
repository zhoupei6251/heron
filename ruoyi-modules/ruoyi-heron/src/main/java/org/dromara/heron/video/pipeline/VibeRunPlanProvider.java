package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.api.contract.RunNodeSpec;
import org.dromara.heron.api.contract.RunPlan;
import org.dromara.heron.kernel.run.RunPlanProvider;
import org.dromara.heron.kernel.run.RunPlanningContext;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Vibe 视频执行计划。
 *
 * <p>{@code vibe-dag/2} 修正了首版把 DIRECTOR 与 EVIDENCE 并行的错误：导演必须先拿到
 * 已核验的证据状态，不能一边取证一边写分镜。已经按 {@code vibe-dag/1} 创建任务的 Run
 * 不会被改写，继续按原图恢复。
 */
@Component
public class VibeRunPlanProvider implements RunPlanProvider {

    public static final String GRAPH_VERSION = "vibe-dag/2";
    public static final String LEGACY_GRAPH_VERSION = "vibe-dag/1";

    private static final List<RunNodeSpec> NODES = List.of(
        new RunNodeSpec(VibeStageOrchestrator.BRIEF, "production_brief", "JAVA", "brief.production", List.of()),
        new RunNodeSpec(VibeStageOrchestrator.EVIDENCE, "evidence_check", "JAVA", "evidence.validate",
            List.of(VibeStageOrchestrator.BRIEF)),
        new RunNodeSpec(VibeStageOrchestrator.DIRECTOR, "creative_director", "AGENT", "creative.director",
            List.of(VibeStageOrchestrator.EVIDENCE)),
        new RunNodeSpec(VibeStageOrchestrator.VISUAL, "visual_bible", "AGENT", "creative.visual_bible",
            List.of(VibeStageOrchestrator.DIRECTOR)),
        new RunNodeSpec(VibeStageOrchestrator.STORYBOARD, "storyboard", "AGENT", "creative.storyboard",
            List.of(VibeStageOrchestrator.VISUAL)),
        new RunNodeSpec(VibeStageOrchestrator.OPENING_RENDER, "opening_render", "PROCESS", "render.hyperframes",
            List.of(VibeStageOrchestrator.STORYBOARD)),
        new RunNodeSpec(VibeStageOrchestrator.OPENING_REVIEW, "opening_review", "AGENT", "review.opening",
            List.of(VibeStageOrchestrator.OPENING_RENDER)),
        new RunNodeSpec(VibeStageOrchestrator.SCENE_RENDER, "scene_render", "PROCESS", "render.hyperframes",
            List.of(VibeStageOrchestrator.OPENING_REVIEW)),
        new RunNodeSpec(VibeStageOrchestrator.FINAL_RENDER, "final_render", "PROCESS", "render.hyperframes",
            List.of(VibeStageOrchestrator.SCENE_RENDER)),
        new RunNodeSpec(VibeStageOrchestrator.FINAL_REVIEW, "final_review", "AGENT", "review.full",
            List.of(VibeStageOrchestrator.FINAL_RENDER)),
        new RunNodeSpec(VibeStageOrchestrator.FINALIZE, "finalize", "JAVA", "artifact.finalize",
            List.of(VibeStageOrchestrator.FINAL_REVIEW))
    );

    @Override
    public ProductionBizType bizType() {
        return ProductionBizType.vibe_video;
    }

    @Override
    public RunPlan plan(RunPlanningContext context) {
        // 旧 Run 若已带旧图版本，仍返回同一节点集合；v1 与 v2 仅 DIRECTOR 依赖不同，
        // 真正阻止“改写旧图”的是 planPipelineTask 发现已有任务后直接返回。
        String version = GRAPH_VERSION;
        if (LEGACY_GRAPH_VERSION.equals(context.graphVersion())) {
            version = LEGACY_GRAPH_VERSION;
        }
        return new RunPlan(version, NODES);
    }
}
