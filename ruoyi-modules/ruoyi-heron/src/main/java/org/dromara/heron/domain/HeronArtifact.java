package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/**
 * 产物目录行：只存存储定位、指纹与版本关系，文件本体不进数据库。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_artifact")
public class HeronArtifact extends BaseEntity {

    @TableId private Long id;

    /** 逻辑产物标识，如 mp4 / contact_sheet；同一 Run 内唯一。 */
    private String artifactId;

    private Long projectId;

    /** ARTICLE / VIDEO；跨产线目录查询按它区分项目域。 */
    private String projectType;

    private Long runId;

    private Long runTaskId;

    private Long versionId;

    private String artifactType;

    private String fileName;

    private String mediaType;

    /** 本地/OSS 存储定位，仅内部使用。 */
    private String storageKey;

    private Long bytes;

    private String sha256;

    private String status;

    private String metadata;
}
