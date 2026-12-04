package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 可复用主题根对象；来源内容不可信，主题只保存规范化身份。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_topic")
public class HeronTopic extends BaseEntity {
    @TableId
    private Long id;
    private String canonicalKey;
    private String title;
    private String category;
    private String entityKeys;
    private String status;
    private LocalDateTime firstSeenAt;
    private LocalDateTime lastSeenAt;
}
