package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronAsset;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/** 资产主档展示对象，详情附带版本列表。 */
@Data
@AutoMapper(target = HeronAsset.class)
public class AssetVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String assetType;
    private String code;
    private String name;
    private String description;
    private String status;
    private Long currentVersionId;
    private Long coverArtifactId;
    private String tags;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    /** 详情中的版本列表；列表接口为空。 */
    private List<AssetVersionVo> versions;
}
