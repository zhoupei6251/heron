package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 数据看板使用账本：完成才记账，失败或重跑不占用去重窗口。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_dataset_usage")
public class HeronDatasetUsage extends BaseEntity {
    @TableId private Long id;
    /** 数据源 key；当前去重窗口按它回溯。 */
    private String sourceKey;
    /** 实体名；当前实现先落指标 key，单源多实体上线后再改回实体。去重暂按 sourceKey。 */
    private String entity;
    /** 指标 key。 */
    private String metric;
    /** 消费该数据的作品版本。 */
    private Long versionId;
    /** 记账时间；去重窗口按它计算。 */
    private LocalDateTime usedAt;
}
