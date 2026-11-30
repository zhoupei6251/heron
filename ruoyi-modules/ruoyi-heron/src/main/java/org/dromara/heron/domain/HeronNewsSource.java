package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;
import java.time.LocalDateTime;

/** 新闻来源配置与采集租约；采集端点由 N2 提供。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_news_source")
public class HeronNewsSource extends BaseEntity {
    @TableId private Long id;
    private String name;
    private String sourceType;
    private String url;
    private Integer intervalSeconds;
    /** 0 启用，1 停用。 */
    private String enabled;
    /** 源级自动产出开关：'0' 开 '1' 关；新源默认关，人工看过几条再打开。 */
    private String auto;
    private LocalDateTime lastAttemptAt;
    private LocalDateTime lastSuccessAt;
    private LocalDateTime nextFetchAt;
    /** 采集租约令牌：领取采集时生成，写回必须对上它，防止过期采集覆盖新结果。 */
    private String fetchToken;
    /** 采集租约到期时间；过期后其他实例可以重新领取。 */
    private LocalDateTime fetchLeaseUntil;
    /** 连续失败次数；成功采集后清零，用于失败退避。 */
    private Integer failureCount;
    /** 最近一次失败的错误码与原因，成功后清空。 */
    private String errorCode;
    private String errorReason;
}
