package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 实验账号分配(Assignment)：确定性哈希分配，落库为准。
 *
 * <p>唯一键 {@code (experimentId, experimentVersion, accountId)} 保证同账号同实验同版本
 * 只有一个分配；后续读取以库行为准，不在内存里重算覆盖。{@code publicationRef} 非空即
 * 已有发布回执，此后实验变量与分配身份不得重写。
 */
@Data
@TableName("heron_content_strategy_assignment")
public class HeronContentStrategyAssignment implements Serializable {

    @TableId
    private Long id;

    private Long experimentId;

    /** 分配时冻结的实验版本快照。 */
    private Integer experimentVersion;

    private String accountId;

    /** CONTROL / TREATMENT。 */
    private String arm;

    /** 确定性分配键：experimentId:version:accountId 稳定哈希。 */
    private String assignmentKey;

    private LocalDateTime assignedAt;

    /** 实验身份冻结时点。 */
    private LocalDateTime frozenAt;

    /** 发布回执/冻结包引用；非空后禁止重写身份。 */
    private String publicationRef;
}
