package org.dromara.heron.domain.vo;

/**
 * 子任务依赖边展示对象。
 *
 * @param taskId          下游节点
 * @param dependsOnTaskId 上游节点
 * @param dependencyType  success / complete
 */
public record RunEdgeVo(Long taskId, Long dependsOnTaskId, String dependencyType) {
}
