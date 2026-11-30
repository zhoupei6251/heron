package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronNewsWork;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 作品草稿与当前版本、在途任务的安全组合视图。 */
@Data
@AutoMapper(target = HeronNewsWork.class)
public class NewsWorkVo implements Serializable {
    private Long id;
    private Long candidateId;
    private Long ownerId;
    private String title;
    /** 可编辑草稿 JSON。 */
    private String draft;
    /** 乐观锁版本号；草稿保存走显式 CAS，不原地覆盖。 */
    private Long revision;
    private String templateKey;
    private String voiceKey;
    /** 当前版本 id；还没有完成版本时为空。 */
    private Long currentVersionId;
    /** 在途生产任务 id；没有在途任务时为空。 */
    private Long activeTaskId;
    /** 当前版本详情，查询时补入。 */
    private NewsVideoVersionVo currentVersion;
    /** 在途任务详情，查询时从任务表补入。 */
    private ProductionTaskVo activeTask;
    private LocalDateTime updateTime;
}
