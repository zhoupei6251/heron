package org.dromara.heron.content.strategy;

import java.util.List;

/**
 * 归因维度白名单与缺失标记。
 *
 * <p>取不到的属性统一标 {@link #MISSING}，不猜、不回填；白名单之外的维度不进分组统计。
 */
public final class StrategyDimensions {

    /** 取不到的属性值统一标记；读侧据此识别覆盖率缺口。 */
    public static final String MISSING = "missing";

    /** PR9 扩展的归因维度：账号、路由键、钩子类型、节奏密度、首尾回指、封面变体。 */
    public static final List<String> ATTRIBUTION_DIMENSIONS = List.of(
        "accountId", "routeKey", "hookType", "beatDensity", "loopBack", "coverVariant");

    private StrategyDimensions() {
    }

    /** 空值归一为 {@link #MISSING}；非空值去空白后原样返回。 */
    public static String orMissing(String value) {
        return value == null || value.isBlank() ? MISSING : value.strip();
    }

    /** 维度是否在白名单内。 */
    public static boolean allowed(String dimension) {
        return dimension != null && ATTRIBUTION_DIMENSIONS.contains(dimension.strip());
    }
}
