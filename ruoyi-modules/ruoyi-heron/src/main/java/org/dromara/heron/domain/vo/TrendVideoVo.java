package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronTrendVideo;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 抖音热点候选视频展示对象。
 */
@Data
@AutoMapper(target = HeronTrendVideo.class)
public class TrendVideoVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String platform;
    /** 平台作品 id。 */
    private String awemeId;
    /** 热榜位次。 */
    private Integer rankNo;
    private String description;
    private String authorNickname;
    private String authorUniqueId;
    private Long authorFollowerCount;
    private Long durationMs;
    /** 点赞数。 */
    private Long diggCount;
    /** 评论数。 */
    private Long commentCount;
    /** 分享数。 */
    private Long shareCount;
    /** 收藏数。 */
    private Long collectCount;
    /** 推荐数。 */
    private Long recommendCount;
    private String coverUrl;
    private LocalDateTime publishedAt;
    /** 最近一次采集到的时间；重复采到会刷新。 */
    private LocalDateTime collectedAt;
    /** 学习状态：SEEN / SELECTED / DOWNLOADED / DECOMPOSED / LEARNED，以及对应的失败态。 */
    private String learnState;
    /** 学习流程备注，失败时带原因。 */
    private String learnNote;
    /** 下载后的 OSS 文件 id。 */
    private Long ossId;

    /** 是否够短；按配置时长上限实时计算，时长未知按够短处理。 */
    private Boolean shortEnough;
}
