package org.dromara.heron.domain.vo;

import java.util.List;

/**
 * 子任务详情：任务本身 + 全部尝试历史。
 *
 * @param task     子任务
 * @param attempts 尝试历史，按序号倒序
 */
public record RunTaskDetailVo(RunTaskVo task, List<RunTaskAttemptVo> attempts) {
}
