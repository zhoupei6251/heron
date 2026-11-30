package org.dromara.heron.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 对外阶段轨迹，checkpoint 和运行时身份不下发。
 */
@Data
public class ProductionStepVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 阶段名。 */
    private String stage;

    /** 阶段状态：running / succeeded / failed / cancelled。 */
    private String status;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    /** 阶段失败码。 */
    private String errorCode;

    /** 阶段失败说明。 */
    private String errorReason;

    /** 该阶段留下的文件证据，不含存储路径。 */
    private List<ProductionFileVo> evidence;
}
