package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;
import java.time.LocalDateTime;

/** 不可变版本输入与一次性生成结果；审核、清理为独立后续事实。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_video_version")
public class HeronVideoVersion extends BaseEntity {
    @TableId private Long id;
    private Long projectId;
    private Long contextId;
    private Long workId;
    private Long ownerId;
    private Integer versionNo;
    private Long taskId;
    /** 冻结输入 JSON；完成任务时与生产任务的 inputSnapshot 逐内容比对。 */
    private String inputSnapshot;
    /** 脚本 JSON：分镜、旁白与字幕。 */
    private String script;
    /** 产物清单 JSON（{@code ProductionArtifactVo} 数组）。 */
    private String artifactManifest;
    /** 受保护的原比例封面预览地址；未启用封面时为空。 */
    private String coverUrl;
    /** 闸报告 JSON 数组：每项一条闸的实测值，审核与发布前复核。 */
    private String checks;
    /** AI 审稿结论（JSON）。自动发布只认这里记录的 PASS，不认「曾经调过审稿」。 */
    private String editorialReview;
    /** 成片级质量审稿报告（JSON）。只供人参考，不是闸，缺失不阻塞任何流程。 */
    private String qualityReport;
    /** 内容属性补充（JSON）：标题钩子类型与开头结构。取不到时为空，不猜。 */
    private String contentProfile;
    private Long durationMs;
    /** 审核决议：pending / approved / rejected。发布前要求 approved 且双指纹仍匹配。 */
    private String reviewStatus;
    private Long reviewBy;
    private LocalDateTime reviewAt;
    private String reviewReason;
    /** 审核时确认的封面（contact_sheet）与成片指纹；发布前必须与当前产物一致。 */
    private String reviewContactSha;
    private String reviewVideoSha;
    /** 发布出口标识（sandbox / douyin-cli / youtube）与发布事实。 */
    private String publishSource;
    private String publishUrl;
    private String publishAccount;
    private LocalDateTime publishAt;
    private Long publishBy;
    private String publishVideoSha;
    private LocalDateTime cleanupStartedAt;
    private LocalDateTime cleanedAt;
}
