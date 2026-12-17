package org.dromara.heron.domain.visual;

import java.util.Optional;

/**
 * 视觉产出的实际路由（P3 共享契约）。
 */
public enum VisualRoute {

    /** 程序化绘图（共享渲染器）。 */
    CODE("code"),
    /** 生图模型。 */
    GENERATE("generate"),
    /** 图库检索。 */
    SEARCH("search");

    private final String code;

    VisualRoute(String code) {
        this.code = code;
    }

    /**
     * @return 闭集稳定编码
     */
    public String code() {
        return code;
    }

    /**
     * 按闭集编码解析路由。
     *
     * @param code 编码，允许 null
     * @return 命中返回枚举，未命中或为空返回 {@link Optional#empty()}
     */
    public static Optional<VisualRoute> parse(String code) {
        if (code == null || code.isEmpty()) {
            return Optional.empty();
        }
        for (VisualRoute route : values()) {
            if (route.code.equals(code)) {
                return Optional.of(route);
            }
        }
        return Optional.empty();
    }
}
