package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/**
 * 可跨项目复用的视觉资产主档；版本不可变。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_asset")
public class HeronAsset extends BaseEntity {

    @TableId private Long id;

    /** CHARACTER / SCENE / PROP / STYLE / BGM / VOICE。 */
    private String assetType;

    /** 同类型内唯一编码。 */
    private String code;

    private String name;

    private String description;

    private String status;

    private Long currentVersionId;

    private Long coverArtifactId;

    private String tags;
}
