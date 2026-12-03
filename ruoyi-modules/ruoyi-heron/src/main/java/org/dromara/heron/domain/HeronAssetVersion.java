package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/**
 * 资产不可变版本：生成参数、预览产物与授权信息。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_asset_version")
public class HeronAssetVersion extends BaseEntity {

    @TableId private Long id;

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
}
