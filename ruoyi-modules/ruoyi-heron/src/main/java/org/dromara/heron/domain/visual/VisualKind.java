package org.dromara.heron.domain.visual;

import java.util.Optional;

/**
 * 视觉类型闭集（P3 共享契约）。
 *
 * <p>每张配图或镜头在规划阶段打一个闭集 {@code visual_kind}；前 6 类是结构化视觉，
 * 只走程序化绘图；检索类图像资产不走代码绘图；{@code concept_illustration} 可在
 * 代码绘图与生图/检索之间按题材选路；{@code atmosphere} 不走代码绘图。</p>
 */
public enum VisualKind {

    /** 数据图表（柱/线/对比刻度）。 */
    CHART("chart", true, true),
    /** 并排对比/左右对照。 */
    COMPARISON("comparison", true, true),
    /** 流程/机制分步。 */
    PROCESS("process", true, true),
    /** 时间轴/年代序列。 */
    TIMELINE("timeline", true, true),
    /** 结构/几何/关系示意。 */
    DIAGRAM("diagram", true, true),
    /** 知识卡/数据卡/要点卡。 */
    KNOWLEDGE_CARD("knowledge_card", true, true),
    /** 现场/纪实图像资产（检索）。 */
    SCENE_PHOTO("scene_photo", false, false),
    /** 历史资料图（检索）。 */
    HISTORY_PHOTO("history_photo", false, false),
    /** 真实科学/自然图（检索）。 */
    SCIENCE_PHOTO("science_photo", false, false),
    /** 抽象概念插画（代码绘图或生图/检索）。 */
    CONCEPT_ILLUSTRATION("concept_illustration", false, true),
    /** 氛围/质感/背景图（生图或检索，不走代码绘图）。 */
    ATMOSPHERE("atmosphere", false, false);

    private final String code;
    private final boolean programmatic;
    private final boolean renderable;

    VisualKind(String code, boolean programmatic, boolean renderable) {
        this.code = code;
        this.programmatic = programmatic;
        this.renderable = renderable;
    }

    /**
     * @return 闭集稳定编码（写入 JSON/溯源）
     */
    public String code() {
        return code;
    }

    /**
     * @return 是否结构化程序化绘图类型（前 6 类），这类必须逐项绑定引用
     */
    public boolean programmatic() {
        return programmatic;
    }

    /**
     * @return 是否允许进入共享程序化渲染器（前 6 类与 concept_illustration）
     */
    public boolean renderable() {
        return renderable;
    }

    /**
     * 按闭集编码解析视觉类型。
     *
     * @param code 编码，允许 null
     * @return 命中返回枚举，未命中或为空返回 {@link Optional#empty()}
     */
    public static Optional<VisualKind> parse(String code) {
        if (code == null || code.isEmpty()) {
            return Optional.empty();
        }
        for (VisualKind kind : values()) {
            if (kind.code.equals(code)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }
}
