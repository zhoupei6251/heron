package org.dromara.heron.video.pipeline;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.creative.*;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.dromara.heron.video.quality.QualityReviewer;
import org.dromara.heron.video.quality.RepairClassification;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.domain.creative.CreativeContracts.OPENING_MS;
import static org.dromara.heron.video.pipeline.CreativeScenes.JSON;
import static org.dromara.heron.video.pipeline.CreativeScenes.REVIEW_PARSE_FAILED;
import static org.dromara.heron.video.pipeline.CreativeScenes.forShots;
import static org.dromara.heron.video.pipeline.CreativeScenes.implementation;

/** 统一送审单镜、开场、镜头组与整片，跨阶段保留首个审片解析错误。 */
@Slf4j
final class CreativeSceneReview {

    /** 结论解析失败重问评委的预算：三次都不合法才判审片结论无效。 */
    static final int REVIEW_RETRIES = 2;
    private final QualityReviewer reviewer;
    private final RunMetrics metrics;
    private final ReviewMode reviewMode;
    /** 任一范围审片拿不到有效裁决就置位：整片审片不得以 PASS 收尾，否则会漏审一块画面。 */
    private final java.util.concurrent.atomic.AtomicReference<String> reviewParseFailure =
        new java.util.concurrent.atomic.AtomicReference<>();

    CreativeSceneReview(QualityReviewer reviewer, RunMetrics metrics) {
        this(reviewer, metrics, ReviewMode.AI_VISION);
    }

    CreativeSceneReview(QualityReviewer reviewer, RunMetrics metrics, ReviewMode reviewMode) {
        this.reviewer = reviewer;
        this.metrics = metrics;
        this.reviewMode = reviewMode == null ? ReviewMode.AI_VISION : reviewMode;
    }

    /** 本实例使用的审片模式；HUMAN_REVIEW 不调用视觉评委。 */
    ReviewMode reviewMode() {
        return reviewMode;
    }

    /** 跨阶段续跑时保留「审片解析失败」：任何范围没拿到有效裁决，整片都不能以 PASS 收尾。 */
    String reviewParseFailure() {
        return reviewParseFailure.get();
    }

    void restoreReviewParseFailure(String reason) {
        if (reason != null && !reason.isBlank()) {
            reviewParseFailure.compareAndSet(null, reason);
        }
    }

    void recordShotParseFailure(QualityReport reviewed) {
        reviewParseFailure.compareAndSet(null, reviewed.findings().isEmpty() ? "单镜审片解析失败" : reviewed.findings().getFirst().description());
    }

    /** 按报告首条判据/错误码归类一次镜头修复；分类只归因，不放宽重试预算。 */
    void recordRepairCategory(QualityReport report) {
        if (report == null || report.findings().isEmpty()) {
            return;
        }
        var category = RepairClassification.fromErrorCode(report.findings().getFirst().code());
        if (category != null) {
            metrics.shotRepairCategory(category.name());
        }
    }

    QualityReport finalReview(ProductionRunVo run, CreativeDirector.Plan plan, Path sheet,
                              List<DirectorVisualRework.Sample> samples) {
        return finalReview(run, plan, sheet, samples, null);
    }

    /** 整片审片；motionProfile 是成片每秒运动曲线、峰值与平秒数，缺失时按旧输入送审。 */
    QualityReport finalReview(ProductionRunVo run, CreativeDirector.Plan plan, Path sheet,
                              List<DirectorVisualRework.Sample> samples, JsonNode motionProfile) {
        QualityReport report = review(run, "full-film", plan.storyboard().id(), plan, plan.storyboard().body().shots(),
            sheet, samples, Map.of(), motionProfile);
        if (reviewMode == ReviewMode.HUMAN_REVIEW) {
            return report;
        }
        String failure = reviewParseFailure.get();
        if (failure != null && report.verdict() == Verdict.PASS) {
            // 有范围没拿到有效裁决就不能整片放行：保留分数与取样，改判 REJECT，整片闸失败关闭。
            log.warn("整片审片通过但存在解析失败的审片报告，改为失败关闭：{}", failure);
            return new QualityReport(report.targetId(), REVIEW_PARSE_FAILED, Verdict.REJECT, report.score(),
                List.of(new QualityFinding(REVIEW_PARSE_FAILED, "MAJOR", failure, null, "")),
                List.of(), report.samples(), report.dimensions());
        }
        return report;
    }

    /**
     * REPAIR 进返工循环前先要一次诊断（judge 与 reflect 分开）：根因与修法方向拼进返工反馈，
     * 让镜头 Agent 知道「为什么被判、往哪改」，而不是只看审片意见原文。
     *
     * <p>诊断是锦上添花，不是闸：报告不是 REPAIR、没有可定位镜头、模型调用或解析失败时
     * 返回空串，返工退回只用审片意见——不因诊断侧故障中断或重试消耗返工预算。
     */
    String reflectFeedback(ProductionRunVo run, String scope, QualityReport result, Path sheet) {
        if (result == null || result.verdict() != Verdict.REPAIR
            || REVIEW_PARSE_FAILED.equals(result.qualityType())) {
            return "";
        }
        try {
            QualityReviewer.Reflection diagnosis = reviewer.reflect(run, scope, result, sheet);
            log.info("返修诊断 version={} scope={} targets={} rootCause={}", run.versionId(), scope,
                diagnosis.targetShotIds(), diagnosis.rootCause());
            String dimensions = diagnosis.failedDimensions().entrySet().stream()
                .map(entry -> entry.getKey() + "：" + String.join("/", entry.getValue()))
                .collect(java.util.stream.Collectors.joining("；"));
            return "返修诊断（评委另一次独立分析，只指方向）：根因=" + diagnosis.rootCause()
                + "；修法方向=" + diagnosis.repairDirection()
                + (dimensions.isBlank() ? "" : "；失败维度=" + dimensions)
                + "；允许改动=" + String.join("、", diagnosis.allowedFields()) + "。";
        } catch (RuntimeException e) {
            log.warn("返修诊断不可用，退回审片意见 scope={} version={}：{}", scope, run.versionId(), e.getMessage());
            return "";
        }
    }

    QualityReport review(ProductionRunVo run, String scope, String target, CreativeDirector.Plan plan,
                                 List<ShotPlan> shots, Path sheet, List<DirectorVisualRework.Sample> samples,
                                 Map<String, String> rendered) {
        return review(run, scope, target, plan, shots, sheet, samples, rendered, null);
    }

    /**
     * 送审一个范围；motionProfile 只在整片审片给，开场与单镜证据仍以联络表为准。
     */
    QualityReport review(ProductionRunVo run, String scope, String target, CreativeDirector.Plan plan,
                                 List<ShotPlan> shots, Path sheet, List<DirectorVisualRework.Sample> samples,
                                 Map<String, String> rendered, JsonNode motionProfile) {
        var frames = samples == null ? List.<ReviewFrame>of()
            : samples.stream().map(sample -> new ReviewFrame(sample.shotId(), sample.atMs())).toList();
        if (reviewMode == ReviewMode.HUMAN_REVIEW) {
            if (sheet == null || !Files.isRegularFile(sheet) || fileEmpty(sheet)) {
                throw new HeronBusinessException(503, "creative_review_unavailable", scope + "：缺少联络表");
            }
            log.info("HUMAN_REVIEW 跳过视觉模型审片 scope={} target={} frames={} taskId={}",
                scope, target, frames.size(), run == null ? null : run.taskId());
            // 仅记录确定性技术检查后的待人工状态；不写 PASS，视觉质量结论留给审片人。
            return new QualityReport(target, scope, Verdict.HUMAN_REVIEW, null, List.of(), List.of(), frames, Map.of());
        }
        var worldIds = shots.stream().map(ShotPlan::world).toList();
        var visual = plan.visual().body();
        var facts = shots.stream().flatMap(shot -> shot.evidenceRefs().stream()).collect(java.util.stream.Collectors.toSet());
        var input = new LinkedHashMap<String, Object>();
        input.put("reviewScope", scope);
        boolean opening = "opening".equals(scope);
        // 实现方式决定画面该按什么标准看：声明式是几何示意，不是写实摄影。
        input.put("shots", shots.stream().map(shot -> {
            var view = new java.util.LinkedHashMap<String, Object>();
            int endMs = opening ? Math.min(shot.endMs(), OPENING_MS) : shot.endMs();
            view.put("shotId", shot.shotId());
            view.put("startMs", shot.startMs());
            view.put("endMs", endMs);
            view.put("caption", shot.caption());
            view.put("composition", shot.composition());
            view.put("world", shot.world());
            view.put("transitionOut", shot.transitionOut());
            view.put("actions", opening ? shot.actions().stream().filter(action -> action.timeMs() < endMs).toList() : shot.actions());
            view.put("visualMethod", shot.visualMethod());
            view.put("implementation", implementation(shot, rendered));
            return view;
        }).toList());
        input.put("samples", frames);
        if (motionProfile != null && !motionProfile.isNull() && !motionProfile.isEmpty()) {
            input.put("motionProfile", motionProfile);
        }
        input.put("facts", plan.direction().knowledge().body().facts().stream().filter(fact -> facts.contains(fact.id())).toList());
        input.put("worlds", visual.worlds().stream().filter(world -> worldIds.contains(world.id())).toList());
        // 审片点名母题漂移的前提是它知道每个母题该长什么样；只给被取样镜头引用的那些。
        var motifs = forShots(visual, shots).motifs();
        if (!motifs.isEmpty()) {
            input.put("motifs", motifs);
        }
        if (!"shot".equals(scope)) {
            input.put("continuityRules", visual.continuityRules());
        }
        if ("full-film".equals(scope)) {
            input.put("story", plan.direction().creative().body());
        } else if (opening) {
            input.put("hook", plan.direction().creative().body().hook());
            input.put("storyGrammarId", plan.direction().creative().body().storyGrammarId());
        }
        if ("shot".equals(scope) || "shot-group".equals(scope)) {
            input.put("storyGrammarId", plan.direction().creative().body().storyGrammarId());
        }
        try {
            return reviewWithRetry(run, scope, target, shots, sheet, frames, JSON.writeValueAsString(input));
        } catch (HeronBusinessException e) {
            if (!"creative_review_invalid".equals(e.getCode())) {
                throw e;
            }
            // 评委回复解析不了是技术故障，不是镜头质量问题：不判 PASS、不烧镜头返工，
            // 报告照记审片坐标；生产继续，整片审片按失败关闭（creative_qa 闸不放行）。
            String detail = e.getMessage();
            reviewParseFailure.compareAndSet(null, detail);
            log.warn("审片结论解析失败，按失败关闭继续生产：{}", detail);
            String evidence = sheet == null ? "" : sheet.getFileName().toString();
            return new QualityReport(target, REVIEW_PARSE_FAILED, Verdict.REJECT, null,
                List.of(new QualityFinding(REVIEW_PARSE_FAILED, "MAJOR", detail,
                    "shot".equals(scope) ? target : null, evidence)), List.of(), frames, Map.of());
        }
    }

    private static boolean fileEmpty(Path file) {
        try {
            return Files.size(file) <= 0;
        } catch (IOException e) {
            return true;
        }
    }

    /**
     * 调用视觉评委并解析结论；解析失败只重问评委，不烧镜头返工预算。
     * 历史上开场审片一次 JSON 缺分隔符就中止整片、单镜一次就烧掉一次返工尝试。
     * 预算耗尽抛 {@code creative_review_invalid}，由调用方转成 {@code review_parse_failed} 的失败报告，不中止生产。
     *
     * @param run    生产运行
     * @param scope  审片范围（shot / shot-group / opening / full-film）
     * @param target 审片对象标识
     * @param shots  取样覆盖的镜头
     * @param sheet  联络表文件
     * @param frames 送审帧清单
     * @param input  评委输入 JSON
     * @return 解析后的质量结论
     */
    QualityReport reviewWithRetry(ProductionRunVo run, String scope, String target, List<ShotPlan> shots,
                                  Path sheet, List<ReviewFrame> frames, String input) {
        RuntimeException last = null;
        for (int attempt = 0; attempt <= REVIEW_RETRIES; attempt++) {
            String raw = reviewer.reviewCreativeFrames(run, scope, input, sheet);
            // jev 仲裁（未配置即旁路）：聊天评委结论不自洽时视同解析失败，重问评委，不烧返工预算。
            Boolean arbitration = reviewer.arbitrateWithJev(run, scope, target, raw);
            if (Boolean.FALSE.equals(arbitration)) {
                last = new IllegalStateException("jev 仲裁否决：评委结论不自洽");
                log.warn("{} {} 审片结论被 jev 仲裁否决（第 {}/{} 次），重问评委", scope, target, attempt + 1, REVIEW_RETRIES + 1);
                continue;
            }
            try {
                return CreativeReview.parse(scope, target, shots, sheet, frames, raw);
            } catch (RuntimeException e) {
                last = e;
                log.warn("{} {} 审片结论不合法（第 {}/{} 次）：{}", scope, target, attempt + 1, REVIEW_RETRIES + 1, e.getMessage());
            }
        }
        throw new HeronBusinessException(409, "creative_review_invalid",
            scope + " " + target + "：视觉质量结论不合法：" + last.getMessage(), last);
    }
}
