package org.dromara.heron.app.controller.intake;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.heron.article.workbench.ArticleLaunchService;
import org.dromara.heron.intake.topic.TopicCandidate;
import org.dromara.heron.article.workbench.TopicArticleLaunchService;
import org.dromara.heron.intake.topic.TopicDecisionService;
import org.dromara.heron.intake.topic.TopicIngestService;
import org.dromara.heron.intake.topic.TopicQueryService;
import org.dromara.heron.intake.topic.TopicReservationService;
import org.dromara.heron.intake.topic.TopicSnapshotService;
import org.dromara.heron.video.workbench.TopicVibeLaunchService;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronTopicReservation;
import org.dromara.heron.domain.HeronTopicSnapshot;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

/** Topic Engine：来源接入、冻结快照、人工决策与唯一认领。 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/topics")
public class TopicController {

    private final TopicIngestService ingest;
    private final TopicQueryService query;
    private final TopicSnapshotService snapshots;
    private final TopicDecisionService decisions;
    private final TopicReservationService reservations;
    private final TopicArticleLaunchService articleLaunches;
    private final TopicVibeLaunchService vibeLaunches;
    private final HeronAccessService access;

    @GetMapping
    @SaCheckPermission("heron:topic:query")
    public R<PageResult<HeronTopic>> page(PageQuery pageQuery) {
        return R.ok(query.page(pageQuery));
    }

    @PostMapping("/ingest")
    @SaCheckPermission("heron:topic:add")
    @Log(title = "Topic 来源接入", businessType = BusinessType.INSERT, isSaveRequestData = false)
    public R<HeronTopic> ingest(@Valid @RequestBody IngestRequest input) {
        long actor = access.requireActor();
        return R.ok(ingest.upsert(new TopicCandidate(input.title(), input.category(), input.sourceType(),
            input.sourceItemId(), input.url(), input.publisher(), input.rankNo(), input.publishedAt(),
            input.bodyStatus(), input.heat()), actor));
    }

    @GetMapping("/snapshots")
    @SaCheckPermission("heron:topic:query")
    public R<List<HeronTopicSnapshot>> snapshots(@RequestParam(defaultValue = "20") int limit) {
        return R.ok(snapshots.recent(limit));
    }

    @PostMapping("/snapshots")
    @SaCheckPermission("heron:topic:decide")
    @Log(title = "Topic 冻结快照", businessType = BusinessType.INSERT)
    public R<TopicSnapshotService.SnapshotView> createSnapshot(@RequestBody(required = false) SnapshotRequest input) {
        long actor = access.requireActor();
        return R.ok(snapshots.create(input == null ? List.of() : input.topicIds(),
            input == null || input.limit() == null ? 0 : input.limit(), actor));
    }

    @GetMapping("/snapshots/{id}")
    @SaCheckPermission("heron:topic:query")
    public R<TopicSnapshotService.SnapshotView> snapshot(@PathVariable long id) {
        return R.ok(snapshots.get(id));
    }

    @PostMapping("/{id}/decisions")
    @SaCheckPermission("heron:topic:decide")
    @Log(title = "Topic 人工决策", businessType = BusinessType.UPDATE)
    public R<TopicSnapshotService.SnapshotView> decide(@PathVariable long id, @Valid @RequestBody DecisionRequest input) {
        long actor = access.requireActor();
        return R.ok(snapshots.manualDecision(input.snapshotId(), id, input.decision(), input.angle(),
            input.reason(), actor));
    }

    @GetMapping("/snapshots/{id}/decisions")
    @SaCheckPermission("heron:topic:query")
    public R<List<HeronTopicDecision>> snapshotDecisions(@PathVariable long id) {
        return R.ok(decisions.list(id));
    }

    @PostMapping("/snapshots/{snapshotId}/items/{itemId}/decisions")
    @SaCheckPermission("heron:topic:decide")
    @Log(title = "Topic 决策冻结", businessType = BusinessType.INSERT)
    public R<HeronTopicDecision> decideItem(@PathVariable long snapshotId, @PathVariable long itemId,
                                            @Valid @RequestBody ItemDecisionRequest input) {
        return R.ok(decisions.decide(snapshotId, itemId, input.line(), input.accountId(),
            input.angle(), access.requireActor()));
    }

    @PostMapping("/decisions/{id}/reservations")
    @SaCheckPermission("heron:topic:reserve")
    @Log(title = "Topic 按决策认领", businessType = BusinessType.INSERT)
    public R<HeronTopicReservation> claimDecision(@PathVariable long id) {
        return R.ok(reservations.claimDecision(id, access.requireActor()));
    }

    @PostMapping("/decisions/{id}/article-runs")
    @SaCheckPermission(value = {"heron:topic:reserve", "heron:articleProject:generate"}, mode = SaMode.AND)
    @Log(title = "Topic 启动图文", businessType = BusinessType.INSERT)
    public R<TopicArticleLaunchService.Launch> launchArticle(@PathVariable long id,
                                                             @Valid @RequestBody(required = false) LaunchRequest input) {
        return R.ok(articleLaunches.launch(id, new TopicArticleLaunchService.Command(
            input == null ? null : input.title(), input == null ? null : input.url(),
            input == null ? null : input.selector(), input == null ? null : input.sourceId(),
            input == null ? null : input.accountId(), input == null ? null : input.provider(), null,
            input == null ? null : input.formatProfile(),
            input == null ? List.of() : input.supplementarySources().stream()
                .map(source -> new ArticleLaunchService.SourceSpec(source.url(), source.selector(),
                    source.sourceId(), source.publisher())).toList(),
            input == null ? null : input.topic()),
            access.requireActor()));
    }

    @PostMapping("/decisions/{id}/vibe-runs")
    @SaCheckPermission(value = {"heron:topic:reserve", "heron:newsWork:review"}, mode = SaMode.AND)
    @Log(title = "Topic 启动 Vibe", businessType = BusinessType.INSERT)
    public R<TopicVibeLaunchService.Launch> launchVibe(@PathVariable long id,
                                                       @RequestBody(required = false) VibeLaunchRequest input) {
        return R.ok(vibeLaunches.launch(id, new TopicVibeLaunchService.Command(
            input == null ? null : input.title(), input == null ? null : input.sourceId(),
            input == null ? null : input.url(), input == null ? null : input.accountId(),
            input == null ? null : input.genre()), access.requireActor()));
    }

    @PostMapping("/{id}/reservations")
    @SaCheckPermission("heron:topic:reserve")
    @Log(title = "Topic 认领", businessType = BusinessType.INSERT)
    public R<HeronTopicReservation> claim(@PathVariable long id, @Valid @RequestBody ReservationRequest input) {
        long actor = access.requireActor();
        return R.ok(reservations.claim(id, input.line(), input.accountId(), input.angle(), actor));
    }

    @PostMapping("/reservations/{id}/release")
    @SaCheckPermission("heron:topic:reserve")
    @Log(title = "Topic 释放认领", businessType = BusinessType.UPDATE)
    public R<HeronTopicReservation> release(@PathVariable long id) {
        return R.ok(reservations.release(id, access.requireActor()));
    }

    @GetMapping("/reservations")
    @SaCheckPermission("heron:topic:query")
    public R<List<HeronTopicReservation>> activeReservations(@RequestParam(required = false) String accountId) {
        return R.ok(reservations.active(accountId));
    }

    public record IngestRequest(@NotBlank @Size(max = 300) String title, @Size(max = 64) String category,
                                @Size(max = 32) String sourceType, @Size(max = 191) String sourceItemId,
                                @Size(max = 2048) String url, @Size(max = 200) String publisher,
                                Integer rankNo, LocalDateTime publishedAt, @Size(max = 24) String bodyStatus,
                                Double heat) {
    }

    public record SnapshotRequest(List<Long> topicIds, Integer limit) {
    }

    public record DecisionRequest(@NotBlank String decision, @Size(max = 500) String angle,
                                  @Size(max = 1000) String reason, long snapshotId) {
    }

    public record ReservationRequest(@Size(max = 24) String line, @NotBlank @Size(max = 64) String accountId,
                                     @Size(max = 500) String angle) {
    }

    public record ItemDecisionRequest(@Size(max = 16) String line, @NotBlank @Size(max = 64) String accountId,
                                      @Size(max = 500) String angle) {
    }

    /**
     * 启动请求：路径上的 decisionId 是唯一生产路由权威；body 里的 title/url/selector/sourceId
     * 只做与冻结快照的一致性校验，不能覆盖冻结证据，也不能改走另一条生产路径。
     */
    public record LaunchRequest(@Size(max = 300) String title, @Size(max = 2000) String url,
                                @Size(max = 300) String selector, Long sourceId,
                                @Size(max = 64) String accountId, @Size(max = 64) String provider,
                                @Size(max = 32) String formatProfile,
                                @Size(max = 2) List<SourceRequest> supplementarySources,
                                @Size(max = 32) String topic) {
        public LaunchRequest {
            supplementarySources = supplementarySources == null ? List.of() : supplementarySources;
        }
    }

    /** 补充研究来源：URL 与正文选择器必填；来源号缺省只影响可追溯性。 */
    public record SourceRequest(@Size(max = 2000) String url, @Size(max = 300) String selector,
                                Long sourceId, @Size(max = 128) String publisher) {
    }

    public record VibeLaunchRequest(@Size(max = 300) String title, Long sourceId,
                                    @Size(max = 2000) String url,
                                    @Size(max = 64) String accountId,
                                    @Size(max = 32) String genre) {
    }
}
