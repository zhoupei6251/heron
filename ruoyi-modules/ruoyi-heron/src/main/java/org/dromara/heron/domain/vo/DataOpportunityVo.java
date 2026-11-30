package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronDataOpportunity;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 数据机会展示对象：某个公开数据源在给定窗口内算出的确定性信号与评分。
 *
 * <p>只含算出来的事实与判断状态，不含模型表述；判断时看到的原始数据快照留在实体里，不下发。
 */
@Data
@AutoMapper(target = HeronDataOpportunity.class)
public class DataOpportunityVo implements Serializable {
    private Long id;
    /** 产出这条信号的数据源 key，对应 heron_data_source.source_key。 */
    private String sourceKey;
    /** 数据主体；与信号类型、窗口点数一起参与去重，避免把不同实体合成一条机会。 */
    private String entity;
    /** 指标 key，用于在合并后的机会里说明具体指标。 */
    private String metric;
    /** 数据形状：wide / long / rows / geo。 */
    private String shape;
    /** 数据更新节奏，如 realtime / hourly / daily / monthly / annual / mixed。 */
    private String cadence;
    /** 分析窗口请求的数据点数；与 cadence 一起才是完整口径。 */
    private Integer windowPoints;
    /** 实际参与计算的数据点数。 */
    private Integer points;
    /** 数据窗口起点，原样保留上游格式。 */
    private String periodStart;
    /** 数据窗口终点，原样保留上游格式。 */
    private String periodEnd;
    /** 机会评分，0~100；研究分级按它选 L1/L2/L3。 */
    private BigDecimal score;
    /** 信号 JSON：变化率、z-score、新极值、覆盖率等。 */
    private String signals;
    /** 机会标题，一句话说明这条信号。 */
    private String headline;
    /** 机会状态：new 待处理，rejected 已人工淘汰。 */
    private String status;
    /** 人工淘汰理由；非 rejected 时为空。 */
    private String rejectReason;
    /** 被哪条视频版本使用；生产接入后写入，当前链路为空。 */
    private Long usedVersionId;
    /** 信号观察/计算时间。 */
    private LocalDateTime observedAt;
    private LocalDateTime createTime;
}
