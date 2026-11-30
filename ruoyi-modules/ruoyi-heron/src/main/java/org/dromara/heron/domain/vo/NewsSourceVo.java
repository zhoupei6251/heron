package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronNewsSource;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 来源状态，不返回 fetchToken。 */
@Data
@AutoMapper(target = HeronNewsSource.class)
public class NewsSourceVo implements Serializable {
    private Long id;
    private String name;
    private String sourceType;
    private String url;
    /** 采集间隔，秒；失败退避到期后回到这个周期。 */
    private Integer intervalSeconds;
    /** '0' 启用，'1' 停用。 */
    private String enabled;
    /** 源级自动产出开关：'0' 开 '1' 关。 */
    private String auto;
    /** 最近一次开始采集的时间。 */
    private LocalDateTime lastAttemptAt;
    /** 最近一次采集成功的时间。 */
    private LocalDateTime lastSuccessAt;
    /** 下次允许采集的时间，含失败退避；为空表示从未排期。 */
    private LocalDateTime nextFetchAt;
    /** 连续失败次数；成功一次即清零。 */
    private Integer failureCount;
    /** 最近一次失败的错误码。 */
    private String errorCode;
    /** 最近一次失败的说明。 */
    private String errorReason;
}
