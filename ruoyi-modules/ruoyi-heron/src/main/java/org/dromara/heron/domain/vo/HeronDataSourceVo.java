package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronDataSource;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 数据看板数据源注册表展示对象：端点、许可、支持形状与运行期探测状态。
 *
 * <p>只读视图，登记与授权变更走 SQL 迁移。enabled 与 probeStatus 分开：能取到不等于已进产线。
 * 运行期只用真实取数结果回写 probeStatus / probeNote / failureCount，迁移里的初始值不会自己变。
 */
@Data
@AutoMapper(target = HeronDataSource.class)
public class HeronDataSourceVo implements Serializable {
    /** 源主键，也是 dataset/1 契约里的 source_key。 */
    private String sourceKey;
    private String name;
    /** 数据源类别，用于列表筛选与信号口径（类别决定什么算「大变化」）。 */
    private String category;
    /** 实时取数地址。 */
    private String endpoint;
    /** 历史序列地址；源没有历史接口时为空。 */
    private String historyEndpoint;
    private String httpMethod;
    private String dataFormat;
    /** 数据更新节奏，如 realtime / hourly / daily / monthly / annual / mixed。 */
    private String cadence;
    /** 可回溯的历史天数。 */
    private Integer historyDays;
    /** 是否允许商用：true / false / unknown。 */
    private String commercialOk;
    /** 许可条款地址。 */
    private String termsUrl;
    /** 支持的图表形状，逗号分隔，如 line / race / compare / kpi。 */
    private String shapes;
    /** '0' 启用，'1' 停用；停用的源不进候选池。 */
    private String enabled;
    /** 最近一次真实取数的探测结果：ok / blocked（连续失败达到阈值）。 */
    private String probeStatus;
    /** 探测备注，通常是最近一次失败原因。 */
    private String probeNote;
    /** 最近一次取数通过闸的时间，由取数链路回写；选源排序与速览降级用它判断新鲜度。 */
    private LocalDateTime lastUpdated;
    /** 连续取数失败次数；成功一次即清零。 */
    private Integer failureCount;
}
