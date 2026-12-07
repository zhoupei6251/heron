package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** 热点候选在图文线的独立工作单，不占用视频认领状态。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_work")
public class HeronArticleWork extends BaseEntity {

    @TableId
    private Long id;
    private Long candidateId;
    /** V3 项目工作单归属；自动槽位候选工作单可为空。 */
    private Long projectId;
    private Long ownerId;
    /** 建单瞬间的候选标题，不是文章标题。 */
    private String candidateTitle;
    /** 建单瞬间的候选线索；不能当作经过核验的新闻正文。 */
    private String evidenceSnapshot;
    /** 最新稿件版本，未保存草稿时为空。 */
    private Long latestVersionId;
}
