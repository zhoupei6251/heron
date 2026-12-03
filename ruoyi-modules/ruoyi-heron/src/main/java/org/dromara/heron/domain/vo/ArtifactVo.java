package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronArtifact;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 产物展示对象；storageKey 不对外暴露。 */
@Data
@AutoMapper(target = HeronArtifact.class)
public class ArtifactVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String artifactId;
    private Long projectId;
    private Long runId;
    private Long runTaskId;
    private Long versionId;
    private String artifactType;
    private String fileName;
    private String mediaType;
    private Long bytes;
    private String sha256;
    private String status;
    private LocalDateTime createTime;
}
