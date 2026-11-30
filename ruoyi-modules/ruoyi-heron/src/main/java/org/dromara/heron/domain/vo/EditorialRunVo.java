package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronAutoSlot;

import java.io.Serializable;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 一次自动运行的可追溯视图：它看到了什么、选了哪条线、产出了哪条作品。 */
@Data
@AutoMapper(target = HeronAutoSlot.class)
public class EditorialRunVo implements Serializable {
    /** 槽位日期，与 slotTime 一起构成幂等键。 */
    private LocalDate slotDate;
    /** 槽位标识，取自配置里的 cron 表达式。 */
    private String slotTime;
    /** 运行结果：produced / skipped / failed。 */
    private String status;
    /** 本次运行说明，失败时通常带原因。 */
    private String detail;
    /** 总编辑选定的线：DATA_BOARD / NEWS_EXPLAINER / NO_PUBLISH。 */
    private String selectedLine;
    /** 总编辑给出的选题意图，随冻结输入进入生产。 */
    private String editorialIntent;
    /** 为什么选这条线，或为什么今天不发。 */
    private String decisionReason;
    /** 这一槽认定的候选；线内编辑重新选定后以线内结果为准。 */
    private Long candidateId;
    /** 决策当时的候选概况快照，原样返回给页面解析。 */
    private String poolJson;
    private Long workId;
    /** 产出作品的标题，供列表直接显示，避免页面再查一次。 */
    private String workTitle;
    /** 产出作品当前版本的审片状态，查询时从当前版本补入。 */
    private String workReviewStatus;
    /** 线内编辑在总编辑定线之后选了什么：候选、模板、角度、数据源。 */
    private String selectionJson;
    /** 这份产出的 AI 审稿记录，与自动发布门禁读的是同一份。 */
    private String reviewJson;
    private LocalDateTime updateTime;
}
