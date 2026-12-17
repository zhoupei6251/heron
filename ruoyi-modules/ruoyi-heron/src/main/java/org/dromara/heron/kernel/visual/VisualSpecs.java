package org.dromara.heron.kernel.visual;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.visual.VisualDatum;
import org.dromara.heron.domain.visual.VisualKind;
import org.dromara.heron.domain.visual.VisualSpec;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 视觉规格校验与画幅尺寸真源（共享层）。
 */
public final class VisualSpecs {

    /** 允许的画幅闭集。 */
    public static final List<String> ASPECTS = List.of("16:9", "4:3", "1:1", "9:16");

    /** 规格非法统一错误码。 */
    public static final String ERROR_CODE = "visual_spec_invalid";
    /** 规格非法统一 HTTP 状态。 */
    public static final int ERROR_STATUS = 409;

    private static final int TITLE_MAX_CHARS = 80;
    private static final int SUBTITLE_MAX_CHARS = 160;
    private static final int STRUCTURED_MIN_ITEMS = 1;
    private static final int STRUCTURED_MAX_ITEMS = 30;
    private static final int CONCEPT_MAX_ITEMS = 12;
    private static final int KEY_MAX_CHARS = 40;
    private static final int LABEL_MAX_CHARS = 60;
    private static final int VALUE_MAX_CHARS = 40;
    private static final int UNIT_MAX_CHARS = 16;

    private VisualSpecs() {
    }

    /**
     * 校验视觉规格；失败抛出 {@link HeronBusinessException}(409, {@code visual_spec_invalid}, 中文原因)。
     *
     * @param spec 视觉规格，允许 null
     */
    public static void validate(VisualSpec spec) {
        if (spec == null) {
            throw invalid("视觉规格不能为空");
        }
        VisualKind kind = VisualKind.parse(spec.kind())
            .orElseThrow(() -> invalid("kind 不在闭集内：" + display(spec.kind())));
        if (!kind.renderable()) {
            throw invalid("kind 不允许进入程序化渲染器：" + kind.code());
        }
        if (spec.theme() == null || spec.theme().isBlank()) {
            throw invalid("theme 不能为空");
        }
        if (!VisualThemes.supports(spec.theme())) {
            throw invalid("不支持的 theme：" + spec.theme() + "（允许：" + String.join("、", VisualThemes.ids()) + "）");
        }
        if (spec.aspect() == null || !ASPECTS.contains(spec.aspect())) {
            throw invalid("不支持的 aspect：" + display(spec.aspect()) + "（允许：" + String.join("、", ASPECTS) + "）");
        }
        String title = spec.title();
        if (title == null || title.isBlank()) {
            throw invalid("title 不能为空");
        }
        if (title.length() > TITLE_MAX_CHARS) {
            throw invalid("title 长度不能超过 " + TITLE_MAX_CHARS + " 字符，实际 " + title.length());
        }
        String subtitle = spec.subtitle() == null ? "" : spec.subtitle();
        if (subtitle.length() > SUBTITLE_MAX_CHARS) {
            throw invalid("subtitle 长度不能超过 " + SUBTITLE_MAX_CHARS + " 字符，实际 " + subtitle.length());
        }
        List<VisualDatum> data = spec.data() == null ? List.of() : spec.data();
        if (kind.programmatic()) {
            if (data.size() < STRUCTURED_MIN_ITEMS || data.size() > STRUCTURED_MAX_ITEMS) {
                throw invalid("结构化视觉 " + kind.code() + " 的 data 项数必须在 "
                    + STRUCTURED_MIN_ITEMS + ".." + STRUCTURED_MAX_ITEMS + " 之间，实际 " + data.size());
            }
        } else if (kind == VisualKind.CONCEPT_ILLUSTRATION && data.size() > CONCEPT_MAX_ITEMS) {
            throw invalid("concept_illustration 的 data 项数必须在 0.." + CONCEPT_MAX_ITEMS + " 之间，实际 " + data.size());
        }
        for (int i = 0; i < data.size(); i++) {
            VisualDatum datum = data.get(i);
            if (datum == null) {
                throw invalid("data[" + i + "] 不能为空");
            }
            String key = datum.key() == null ? "" : datum.key();
            String label = datum.label() == null ? "" : datum.label();
            String value = datum.value() == null ? "" : datum.value();
            String unit = datum.unit() == null ? "" : datum.unit();
            String ref = datum.ref() == null ? "" : datum.ref();
            if (key.isBlank()) {
                throw invalid("data[" + i + "].key 不能为空");
            }
            if (key.length() > KEY_MAX_CHARS) {
                throw invalid("data[" + i + "].key 长度不能超过 " + KEY_MAX_CHARS + " 字符，实际 " + key.length());
            }
            if (label.isBlank()) {
                throw invalid("data[" + i + "].label 不能为空（key=" + key + "）");
            }
            if (label.length() > LABEL_MAX_CHARS) {
                throw invalid("data[" + i + "].label 长度不能超过 " + LABEL_MAX_CHARS + " 字符，实际 " + label.length() + "（key=" + key + "）");
            }
            if (value.length() > VALUE_MAX_CHARS) {
                throw invalid("data[" + i + "].value 长度不能超过 " + VALUE_MAX_CHARS + " 字符，实际 " + value.length() + "（key=" + key + "）");
            }
            if (unit.length() > UNIT_MAX_CHARS) {
                throw invalid("data[" + i + "].unit 长度不能超过 " + UNIT_MAX_CHARS + " 字符，实际 " + unit.length() + "（key=" + key + "）");
            }
            if (kind.programmatic() && ref.isBlank()) {
                throw invalid("data[" + i + "]（key=" + key + ", ref=" + ref + "）缺少 ref 绑定：结构化视觉必须逐项绑定引用");
            }
            if (!kind.programmatic() && !value.isBlank() && ref.isBlank()) {
                throw invalid("data[" + i + "]（key=" + key + ", ref=" + ref + "）有 value 但缺少 ref 绑定");
            }
        }
    }

    /**
     * 提取规格中 distinct 的非空引用键，保持首次出现顺序。
     *
     * @param spec 视觉规格，允许 null
     * @return 不可变引用键列表
     */
    public static List<String> refs(VisualSpec spec) {
        if (spec == null || spec.data() == null) {
            return List.of();
        }
        Set<String> distinct = new LinkedHashSet<>();
        for (VisualDatum datum : spec.data()) {
            if (datum == null) {
                continue;
            }
            String ref = datum.ref();
            if (ref != null && !ref.isBlank()) {
                distinct.add(ref);
            }
        }
        return List.copyOf(distinct);
    }

    /**
     * 返回画幅对应的目标像素尺寸（宽 × 高）。
     *
     * @param aspect 画幅编码
     * @return 长度为 2 的新数组 [width, height]
     */
    public static int[] expectedDimensions(String aspect) {
        if (aspect == null) {
            throw new IllegalArgumentException("未知画幅：null");
        }
        return switch (aspect) {
            case "16:9" -> new int[] {1920, 1080};
            case "4:3" -> new int[] {1440, 1080};
            case "1:1" -> new int[] {1080, 1080};
            case "9:16" -> new int[] {1080, 1920};
            default -> throw new IllegalArgumentException("未知画幅：" + aspect);
        };
    }

    private static String display(String value) {
        return value == null ? "null" : value;
    }

    private static HeronBusinessException invalid(String reason) {
        return new HeronBusinessException(ERROR_STATUS, ERROR_CODE, reason);
    }
}
