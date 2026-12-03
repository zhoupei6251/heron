package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronRunAsset;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/** Run 资产使用展示对象。 */
@Data
@AutoMapper(target = HeronRunAsset.class)
public class RunAssetVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long runId;
    private Long assetId;
    private Long assetVersionId;
    private String usageRole;
    private String shotRef;
    private String selectionMode;
    private String overrideSnapshot;
    private LocalDateTime createTime;

    /** 展示派生字段。 */
    private String assetType;
    private String assetName;
    private Integer versionNo;
}
