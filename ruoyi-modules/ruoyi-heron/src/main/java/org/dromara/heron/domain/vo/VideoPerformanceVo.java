package org.dromara.heron.domain.vo;

import java.math.BigDecimal;

/**
 * 已发布视频版本的最新一次表现采样，连同选题标题，供选题器与研究 Agent 参考。
 *
 * <p>由 {@code HeronNewsMetricMapper#recentPerformance} 投影；放在 domain 而不是 Mapper 内部，
 * 是为了让 {@code api} 接口签名只暴露领域类型。
 *
 * @param title          选题标题
 * @param plays          播放量
 * @param completionRate 完播率
 */
public record VideoPerformanceVo(String title, Long plays, BigDecimal completionRate) {
}
