package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/**
 * 图文阶段产物缓存：同一项目、同一阶段、同一输入与配置只保留一份输出。
 *
 * <p>缓存键由输入 SHA、提示词指纹、模型和阶段配置共同决定；命中后直接复用产物引用，
 * 不重新调用模型或图库。它不是版本表，也不承载发布准入。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_stage_cache")
public class HeronArticleStageCache extends BaseEntity {
    @TableId
    private Long id;
    private Long projectId;
    private String stageKey;
    private String inputHash;
    private String configHash;
    private Long artifactId;
    private String outputJson;
    private String status;
}
