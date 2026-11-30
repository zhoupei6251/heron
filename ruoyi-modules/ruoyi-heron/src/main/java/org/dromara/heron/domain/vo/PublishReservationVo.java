package org.dromara.heron.domain.vo;

import java.io.Serializable;

/**
 * 一次人工预占的结果：预占成功后交由既有发布链提交。
 *
 * @param inventoryId 库存条目 id
 * @param workId      作品 id
 * @param versionId   版本 id
 * @param bizLine     业务线
 */
public record PublishReservationVo(long inventoryId, long workId, long versionId, String bizLine)
    implements Serializable {
}
