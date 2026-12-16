package org.dromara.heron.kernel.illustration.gate;

import org.dromara.heron.kernel.illustration.StyleCard;
import org.dromara.heron.kernel.illustration.StyleCard.GateThresholds;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * 插画机检硬闸：逐项检查格式、白底率、非白占比、彩色占比与左上标题区墨迹密度。
 *
 * <p>每项闸独立运行，即使前面的闸失败也继续跑完所有项，便于日志定位「哪条闸、为什么拒」。
 * 不拒绝尺寸（合成阶段统一缩放到 16:9 画布），但解码后的宽高会写进 format 项 detail。</p>
 *
 * <p>像素判定口径（先合成到白底，透明像素按 alpha 叠白）：</p>
 * <ul>
 *   <li>近白：RGB 各通道 ≥ 235 且 max−min ≤ 20；</li>
 *   <li>彩色：非近白且 RGB max−min ≥ 40；</li>
 *   <li>非白墨迹：其余像素（含抗锯齿灰边）。</li>
 * </ul>
 * <p>{@code inkRatio} 按「非白像素占比」计算，等于 {@code 1 - whiteRatio}（含彩色像素），
 * 与 {@code whiteRatio} 是刻意的双口径：同一件事的两个方向分别与阈值区间比较；
 * {@code colorRatio} 单独约束明显彩色比例。</p>
 */
@Component
public class IllustrationGate {

    private static final int NEAR_WHITE_MIN_CHANNEL = 235;
    private static final int NEAR_WHITE_MAX_SPREAD = 20;
    private static final int COLOR_MIN_SPREAD = 40;
    private static final int TITLE_WIDTH_PERCENT = 35;
    private static final int TITLE_HEIGHT_PERCENT = 12;

    /**
     * 对一张候选图跑全部机检闸。
     *
     * @param image 图像字节，允许为 null/空（会被判为格式闸失败）
     * @param card  风格卡，读取其 {@code thresholds}
     * @return 包含全部闸结果的报告，可用 {@link GateReport#passed()} 判断是否全部通过
     */
    public GateReport check(byte[] image, StyleCard card) {
        if (card == null) {
            throw new IllegalArgumentException("风格卡不能为 null");
        }
        GateThresholds thresholds = card.thresholds();
        if (thresholds == null) {
            throw new IllegalStateException("风格卡缺少机检阈值：" + card.id());
        }
        List<GateResult> results = new ArrayList<>(5);
        Decoded decoded = decode(image);
        if (decoded == null) {
            results.add(new GateResult("format", false, "无法解码为 JPEG/PNG 图像"));
            results.add(new GateResult("whiteRatio", false, "图像无法解码，跳过统计"));
            results.add(new GateResult("inkRatio", false, "图像无法解码，跳过统计"));
            results.add(new GateResult("colorRatio", false, "图像无法解码，跳过统计"));
            results.add(new GateResult("titleInkDensity", false, "图像无法解码，跳过统计"));
            return new GateReport(results);
        }

        BufferedImage decodedImage = decoded.image();
        int width = decodedImage.getWidth();
        int height = decodedImage.getHeight();
        String format = decoded.format();
        boolean formatOk = "JPEG".equals(format) || "PNG".equals(format);
        String formatDetail = (formatOk ? "格式=" + format : "格式=" + format + " 不支持（仅允许 JPEG/PNG）")
            + "，尺寸=" + width + "x" + height;
        results.add(new GateResult("format", formatOk, formatDetail));

        int titleWidth = Math.max(1, width * TITLE_WIDTH_PERCENT / 100);
        int titleHeight = Math.max(1, height * TITLE_HEIGHT_PERCENT / 100);
        long white = 0;
        long nonWhite = 0;
        long colored = 0;
        long titleNonWhite = 0;
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            decodedImage.getRGB(0, y, width, 1, row, 0, width);
            for (int x = 0; x < width; x++) {
                int rgb = onWhite(row[x]);
                if (isNearWhite(rgb)) {
                    white++;
                    continue;
                }
                nonWhite++;
                if (isColored(rgb)) {
                    colored++;
                }
                if (x < titleWidth && y < titleHeight) {
                    titleNonWhite++;
                }
            }
        }
        long total = (long) width * height;
        double whiteRatio = (double) white / total;
        double inkRatio = (double) nonWhite / total;
        double colorRatio = (double) colored / total;
        double titleInkDensity = (double) titleNonWhite / ((long) titleWidth * titleHeight);

        boolean whiteOk = whiteRatio >= thresholds.minWhiteRatio() && whiteRatio <= thresholds.maxWhiteRatio();
        results.add(new GateResult("whiteRatio", whiteOk, String.format(Locale.ROOT,
            "whiteRatio=%.4f 期望范围=[%.4f, %.4f]",
            whiteRatio, thresholds.minWhiteRatio(), thresholds.maxWhiteRatio())));

        boolean inkOk = inkRatio >= thresholds.minInkRatio() && inkRatio <= thresholds.maxInkRatio();
        results.add(new GateResult("inkRatio", inkOk, String.format(Locale.ROOT,
            "inkRatio=%.4f（非白像素占比=1-whiteRatio）期望范围=[%.4f, %.4f]",
            inkRatio, thresholds.minInkRatio(), thresholds.maxInkRatio())));

        boolean colorOk = colorRatio <= thresholds.maxColorRatio();
        results.add(new GateResult("colorRatio", colorOk, String.format(Locale.ROOT,
            "colorRatio=%.4f 上限=%.4f", colorRatio, thresholds.maxColorRatio())));

        boolean titleOk = titleInkDensity <= thresholds.maxTitleInkDensity();
        results.add(new GateResult("titleInkDensity", titleOk, String.format(Locale.ROOT,
            "titleInkDensity=%.4f 上限=%.4f（左上标题区 %dx%d）",
            titleInkDensity, thresholds.maxTitleInkDensity(), titleWidth, titleHeight)));

        return new GateReport(results);
    }

    private static Decoded decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName().toUpperCase(Locale.ROOT);
                reader.setInput(input, true, true);
                BufferedImage image = reader.read(0);
                if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
                    return null;
                }
                return new Decoded(format, image);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 把带 alpha 的像素按 alpha 叠到纯白底上，避免透明 PNG 被误判成墨迹。 */
    private static int onWhite(int argb) {
        int alpha = (argb >>> 24) & 0xFF;
        if (alpha == 255) {
            return argb & 0xFFFFFF;
        }
        int r = ((argb >>> 16) & 0xFF) * alpha + 255 * (255 - alpha);
        int g = ((argb >>> 8) & 0xFF) * alpha + 255 * (255 - alpha);
        int b = (argb & 0xFF) * alpha + 255 * (255 - alpha);
        return ((r / 255) << 16) | ((g / 255) << 8) | (b / 255);
    }

    private static boolean isNearWhite(int rgb) {
        int r = (rgb >>> 16) & 0xFF;
        int g = (rgb >>> 8) & 0xFF;
        int b = rgb & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        return min >= NEAR_WHITE_MIN_CHANNEL && max - min <= NEAR_WHITE_MAX_SPREAD;
    }

    private static boolean isColored(int rgb) {
        int r = (rgb >>> 16) & 0xFF;
        int g = (rgb >>> 8) & 0xFF;
        int b = rgb & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        return max - min >= COLOR_MIN_SPREAD;
    }

    private record Decoded(String format, BufferedImage image) { }

    /**
     * 机检报告。
     *
     * @param results 各闸结果；解码失败时仍包含全部五项且均为失败
     */
    public record GateReport(List<GateResult> results) {

        public GateReport {
            results = results == null ? List.of() : List.copyOf(results);
        }

        /** @return 全部闸通过时为 true */
        public boolean passed() {
            return results.stream().allMatch(GateResult::passed);
        }
    }

    /**
     * 单项闸结果。
     *
     * @param name    闸名
     * @param passed  是否通过
     * @param detail  实测值、阈值或失败原因
     */
    public record GateResult(String name, boolean passed, String detail) { }
}
