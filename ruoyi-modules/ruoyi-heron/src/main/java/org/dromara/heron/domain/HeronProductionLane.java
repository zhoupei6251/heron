package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;
import org.dromara.heron.domain.enums.ProductionBizType;

/**
 * 生产容量锁行：每个执行队列一行，作为 Worker 串行化锁锚点。
 *
 * <p>提交、领取与采集时对行加 {@code SELECT ... FOR UPDATE}，让同一条线上的操作串行执行；
 * 缺行表示该线未初始化，调用方按能力缺失拒绝。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_production_lane")
public class HeronProductionLane extends BaseEntity {

    /** 执行队列名（{@link org.dromara.heron.domain.enums.ProductionBizType} 枚举名）；表主键。 */
    @TableId(value = "biz_type")
    private String bizType;
}
