package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/**
 * 平台发布账号资源。
 *
 * <p>ownerId 是登录 Heron 的系统用户；publishAccountId 是头条号/百家号等平台账号别名。
 * 当前只落一条 TOUTIAO 记录，但表结构按“一个系统用户多个平台账号”预留。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_publish_account")
public class HeronPublishAccount extends BaseEntity {
    @TableId
    private Long id;
    private Long ownerId;
    private String publishAccountId;
    private String platform;
    private String displayName;
    private String status;
    private String profileRef;
    private String expectedIdentity;
    private String identityMatch;
    private Boolean liveEnabled;
    private Integer dailyQuota;
    private Integer minIntervalMinutes;
    private LocalDateTime lastPublishAt;
    private LocalDateTime pausedUntil;
    private String pauseReason;
}
