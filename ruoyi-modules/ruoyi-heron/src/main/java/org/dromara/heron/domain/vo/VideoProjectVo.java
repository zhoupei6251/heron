package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronVideoProject;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 视频项目展示对象；活动 Run 的实时状态由服务端派生。 */
@Data
@AutoMapper(target = HeronVideoProject.class)
public class VideoProjectVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long ownerId;
    private String title;
    private String topic;
    private String description;
    private String originType;
    private Long originRefId;
    private Long legacyWorkId;
    /** 项目状态；活动 Run 终结后由读取时对账刷新。 */
    private String status;
    private Long activeRunId;
    private Long currentVersionId;
    private String projectConfig;
    private Long revision;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    /** 活动 Run 的执行状态；无活动 Run 时为空。 */
    private String activeRunStatus;
    /** 活动 Run 的当前阶段。 */
    private String activeRunStage;
    /** 活动 Run 的进度，0-100。 */
    private Integer activeRunProgress;
}
