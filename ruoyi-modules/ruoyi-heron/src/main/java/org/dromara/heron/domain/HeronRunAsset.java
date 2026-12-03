package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/**
 * Run 使用的资产版本：PINNED 是硬约束，PREFERRED 是偏好，AUTO 由导演决定。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_run_asset")
public class HeronRunAsset extends BaseEntity {

    @TableId private Long id;

    private Long runId;

    private Long assetId;

    private Long assetVersionId;

    private String usageRole;

    private String shotRef;

    /** AUTO / PREFERRED / PINNED。 */
    private String selectionMode;

    private String overrideSnapshot;
}
