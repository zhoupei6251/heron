package org.dromara.heron.domain.vo;

import java.util.Map;

/**
 * 稳定错误码与可定位上下文，放在 {@code R.data} 里返回。
 *
 * @param code    稳定错误码，如 {@code model_not_configured} / {@code run_cost_limit}
 * @param details 结构化上下文：gate、stage、inputRef、measured、threshold
 */
public record HeronErrorVo(String code, Map<String, Object> details) {
}
