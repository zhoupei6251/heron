package org.dromara.heron.api.contract;

import java.util.List;

/**
 * 执行计划中的一个节点声明；不包含任何业务实现。
 *
 * @param nodeKey      Run 内稳定节点键
 * @param taskType     业务操作类型，供 UI 和统计使用
 * @param executorType 执行器类别：LLM/AGENT/JAVA/PROCESS/REMOTE_API
 * @param executorKey  执行器注册名
 * @param dependsOn    直接上游节点键；只有它们的输出才能作为本节点输入
 * @param maxAttempts  最大尝试次数
 * @param label        面向用户的中文阶段名；空字符串表示由前端兜底
 * @param description  阶段职责说明
 */
public record RunNodeSpec(String nodeKey, String taskType, String executorType, String executorKey,
                          List<String> dependsOn, int maxAttempts, String label, String description) {

    public static final int DEFAULT_MAX_ATTEMPTS = 3;

    public RunNodeSpec {
        if (nodeKey == null || nodeKey.isBlank()) {
            throw new IllegalArgumentException("nodeKey 不能为空");
        }
        dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
        maxAttempts = maxAttempts <= 0 ? DEFAULT_MAX_ATTEMPTS : maxAttempts;
        label = label == null ? "" : label;
        description = description == null ? "" : description;
    }

    public RunNodeSpec(String nodeKey, String taskType, String executorType, String executorKey,
                       List<String> dependsOn, int maxAttempts) {
        this(nodeKey, taskType, executorType, executorKey, dependsOn, maxAttempts, "", "");
    }

    public RunNodeSpec(String nodeKey, String taskType, String executorType, String executorKey,
                       List<String> dependsOn) {
        this(nodeKey, taskType, executorType, executorKey, dependsOn, DEFAULT_MAX_ATTEMPTS, "", "");
    }

    public RunNodeSpec(String nodeKey, String taskType, String executorType, String executorKey,
                       List<String> dependsOn, String label, String description) {
        this(nodeKey, taskType, executorType, executorKey, dependsOn, DEFAULT_MAX_ATTEMPTS, label, description);
    }
}
