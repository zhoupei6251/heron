package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** 沙箱用的不可变文章包；保存原始 ZIP 字节，不在提交时重新向图库取图。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_sandbox_bundle")
public class HeronArticleSandboxBundle extends BaseEntity {
    @TableId
    private Long id;
    private Long workId;
    private Long versionId;
    private String contentSha256;
    private String bundleSha256;
    private String ossKey;
    private String ossConfig;
    private byte[] archive;
}
