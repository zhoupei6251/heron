package org.dromara.heron.video.auto;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.api.IAutoPauseStore;
import org.dromara.heron.domain.EditorialChoice;
import org.dromara.heron.domain.EditorialDecision;
import org.dromara.heron.domain.HeronAutoSlot;
import org.dromara.heron.intake.research.EditorialDecisionService;
import org.dromara.heron.intake.research.OpportunityScore;
import org.dromara.heron.persistence.mapper.HeronAutoSlotMapper;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 槽位账本：槽位幂等占位、失败补跑、结果与决策落库，以及连续失败时的自动刹车。
 *
 * <p>自 {@link VideoAutoService} 原样拆出。槽位幂等键仍是日期+时刻，补跑额度、补跑间隔、
 * 刹车阈值与人工触发不参与刹车的规矩都没有改。
 */
@Slf4j
final class VideoAutoSlotLedger {
    /**
     * 失败槽位最多补跑次数。
     *
     * <p>补跑不是重试同一件事：中间隔着补跑间隔，候选池会重新建，失败原因可能已经变了。
     * 一次就够——两次连着补还是同一种失败，只是多烧模型调用。
     */
    private static final int MAX_SLOT_RETRIES = 1;
    /** 补跑间隔：刚失败就重跑等于原地重试，原因没变。 */
    private static final int RETRY_DELAY_MINUTES = 30;
    /**
     * 连续这么多个槽位失败就自动暂停自动产出。
     *
     * <p>与 {@code DatasetFetchService.MAX_CONSECUTIVE_FAILURES} 同一条规矩：
     * 连续失败够多次才处置，单次抖动只留痕。三个槽位一天全废，就不是抖动而是链路坏了。
     */
    static final int AUTO_STOP_FAILURE_STREAK = 3;

    private final HeronAutoSlotMapper slotMapper;
    private final IAutoPauseStore pauseStore;
    private final Clock clock;

    VideoAutoSlotLedger(HeronAutoSlotMapper slotMapper, IAutoPauseStore pauseStore, Clock clock) {
        this.slotMapper = slotMapper;
        this.pauseStore = pauseStore;
        this.clock = clock;
    }

    /** 自动产出当前是否暂停（人工暂停或健康刹车自行拉下）。 */
    boolean paused() {
        return pauseStore.paused();
    }

    /** 人工暂停/恢复自动产出；暂停会写入 manual 原因，供健康概览区分「人停了」和「刹车拉下来的」。 */
    void pause(boolean paused) {
        // 人按下的暂停也写原因：健康概览要能区分「人停了」和「刹车自己拉下来的」
        pauseStore.pause(paused, paused ? "manual: 人工暂停自动产出" : null);
    }

    /** 回读今天某个槽位的结果；手动触发后用它给调用方一个确定的回答。 */
    HeronAutoSlot slot(String slotTime) {
        return slotMapper.selectOne(QueryBuilder.lambda(HeronAutoSlot.class)
            .eq(HeronAutoSlot::getSlotDate, LocalDate.now(clock))
            .eq(HeronAutoSlot::getSlotTime, slotTime).last("LIMIT 1").build());
    }

    /**
     * 占下槽位：插入成功即本槽位第一次触发。
     *
     * @return false 表示这次不该再跑（已产出、有意空槽或补跑额度用完）
     */
    boolean open(HeronAutoSlot slot, LocalDateTime now) {
        try {
            slotMapper.insert(slot);
            return true;
        } catch (DuplicateKeyException e) {
            // 同一槽位重复触发：产出过的以第一次为准；失败过的允许补跑，额度用完就停
            return resumeFailed(slot, now);
        }
    }

    /** 今天到了补跑时间的失败槽位：只认 failed 且额度没用完、且已经过了补跑间隔的。 */
    List<HeronAutoSlot> retryDue(LocalDateTime now, int limit) {
        return slotMapper.selectList(QueryBuilder.lambda(HeronAutoSlot.class)
            .eq(HeronAutoSlot::getSlotDate, LocalDate.now(clock))
            .eq(HeronAutoSlot::getStatus, "failed")
            .lt(HeronAutoSlot::getRetryCount, MAX_SLOT_RETRIES)
            .le(HeronAutoSlot::getUpdateTime, now.minusMinutes(RETRY_DELAY_MINUTES))
            .orderByAsc(HeronAutoSlot::getUpdateTime)
            .last("LIMIT " + limit).build());
    }

    /** 失败槽位可不可以再跑一次：只有 failed 且额度没用完才算。 */
    static boolean retryable(String status, Integer retryCount) {
        return "failed".equals(status) && (retryCount == null ? 0 : retryCount) < MAX_SLOT_RETRIES;
    }

    /**
     * 把同一槽位重新置为 running 并记一次补跑；不能补就跑原来的幂等语义。
     *
     * <p>只动失败槽位：produced 重跑会重复产出，skipped 是有意的空槽（没素材、今天不发、
     * 自动没开），把它们改成 running 等于把「有意的决定」当成故障。
     */
    private boolean resumeFailed(HeronAutoSlot slot, LocalDateTime now) {
        HeronAutoSlot existing = slotMapper.lambda()
            .eq(HeronAutoSlot::getSlotDate, slot.getSlotDate())
            .eq(HeronAutoSlot::getSlotTime, slot.getSlotTime())
            .one();
        if (existing == null || !retryable(existing.getStatus(), existing.getRetryCount())) {
            return false;
        }
        int retries = (existing.getRetryCount() == null ? 0 : existing.getRetryCount()) + 1;
        slot.setRetryCount(retries);
        slotMapper.lambda()
            .set(HeronAutoSlot::getStatus, "running")
            .set(HeronAutoSlot::getRetryCount, retries)
            .set(HeronAutoSlot::getUpdateTime, now)
            .eq(HeronAutoSlot::getSlotDate, slot.getSlotDate())
            .eq(HeronAutoSlot::getSlotTime, slot.getSlotTime())
            .update();
        log.info("槽位失败后补跑 slot={} retry={}", slot.getSlotTime(), retries);
        return true;
    }

    /** 候选在最终选择确定后才记：之前记的是「预选候选」，会与实际生产的那条不符。 */
    void markCandidate(HeronAutoSlot slot, Long candidateId) {
        slotMapper.lambda().set(HeronAutoSlot::getCandidateId, candidateId)
            .eq(HeronAutoSlot::getSlotDate, slot.getSlotDate())
            .eq(HeronAutoSlot::getSlotTime, slot.getSlotTime()).update();
    }

    /**
     * 决策结构化落库。detail 只是一段给人看的文本，编辑策划页要能回答「它看到了什么、为什么这么选」。
     *
     * <p>selected_line 写的是**实际执行线**：早写会把「总编辑想走数据看板、实际走了解说」记反。
     * 总编辑原判线与回退原因放进 pool_json.decision，两者都留才谈得上追溯。
     */
    void markDecision(HeronAutoSlot slot, EditorialDecision decision,
                      EditorialDecisionService.Pools pools, EditorialChoice choice,
                      List<OpportunityScore> scores) {
        slotMapper.lambda()
            .set(HeronAutoSlot::getSelectedLine, VideoAutoDecisionTrail.executedLine(decision, choice))
            .set(HeronAutoSlot::getEditorialIntent, VideoAutoDecisionTrail.clip(decision.editorialIntent(), 500))
            .set(HeronAutoSlot::getDecisionReason,
                VideoAutoDecisionTrail.clip(VideoAutoDecisionTrail.decisionReason(decision, choice), 500))
            .set(HeronAutoSlot::getPoolJson, VideoAutoDecisionTrail.decisionTrail(pools, decision, choice, scores))
            .set(HeronAutoSlot::getUpdateTime, LocalDateTime.now(clock))
            .eq(HeronAutoSlot::getSlotDate, slot.getSlotDate())
            .eq(HeronAutoSlot::getSlotTime, slot.getSlotTime())
            .update();
    }

    void finish(HeronAutoSlot slot, String status, String detail, Long workId) {
        slotMapper.lambda()
            .set(HeronAutoSlot::getStatus, status)
            .set(HeronAutoSlot::getDetail, VideoAutoDecisionTrail.clip(detail, 2000))
            .set(HeronAutoSlot::getWorkId, workId)
            .set(HeronAutoSlot::getUpdateTime, LocalDateTime.now(clock))
            .eq(HeronAutoSlot::getSlotDate, slot.getSlotDate())
            .eq(HeronAutoSlot::getSlotTime, slot.getSlotTime())
            .update();
    }

    /**
     * 记一个失败槽位，并检查要不要自动刹车。
     *
     * <p>为什么人工触发不参与：人按下的那一次由人决定下一次。人白天连着试了三次都没成，
     * 说明眼下这条片子有问题，不代表无人值守该停——停了反而会让人半夜发现今天没有产出。
     */
    void failed(HeronAutoSlot slot, String detail, boolean manual) {
        finish(slot, "failed", detail, null);
        if (manual) {
            return;
        }
        autoStopIfFailing(detail);
    }

    /**
     * 连续失败够多就把自动产出停掉，并把原因写进暂停标记。
     *
     * <p>照 {@code DatasetFetchService} 的成熟模式：连续失败才判死，单次抖动只记计数。
     * 不设冷却时间——自动暂停是要人确认的事，恢复必须是显式动作。
     */
    private void autoStopIfFailing(String lastDetail) {
        if (paused()) {
            return;
        }
        int streak = consecutiveFailedStreak(recentSlotStatuses(LocalDateTime.now(clock)));
        if (streak < AUTO_STOP_FAILURE_STREAK) {
            return;
        }
        String reason = "auto_stop: 连续 " + streak + " 个槽位失败，已自动暂停自动产出（"
            + VideoAutoDecisionTrail.clip(lastDetail, 200) + "）；确认原因后点「恢复」";
        pauseStore.pause(true, reason);
        log.warn("自动产出已自动暂停: {}", reason);
    }

    /** 今天最近几个槽位（含刚写完的这一行）的状态，按更新时间从近到远。 */
    private List<String> recentSlotStatuses(LocalDateTime now) {
        try {
            return slotMapper.selectList(QueryBuilder.lambda(HeronAutoSlot.class)
                .eq(HeronAutoSlot::getSlotDate, now.toLocalDate())
                .orderByDesc(HeronAutoSlot::getUpdateTime)
                .last("LIMIT " + AUTO_STOP_FAILURE_STREAK).build()).stream()
                .map(HeronAutoSlot::getStatus)
                .toList();
        } catch (RuntimeException e) {
            // 刹车读数失败不能让槽位本身失败：这一次产出该怎么收尾已经定了
            log.warn("读取最近槽位状态失败，跳过自动刹车检查: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 末尾连续失败的个数。入参顺序是「从最近到更早」，遇到第一个非 failed 就停。
     *
     * <p>只数末尾：中间成功过一次，说明链路是通的，后面的失败各有各的原因，不该合并成一次刹车。
     */
    static int consecutiveFailedStreak(List<String> statusesNewestFirst) {
        int streak = 0;
        for (String status : statusesNewestFirst) {
            if (!"failed".equals(status)) {
                break;
            }
            streak++;
        }
        return streak;
    }
}
