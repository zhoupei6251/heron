package org.dromara.heron.app.controller.intake;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.heron.intake.strategy.StrategyObservationService;
import org.dromara.heron.intake.strategy.StrategySuggestionService;
import org.dromara.heron.intake.strategy.VideoMetricAttributionService;
import org.dromara.heron.domain.HeronStrategyObservation;
import org.dromara.heron.domain.HeronStrategySuggestion;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 策略反馈读侧：观察(确定性统计)直出，建议走人工审批。
 *
 * <p>未审批建议不在任何生产路径出现；审批动作必须记录采纳人与原因。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/strategy")
public class StrategyFeedbackController {

    private final StrategyObservationService observations;
    private final StrategySuggestionService suggestions;
    private final VideoMetricAttributionService attribution;
    private final HeronAccessService access;

    /** 策略观察列表：确定性统计，可直接展示。 */
    @SaCheckPermission("heron:newsWork:list")
    @GetMapping("/observations")
    public R<List<HeronStrategyObservation>> observations(@RequestParam(required = false) String line,
                                                          @RequestParam(required = false) String dimension) {
        return R.ok(observations.list(line, dimension));
    }

    /** 待人工审批的建议；仅供审批台读取。 */
    @SaCheckPermission("heron:newsWork:list")
    @GetMapping("/suggestions/pending")
    public R<List<HeronStrategySuggestion>> pending() {
        return R.ok(suggestions.pending());
    }

    /** 生产路径读取入口：只返回已批准建议。 */
    @SaCheckPermission("heron:newsWork:list")
    @GetMapping("/suggestions/consumable")
    public R<List<HeronStrategySuggestion>> consumable(@RequestParam(required = false) String accountId) {
        return R.ok(suggestions.consumable(accountId));
    }

    /** 人工批准建议：记录采纳人、原因与适用账号。 */
    @SaCheckPermission("heron:newsWork:review")
    @PostMapping("/suggestions/{id}/approve")
    public R<HeronStrategySuggestion> approve(@PathVariable long id, @RequestBody ApproveRequest request) {
        long actor = access.requireActor();
        return R.ok(suggestions.approve(id, actor, request.reason(), request.applicableAccountId()));
    }

    /** 人工驳回建议。 */
    @SaCheckPermission("heron:newsWork:review")
    @PostMapping("/suggestions/{id}/reject")
    public R<HeronStrategySuggestion> reject(@PathVariable long id, @RequestBody RejectRequest request) {
        long actor = access.requireActor();
        return R.ok(suggestions.reject(id, actor, request.reason()));
    }

    /** 视频指标身份回溯：Version → Project → TopicDecision；缺环节标 missing。 */
    @SaCheckPermission("heron:newsWork:list")
    @GetMapping("/metrics/{versionId}/attribution")
    public R<VideoMetricAttributionService.Attribution> attribution(@PathVariable long versionId) {
        return R.ok(attribution.attribute(versionId));
    }

    public record ApproveRequest(String reason, String applicableAccountId) {
    }

    public record RejectRequest(String reason) {
    }
}
