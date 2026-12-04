package org.dromara.heron.app.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.heron.content.topic.TopicCandidate;
import org.dromara.heron.content.topic.TopicIngestService;
import org.dromara.heron.content.topic.TopicQueryService;
import org.dromara.heron.content.topic.TopicReservationService;
import org.dromara.heron.content.topic.TopicSnapshotService;
import org.dromara.heron.domain.HeronTopic;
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
    private final TopicReservationService reservations;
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
}
