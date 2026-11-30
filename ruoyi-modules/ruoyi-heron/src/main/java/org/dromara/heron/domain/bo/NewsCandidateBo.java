package org.dromara.heron.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.dromara.heron.domain.HeronNewsCandidate;
import java.io.Serializable;

/** 手工候选只接收文本，不接收来源 URL、认领或发布状态。 */
@Data
@AutoMapper(target = HeronNewsCandidate.class, reverseConvertGenerate = false)
public class NewsCandidateBo implements Serializable {
    /** 候选标题，入库前 strip 并做规范化去重（规范化后最长 200）。 */
    @NotBlank @Size(max = 200) private String title;
    /** 候选摘要，入库前统一换行并 strip。 */
    @NotBlank @Size(max = 16000) private String summary;
}
