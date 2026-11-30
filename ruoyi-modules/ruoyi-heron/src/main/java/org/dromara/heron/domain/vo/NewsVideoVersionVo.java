package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronVideoVersion;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/** 版本安全视图：artifactManifest 不映射，使用无 storageKey 的 artifacts。 */
@Data
@AutoMapper(target = HeronVideoVersion.class)
public class NewsVideoVersionVo implements Serializable {
    private Long id;
    private Long workId;
    private Long ownerId;
    /** 版本序号，作品内递增。 */
    private Integer versionNo;
    /** 产出该版本的生产任务 id。 */
    private Long taskId;
    /** 冻结的生产输入 JSON；跨作品列表（审片/已发布）置空以省流量。 */
    private String inputSnapshot;
    /** 脚本 JSON；跨作品列表（审片/已发布）置空以省流量。 */
    private String script;
    /** 原比例封面预览地址；null 表示该版本没有封面。 */
    private String coverUrl;
    /** 交付闸报告 JSON 数组；缺失或不合格会拒绝完成。 */
    private String checks;
    /** AI 审稿结论；自动发布只认这里的 PASS，null 表示没审过。 */
    private String editorialReview;
    /** 质量审稿报告；null 表示没做过 L3 审稿，不阻塞发布。 */
    private String qualityReport;
    /** 内容属性补充；null 或字段缺失时归因按「未记录」处理。 */
    private String contentProfile;
    /** 仅版本详情组装经验证的创意工作台摘要，决不附带镜头 HTML。 */
    private tools.jackson.databind.JsonNode creative;
    private Long durationMs;
    /** 审片状态：pending 待审 / approved 通过 / rejected 驳回。 */
    private String reviewStatus;
    private Long reviewBy;
    private LocalDateTime reviewAt;
    private String reviewReason;
    /** 审片时绑定的联系表指纹；发布时要求仍与产物一致。 */
    private String reviewContactSha;
    /** 审片时绑定的成片指纹；发布时要求仍与产物一致。 */
    private String reviewVideoSha;
    /** 发布出口标识。 */
    private String publishSource;
    /** 发布后的作品链接；命令行出口不回传时为空，人工补录。 */
    private String publishUrl;
    /** 实际发布账号。 */
    private String publishAccount;
    private LocalDateTime publishAt;
    /** 落发布回执的操作人。 */
    private Long publishBy;
    /** 发布回执绑定的成片 SHA-256。 */
    private String publishVideoSha;
    /** 开始清理产物文件的时间；非空表示进入清理流程。 */
    private LocalDateTime cleanupStartedAt;
    /** 清理完成时间；非空表示产物文件已不可取。 */
    private LocalDateTime cleanedAt;
    private LocalDateTime createTime;
    /** 关联生产任务的状态，查询时从任务补入。 */
    private String taskStatus;
    /** 关联生产任务的错误码，查询时从任务补入。 */
    private String taskErrorCode;
    /** 关联生产任务的错误说明，查询时从任务补入。 */
    private String taskErrorReason;
    /** 产物清单，查询时由版本 manifest 解析并逐个校验可读性。 */
    private List<ProductionFileVo> artifacts;
    /** 该版本最新一条发布尝试，查询时补入。 */
    private NewsPublishAttemptVo publishAttempt;
    /** 只在跨作品列表（审片队列、已发布列表）里填；单作品视图不重复给。 */
    private String workTitle;
}
