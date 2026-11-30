package org.dromara.heron.domain.vo;

import java.util.List;

/**
 * 流水线成功产物，不包含审核或交付决定。
 *
 * @param artifacts  本次流水线产出的文件
 * @param resultJson 领域结果 JSON，供完成事务写回版本
 */
public record ProductionResultVo(List<ProductionArtifactVo> artifacts, String resultJson) {
}
