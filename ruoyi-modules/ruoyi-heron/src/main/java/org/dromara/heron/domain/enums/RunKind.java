package org.dromara.heron.domain.enums;

/**
 * Run 的产生方式：换输入必须换 Run，不能伪装成普通重试。
 */
public enum RunKind {
    /** 首次生产。 */
    initial,
    /** 全片重制或换策略。 */
    rerun,
    /** 针对失败节点的修复轮次，输入可能显式变化。 */
    repair,
    /** 同主题的变体版本。 */
    variation
}
