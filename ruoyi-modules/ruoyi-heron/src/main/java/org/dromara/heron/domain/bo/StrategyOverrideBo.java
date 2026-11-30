package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 人工策略覆盖请求。
 *
 * <p>覆盖只追加不改写原决策：解除要再写一条 unlock，删记录等于让策略被悄悄改过。
 * 锁必须带到期时间——没有期限的锁会永久改变生产策略，以后没人说得清是什么时候开始的。
 */
@Data
public class StrategyOverrideBo implements Serializable {

    /** 锁定的槽位日期。 */
    @NotNull
    private LocalDate slotDate;

    /** 锁定的槽位标识，直接用配置里的 cron 表达式；改 cron 等于换槽位。 */
    @NotBlank
    private String slotTime;

    /** 动作：lock / veto / override / unlock。 */
    @NotBlank
    private String action;

    /** 作用域：维度或 维度:分组，如 column:market；匹配时维度不区分大小写。 */
    @NotBlank
    private String scope;

    /** 被作用的值；锁一个维度时可以留空。 */
    private String value;

    /** 为什么这么锁；必填，否则以后说不清。 */
    @NotBlank
    @Size(max = 500)
    private String reason;

    /** 锁的到期时间；lock 必填，其它动作可空；过期的锁不再生效。 */
    private LocalDateTime scopeUntil;
}
