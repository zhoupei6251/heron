package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronTrendHotword;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 抖音热词展示对象。
 */
@Data
@AutoMapper(target = HeronTrendHotword.class)
public class TrendHotwordVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String platform;
    private String word;
    /** 本次热榜位次，1 起；置顶条没有位次。 */
    private Integer rankNo;
    /** 历史最好位次，越小越热。 */
    private Integer bestRank;
    /** 榜单热度值。 */
    private Long hotValue;
    /** 浏览量，来自页面详情参数；置顶条为空。 */
    private Long viewCount;
    /** 相关视频数，来自页面详情参数；置顶条为空。 */
    private Long videoCount;
    /** 累计采到次数；重复采集会持续累加，比单次快照更能说明持续升温。 */
    private Long hitCount;
    private LocalDateTime firstSeenAt;
    private LocalDateTime lastSeenAt;
}
