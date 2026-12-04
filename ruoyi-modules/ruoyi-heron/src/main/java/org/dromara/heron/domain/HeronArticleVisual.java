package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** 封面或正文视觉槽位；NONE 也是合法决策。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_visual")
public class HeronArticleVisual extends BaseEntity {
    @TableId
    private Long id;
    private Long versionId;
    private String slotId;
    private String role;
    private String decision;
    private String specJson;
    private Long specArtifactId;
    private String assetId;
    private String rightsStatus;
    private String renderHash;
    private String status;
}
