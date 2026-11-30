package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** 候选唯一作品及可编辑草稿；生成状态只取生产任务。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_news_work")
public class HeronNewsWork extends BaseEntity {
    @TableId private Long id;
    private Long candidateId;
    private Long ownerId;
    private String title;
    private String draft;
    /** 显式 CAS 保存，不原地覆盖既有版本。 */
    @Version private Long revision;
    /** 偏好风格 id（{@link EditorialSelection.LineStyle} 的取值）；选模板已废除，字段名保留为历史。 */
    private String templateKey;
    /** 配音音色 key，默认取 {@code ProfileRegistry.DEFAULT_VOICE}。 */
    private String voiceKey;
    /** 下一个版本号；预留版本时作为 versionNo 并自增。 */
    private Integer nextVersion;
    /** 最近一次完成的版本 id；完成后回写，自动发布按它取成片。 */
    private Long currentVersionId;
    /** 在途生产任务；非空表示已有任务占用，不能再提交。 */
    private Long activeTaskId;
    /** 自动模式认领的稿件：'0' 开 '1' 关；开启后由自动发布扫描替代人工确认。 */
    private String autoPublish;
}
