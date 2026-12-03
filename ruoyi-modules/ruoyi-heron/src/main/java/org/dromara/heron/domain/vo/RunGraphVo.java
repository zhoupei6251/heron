package org.dromara.heron.domain.vo;

import java.util.List;

/**
 * Run 的任务图快照。
 *
 * @param nodes 子任务节点
 * @param edges 依赖边
 */
public record RunGraphVo(List<RunTaskVo> nodes, List<RunEdgeVo> edges) {
}
