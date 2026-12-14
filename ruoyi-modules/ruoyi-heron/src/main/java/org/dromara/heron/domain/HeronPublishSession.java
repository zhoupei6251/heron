package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 平台账号当前登录态；只存状态和版本号，不存 Cookie 明文。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_publish_session")
public class HeronPublishSession extends BaseEntity {
    @TableId
    private Long id;
    private String publishAccountId;
    private Integer generation;
    private String status;
    private LocalDateTime lastVerifiedAt;
    private String lastResultCode;
    private String browserVersion;
    private LocalDateTime profileUpdatedAt;
}
