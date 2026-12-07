package org.dromara.heron.kernel.run;

/**
 * 规划一次 Run 时可见的冻结上下文。
 *
 * <p>规划器只能读取这里的内容；不得自行查询项目最新状态，否则同一 Run 在不同时间
 * 重新规划会得到不同节点集合。
 *
 * @param runId          Run ID
 * @param projectId      所属项目 ID
 * @param bizType        业务线枚举名
 * @param graphVersion   Run 上已记录的图版本；为空表示首次规划
 * @param inputSnapshot  冻结输入 JSON
 * @param inputHash      冻结输入摘要
 */
public record RunPlanningContext(long runId, long projectId, String bizType, String graphVersion,
                                 String inputSnapshot, String inputHash) {
}
