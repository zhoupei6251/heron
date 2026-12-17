package org.dromara.heron.domain.visual;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 程序化绘图溯源（与 AI 生图的溯源并列写入资产清单）。
 *
 * @param provider        提供方，程序化绘图固定为 {@code programmatic}
 * @param kind            视觉类型闭集编码
 * @param template        模板 id
 * @param rendererVersion 渲染器版本
 * @param theme           主题 id
 * @param specHash        规格 JSON 的 SHA-256 十六进制摘要
 * @param seed            随机种子
 * @param refs            引用键列表（去重后的非空 ref）
 */
public record VisualProvenance(String provider, String kind, String template, String rendererVersion,
                               String theme, String specHash, long seed, List<String> refs) {

    /** 程序化绘图的固定 provider 值。 */
    public static final String PROVIDER = "programmatic";

    /** refs 为 null 时归一为空列表，否则拷贝为不可变列表。 */
    public VisualProvenance {
        refs = refs == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(refs));
    }
}
