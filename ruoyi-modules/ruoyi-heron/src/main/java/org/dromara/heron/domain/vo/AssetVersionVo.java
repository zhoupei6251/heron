package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronAssetVersion;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 资产版本展示对象。 */
@Data
@AutoMapper(target = HeronAssetVersion.class)
public class AssetVersionVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long assetId;
    private Integer versionNo;
    private String prompt;
    private String generationConfig;
    private String manifestJson;
    private Long previewArtifactId;
    private String license;
    private String source;
    private String compatibility;
    private String contentHash;
    private String status;
    private LocalDateTime createTime;
}
