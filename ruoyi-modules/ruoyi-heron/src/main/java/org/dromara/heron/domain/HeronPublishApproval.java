package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 平台账号的发布/下架授权；应用只能读，不能自己把审批写回。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_publish_approval")
public class HeronPublishApproval extends BaseEntity {
    @TableId
    private Long id;
    private String publishAccountId;
    private String scope;
    private Long evidenceArtifactId;
    private Long approvedBy;
    private LocalDateTime approvedAt;
    private LocalDateTime expiresAt;
    private LocalDateTime revokedAt;
    private String note;
}
