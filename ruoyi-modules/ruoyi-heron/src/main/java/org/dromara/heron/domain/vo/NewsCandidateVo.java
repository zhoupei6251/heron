package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronNewsCandidate;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 候选、热度与原始证据。 */
@Data
@AutoMapper(target = HeronNewsCandidate.class)
public class NewsCandidateVo implements Serializable {
    private Long id;
    private String title;
    private String summary;
    /** 有界证据 JSON：items 与 evidenceTruncated。 */
    private String evidence;
    /** 累计采到的不同证据次数；研究、知识、数据看板占位候选恒为 1。 */
    private Long hitCount;
    /** 热度分；热榜候选每收集到一次新证据加 1，研究/知识候选固定为 1，占位候选为 0。 */
    private Long heatScore;
    /** 历史最好热榜位次，越小越热。 */
    private Integer bestRank;
    private LocalDateTime firstSeenAt;
    private LocalDateTime lastSeenAt;
    /** 认领人（作品 owner）；非空表示该候选已被认领，不能再建作品。 */
    private Long claimedBy;
    /** 认领时间；未认领时为空。 */
    private LocalDateTime claimedAt;
    /** 在途生产任务 id；没有在途任务时为空。 */
    private Long activeTaskId;
    /** 历史发布事实，只读；非空后不能再用该候选发布。 */
    private LocalDateTime publishedAt;
}
