package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** 账号文风版本；正负例与大对象分存。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_voice_profile")
public class HeronArticleVoiceProfile extends BaseEntity {
    @TableId
    private Long id;
    private String accountId;
    private String version;
    private Long positiveCorpusArtifactId;
    private Long negativeCorpusArtifactId;
    private String rulesJson;
    private String status;
}
