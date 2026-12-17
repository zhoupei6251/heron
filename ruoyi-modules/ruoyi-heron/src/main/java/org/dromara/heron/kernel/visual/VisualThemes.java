package org.dromara.heron.kernel.visual;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 程序化绘图内置主题白名单，与 {@code data/tools/visual/themes/<id>.json} 一一对应。
 */
public final class VisualThemes {

    private static final List<String> ORDERED_IDS = List.of(
        "plain-sketch",
        "flat-editorial",
        "editorial-ink",
        "warm-watercolor",
        "isometric-diagram");
    private static final Set<String> IDS = Collections.unmodifiableSet(new LinkedHashSet<>(ORDERED_IDS));

    private VisualThemes() {
    }

    /**
     * @return 全部内置主题 id（不可变集合）
     */
    public static Set<String> ids() {
        return IDS;
    }

    /**
     * 判断主题是否已有内置令牌文件。
     *
     * @param theme 主题 id，允许 null
     * @return 命中返回 true
     */
    public static boolean supports(String theme) {
        return theme != null && IDS.contains(theme);
    }
}
