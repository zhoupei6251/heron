package org.dromara.heron.domain.vo;

import java.util.List;

/**
 * 流水线成功产物，不包含审核或交付决定。
 *
 * @param artifacts  本次流水线产出的文件
 * @param resultJson 领域结果 JSON，供完成事务写回版本
 * @param stateJson  阶段状态 JSON；DAG 跨节点恢复以它为准，空表示旧单节点流水线
 */
public record ProductionResultVo(List<ProductionArtifactVo> artifacts, String resultJson, String stateJson) {

    /** 兼容旧单节点流水线：没有阶段状态。 */
    public ProductionResultVo(List<ProductionArtifactVo> artifacts, String resultJson) {
        this(artifacts, resultJson, null);
    }
}
