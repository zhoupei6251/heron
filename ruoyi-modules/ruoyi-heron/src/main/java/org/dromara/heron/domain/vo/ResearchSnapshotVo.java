package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronResearchSnapshot;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 研究快照展示对象。
 *
 * <p>不含 {@code snapshotJson}：列表页与证据轨迹要的是「哪个源、哪一版、什么时候取的」，
 * 原文按 id 单独取，避免每次列表都拖着几 KB 的 JSON。
 */
@Data
@AutoMapper(target = HeronResearchSnapshot.class)
public class ResearchSnapshotVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    /** 所属研究 id。 */
    private Long researchId;
    /** 研究所属执行序号。 */
    private Integer attemptNo;
    /** 快照来自哪个数据源。 */
    private String sourceKey;
    /** 快照数据的 SHA-256；证据链靠它指回具体数据版本。 */
    private String dataSha256;
    /** 取数时间，原样保留上游 ISO-8601 文本。 */
    private String retrievedAt;
    /** 数据契约版本，如 dataset/1。 */
    private String contract;
    /** 快照行数；落库时按 rows 数组长度计算。 */
    private Integer points;
    private LocalDateTime createTime;
}
