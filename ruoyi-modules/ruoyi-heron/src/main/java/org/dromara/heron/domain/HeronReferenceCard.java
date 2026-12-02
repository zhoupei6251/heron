package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** 导演参考卡；新入库的草稿不直接投喂模型。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_reference_card")
public class HeronReferenceCard extends BaseEntity {

    @TableId
    private Long id;
    /** 出处稳定键，重试时用于去重。 */
    private String cardKey;
    private String sourceRepo;
    private String sourcePath;
    private String sourceUrl;
    /** 旧分镜引用的文件货架 ID；非空表示该卡在切换前已可用。 */
    private String legacyCardId;
    private String title;
    private String status;
    private String rawBody;
    private String adaptedBody;
    /** 编辑中的调和稿；上架才会替换 adaptedBody。 */
    private String adaptedFields;
    @Version
    private Integer version;
    @TableLogic
    private String delFlag;
}
