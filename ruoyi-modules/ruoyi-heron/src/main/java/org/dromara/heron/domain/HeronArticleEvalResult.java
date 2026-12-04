package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 单个盲评样本的模型或人工评测结果。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_eval_result")
public class HeronArticleEvalResult extends BaseEntity {
    @TableId
    private Long id;
    private Long caseId;
    private String evaluator;
    private String resultJson;
    private LocalDateTime createdAt;
}
