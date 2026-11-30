package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronDatasetUsage;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 数据看板使用账本展示对象：某条视频版本用了哪个源、哪个指标的哪一版数据。
 *
 * <p>完成才记账：失败或重跑不占用 7 天去重窗口，所以这里只有真正产出过的使用记录。
 */
@Data
@AutoMapper(target = HeronDatasetUsage.class)
public class HeronDatasetUsageVo implements Serializable {
    private Long id;
    /** 使用到的数据源 key。 */
    private String sourceKey;
    /** 使用主体；当前优先落指标 key，取不到时退回 source_key，单源多实体上线后再收紧。 */
    private String entity;
    /** 指标 key。 */
    private String metric;
    /** 使用该数据的视频版本 id。 */
    private Long versionId;
    /** 记账时间，即版本成功完成的时刻。 */
    private LocalDateTime usedAt;
}
