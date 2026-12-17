package org.dromara.heron.kernel.visual;

import org.dromara.heron.domain.visual.VisualDatum;
import org.dromara.heron.domain.visual.VisualKind;
import org.dromara.heron.domain.visual.VisualProvenance;
import org.dromara.heron.domain.visual.VisualRenderResult;
import org.dromara.heron.domain.visual.VisualSpec;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * 程序化绘图共享质量闸（P3a）。
 *
 * <p>只做确定性机检：规格合法性、PNG 解码与尺寸、非空白/非纯色、溯源一致、
 * manifest 溢出/裁切标记、以及数据项与冻结引用数值的一致性。失败不抛业务异常，
 * 全部问题以中文 findings 返回，便于日志回答「哪道闸 + 哪段输入 + 为什么拒」。</p>
 */
public final class VisualGate {

    private VisualGate() {
    }

    /**
     * 质量闸结果。
     *
     * @param pass     是否通过（findings 为空）
     * @param findings 拒绝原因列表（中文，带 datum key/ref）
     */
    public record Result(boolean pass, List<String> findings) {
    }

    /**
     * 对一次程序化渲染做全部确定性检查。
     *
     * @param spec         视觉规格
     * @param result       渲染产物
     * @param numbersByRef 引用键到冻结账本数值字符串集合的查询函数；返回 null 表示引用不存在
     * @return 质量闸结果，不抛业务异常
     */
    public static Result check(VisualSpec spec, VisualRenderResult result,
                               Function<String, Set<String>> numbersByRef) {
        List<String> findings = new ArrayList<>();
        try {
            try {
                VisualSpecs.validate(spec);
            } catch (RuntimeException e) {
                findings.add("规格校验失败：" + reasonOf(e));
                return result(findings);
            }
            if (result == null) {
                findings.add("渲染结果不能为空");
                return result(findings);
            }
            checkPng(spec, result, findings);
            checkProvenance(spec, result, findings);
            checkManifest(result, findings);
            VisualKind kind = VisualKind.parse(spec.kind()).orElse(null);
            if (kind != null) {
                checkDataBindings(spec, kind, numbersByRef, findings);
            }
            return result(findings);
        } catch (RuntimeException e) {
            findings.add("质量闸内部校验异常：" + reasonOf(e));
            return result(findings);
        }
    }

    private static Result result(List<String> findings) {
        List<String> copy = List.copyOf(findings);
        return new Result(copy.isEmpty(), copy);
    }

    private static String reasonOf(Throwable error) {
        return error.getMessage() == null || error.getMessage().isBlank()
            ? error.getClass().getSimpleName() : error.getMessage();
    }

    private static void checkPng(VisualSpec spec, VisualRenderResult result, List<String> findings) {
        byte[] png = result.png();
        BufferedImage image = null;
        if (png == null || png.length == 0) {
            findings.add("PNG 图像数据为空");
        } else {
            boolean failed = false;
            try {
                image = ImageIO.read(new ByteArrayInputStream(png));
            } catch (IOException e) {
                failed = true;
                findings.add("PNG 无法解码：" + reasonOf(e));
            }
            if (image == null && !failed) {
                findings.add("PNG 无法解码为图像");
            }
        }
        if (image != null) {
            int actualWidth = image.getWidth();
            int actualHeight = image.getHeight();
            if (actualWidth != result.width() || actualHeight != result.height()) {
                findings.add("PNG 实际尺寸 " + actualWidth + "x" + actualHeight
                    + " 与渲染结果记录 " + result.width() + "x" + result.height() + " 不一致");
            }
            int[] expected = VisualSpecs.expectedDimensions(spec.aspect());
            if (actualWidth != expected[0] || actualHeight != expected[1]) {
                findings.add("PNG 实际尺寸 " + actualWidth + "x" + actualHeight
                    + " 与画幅 " + spec.aspect() + " 期望尺寸 " + expected[0] + "x" + expected[1] + " 不一致");
            }
            String blankReason = checkNotBlank(image);
            if (blankReason != null) {
                findings.add(blankReason);
            }
        }
    }

    /**
     * 空白/纯色检查：忽略全透明像素；至少 8 种不同 RGB 或非背景像素占比 > 0.5% 视为有内容。
     *
     * @return 不通过时返回中文原因，通过返回 null
     */
    private static String checkNotBlank(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        Map<Integer, Integer> counts = new HashMap<>();
        int[] row = new int[width];
        long nonTransparent = 0;
        int distinct = 0;
        boolean enoughColors = false;
        for (int y = 0; y < height && !enoughColors; y++) {
            image.getRGB(0, y, width, 1, row, 0, width);
            for (int x = 0; x < width; x++) {
                int argb = row[x];
                int alpha = (argb >>> 24) & 0xFF;
                if (alpha == 0) {
                    continue;
                }
                nonTransparent++;
                int rgb = argb & 0xFFFFFF;
                Integer count = counts.get(rgb);
                if (count == null) {
                    distinct++;
                    counts.put(rgb, 1);
                    if (distinct >= 8) {
                        enoughColors = true;
                        break;
                    }
                } else {
                    counts.put(rgb, count + 1);
                }
            }
        }
        if (enoughColors) {
            return null;
        }
        if (nonTransparent == 0) {
            return "图像完全透明或空白：没有任何非透明像素";
        }
        int backgroundCount = 0;
        for (int count : counts.values()) {
            if (count > backgroundCount) {
                backgroundCount = count;
            }
        }
        double nonBackgroundRatio = (double) (nonTransparent - backgroundCount) / nonTransparent;
        if (nonBackgroundRatio <= 0.005d) {
            return String.format(Locale.ROOT,
                "图像空白或接近纯色：仅 %d 种 RGB，非背景像素占比 %.4f%%（阈值 0.5%%）",
                distinct, nonBackgroundRatio * 100.0d);
        }
        return null;
    }

    private static void checkProvenance(VisualSpec spec, VisualRenderResult result, List<String> findings) {
        VisualProvenance provenance = result.provenance();
        if (provenance == null) {
            findings.add("渲染溯源信息不能为空");
            return;
        }
        if (!VisualProvenance.PROVIDER.equals(provenance.provider())) {
            findings.add("溯源 provider 必须为 " + VisualProvenance.PROVIDER + "，实际 " + provenance.provider());
        }
        if (!Objects.equals(provenance.kind(), spec.kind())) {
            findings.add("溯源 kind 与规格不一致：spec=" + spec.kind() + "，provenance=" + provenance.kind());
        }
        if (!Objects.equals(provenance.theme(), spec.theme())) {
            findings.add("溯源 theme 与规格不一致：spec=" + spec.theme() + "，provenance=" + provenance.theme());
        }
    }

    private static void checkManifest(VisualRenderResult result, List<String> findings) {
        Map<String, Object> manifest = result.manifest() == null ? Map.of() : result.manifest();
        if (!manifest.containsKey("overflow")) {
            findings.add("manifest 缺少 overflow 字段");
        } else if (!Boolean.FALSE.equals(manifest.get("overflow"))) {
            findings.add("manifest.overflow 必须为 false，实际 " + manifest.get("overflow"));
        }
        if (!manifest.containsKey("clipped")) {
            findings.add("manifest 缺少 clipped 字段");
        } else if (!Boolean.FALSE.equals(manifest.get("clipped"))) {
            findings.add("manifest.clipped 必须为 false，实际 " + manifest.get("clipped"));
        }
    }

    private static void checkDataBindings(VisualSpec spec, VisualKind kind,
                                          Function<String, Set<String>> numbersByRef,
                                          List<String> findings) {
        List<VisualDatum> data = spec.data() == null ? List.of() : spec.data();
        for (int i = 0; i < data.size(); i++) {
            VisualDatum datum = data.get(i);
            if (datum == null) {
                findings.add("数据项 data[" + i + "] 为空");
                continue;
            }
            String key = datum.key() == null ? "" : datum.key();
            String ref = datum.ref() == null ? "" : datum.ref();
            if (kind.programmatic() && ref.isBlank()) {
                findings.add("数据项 key=" + key + "（ref=" + ref + "）缺少 ref 绑定：结构化视觉必须逐项绑定引用");
            }
            if (ref.isBlank()) {
                continue;
            }
            if (numbersByRef == null) {
                findings.add("数据项 key=" + key + "（ref=" + ref + "）无法校验数值：numbersByRef 为空");
                continue;
            }
            Set<String> numbers;
            try {
                numbers = numbersByRef.apply(ref);
            } catch (RuntimeException e) {
                findings.add("数据项 key=" + key + "（ref=" + ref + "）查询引用数值失败：" + reasonOf(e));
                continue;
            }
            if (numbers == null) {
                findings.add("数据项 key=" + key + "（ref=" + ref + "）引用不存在于冻结账本");
                continue;
            }
            Double valueNumber = parseNumber(datum.value());
            if (valueNumber == null) {
                continue;
            }
            boolean matched = false;
            for (String allowedRaw : numbers) {
                Double allowed = parseNumber(allowedRaw);
                if (allowed != null && Math.abs(allowed - valueNumber) <= 1e-9d) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                findings.add("数据项 key=" + key + "（ref=" + ref + "）数值 " + datum.value()
                    + " 与冻结账本引用数值不一致：允许集合=" + numbers);
            }
        }
    }

    /**
     * 解析数值文本：trim、去千分位逗号、去尾部 % 后能 parse double 视为数字。
     *
     * @param raw 原始文本，允许 null
     * @return 可解析返回有限 double，否则返回 null
     */
    static Double parseNumber(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return null;
        }
        if (text.endsWith("%")) {
            text = text.substring(0, text.length() - 1);
        }
        text = text.replace(",", "").trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            double value = Double.parseDouble(text);
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
