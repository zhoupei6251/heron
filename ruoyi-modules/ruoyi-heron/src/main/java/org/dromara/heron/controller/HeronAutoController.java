package org.dromara.heron.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.service.impl.shared.support.HeronNewsProperties;
import org.dromara.heron.domain.bo.StrategyOverrideBo;
import org.dromara.heron.service.impl.shared.production.NewsAutoService;
import org.dromara.heron.service.impl.shared.research.StrategyReferenceService;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 自动产出开关：查看状态、随时暂停/恢复；改 cron 仍走部署配置。
 *
 * <p>手动触发不受「自动开关」与「暂停」限制——那两个开关管的是无人值守，不是人的明确意图。
 * 改动类接口统一要求 {@code heron:newsWork:review}，状态查看要求 {@code heron:production:query}。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/auto")
public class HeronAutoController extends BaseController {
    private final NewsAutoService auto;
    private final HeronNewsProperties news;
    private final StrategyReferenceService references;

    /**
     * 自动产出当前状态：配置开关、运行时暂停、自动确认与槽位表。
     *
     * <p>权限 {@code heron:production:query}。
     *
     * @return {@code enabled} 配置开关、{@code paused} 运行时暂停、{@code confirmEnabled} 自动确认、{@code slots} 槽位表
     */
    @SaCheckPermission("heron:production:query")
    @GetMapping("/status")
    public R<Map<String, Object>> status() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("enabled", news.isAutoEnabled());
        status.put("paused", auto.paused());
        status.put("confirmEnabled", news.isAutoConfirmEnabled());
        status.put("slots", news.getAutoSlots());
        return R.ok(status);
    }

    /**
     * 手动触发一次自动产出，使用 {@code manual-yyyyMMddHHmmss} 临时槽位。
     *
     * <p>人工触发不受自动开关与暂停限制；失败也会在槽位表留痕，因此回读槽位即可给出确定回答。
     * 权限 {@code heron:newsWork:review}。
     *
     * @return 槽位名、槽位状态、失败原因与产出的作品 ID（未产出时对应值为 null）
     */
    @SaCheckPermission("heron:newsWork:review")
    @Log(title = "自动产出", businessType = BusinessType.UPDATE)
    @PostMapping("/run")
    public R<Map<String, Object>> run() {
        String slot = "manual-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        auto.tick(slot, true);
        var row = auto.slot(slot);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("slot", slot);
        result.put("status", row == null ? null : row.getStatus());
        result.put("detail", row == null ? null : row.getDetail());
        result.put("workId", row == null ? null : row.getWorkId());
        return R.ok(result);
    }

    /**
     * 人工暂停自动产出；暂停原因记为 manual，健康概览据此区分「人停了」与「刹车拉下来的」。
     *
     * <p>权限 {@code heron:newsWork:review}。
     */
    @SaCheckPermission("heron:newsWork:review")
    @Log(title = "自动产出", businessType = BusinessType.UPDATE)
    @PostMapping("/pause")
    public R<Void> pause() {
        auto.pause(true);
        return R.ok();
    }

    /**
     * 恢复自动产出。
     *
     * <p>权限 {@code heron:newsWork:review}。
     */
    @SaCheckPermission("heron:newsWork:review")
    @Log(title = "自动产出", businessType = BusinessType.UPDATE)
    @PostMapping("/resume")
    public R<Void> resume() {
        auto.pause(false);
        return R.ok();
    }

    /**
     * 记一条人工策略覆盖。
     *
     * <p>覆盖只追加不改写原决策：解除要再写一条 unlock。锁必须带到期时间——
     * 没有期限的锁会永久改变生产策略，以后没人说得清它是什么时候开始的。
     *
     * <p>权限 {@code heron:newsWork:review}。
     *
     * @param bo 槽位、动作（lock/veto/override/unlock）、作用域、理由与到期时间；理由必填
     * @throws org.dromara.heron.domain.HeronBusinessException 槽位不存在（404 {@code slot_missing}）、
     *         覆盖记录非法（400 {@code override_invalid}，含缺理由、未知动作、lock 无到期时间）
     */
    @SaCheckPermission("heron:newsWork:review")
    @Log(title = "策略覆盖", businessType = BusinessType.INSERT)
    @PostMapping("/override")
    public R<Void> override(@RequestBody @Valid StrategyOverrideBo bo) {
        references.appendOverride(bo.getSlotDate(), bo.getSlotTime(), new StrategyReferenceService.Override(
            bo.getAction(), bo.getScope(), bo.getValue(), bo.getReason(),
            LoginHelper.getUserId(), LocalDateTime.now(ZoneOffset.UTC), bo.getScopeUntil(), "manual"));
        return R.ok();
    }
}
