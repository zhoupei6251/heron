package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** 导演参考卡的读侧实体。新导入的原始卡不直接投喂模型。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_reference_card")
public class HeronReferenceCard extends BaseEntity {

    @TableId
    private Long id;
    /** 旧分镜引用的文件货架 ID；非空表示该卡在切换前已可用。 */
    private String legacyCardId;
    private String title;
    private String status;
    private String rawBody;
    private String adaptedBody;
    @TableLogic
    private String delFlag;
}
