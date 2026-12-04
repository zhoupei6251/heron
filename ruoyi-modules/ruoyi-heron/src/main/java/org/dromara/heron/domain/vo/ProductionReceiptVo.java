package org.dromara.heron.domain.vo;

import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.enums.ProductionStatus;

/**
 * 提交后返回的任务凭据，同键重放返回原任务。
 *
 * @param taskId    生产任务 id
 * @param bizType   产线类型
 * @param bizId     业务对象 id；新闻视频线为作品 id
 * @param versionId 版本 id
 * @param status    提交后的任务状态
 */
public record ProductionReceiptVo(long taskId, ProductionBizType bizType,
                                  long bizId, long versionId, ProductionStatus status) {
}
