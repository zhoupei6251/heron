package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** 时间切分的离线盲评样本。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_eval_case")
public class HeronArticleEvalCase extends BaseEntity {
    @TableId
    private Long id;
    private String datasetVersion;
    private String category;
    private String pairKey;
    private Long baselineVersionId;
    private Long candidateVersionId;
    private String blindLabel;
    private String humanLabel;
    private String status;
}
