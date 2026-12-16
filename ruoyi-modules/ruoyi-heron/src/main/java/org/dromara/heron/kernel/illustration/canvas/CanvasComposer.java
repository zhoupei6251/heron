package org.dromara.heron.kernel.illustration.canvas;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.kernel.illustration.StyleCard;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 插画画布合成与标注叠加：把模型原图等比缩到 1920×1080 纯白画布中部，在检测到的留白区叠加标注词。
 *
 * <p>原图按最大宽 70%、最大高 90% 缩小并居中，两侧留白可放字；留白检测用扫描线积分图
 * 计算任意矩形内的非白像素数（近白=RGB 各通道 ≥ 235 且 max−min ≤ 20），优先选择
 * 非白比例 ≤ 1% 且不压原图主体的网格块；找不到低墨迹块时退化到画布最近白块（非白像素最少）。
 * 标注词超过风格卡上限时截断并 WARN；每个标注词先铺白底再画黑字，保证回退位置也可读且不越界。</p>
 */
@Slf4j
@Component
public class CanvasComposer {

    /** 输出画布宽度（16:9）。 */
    public static final int CANVAS_WIDTH = 1920;
    /** 输出画布高度（16:9）。 */
    public static final int CANVAS_HEIGHT = 1080;

    private static final int MARGIN = 24;
    private static final int LABEL_PADDING = 12;
    private static final int LABEL_GAP = 16;
    private static final int BADGE_PADDING = 8;
    private static final int SEARCH_STEP = 20;
    private static final double IMAGE_MAX_WIDTH_RATIO = 0.70;
    private static final double IMAGE_MAX_HEIGHT_RATIO = 0.90;
    private static final double MAX_LABEL_AREA_INK_RATIO = 0.01;
    private static final float LABEL_FONT_SIZE = 34f;
    private static final float BADGE_FONT_SIZE = 20f;
    private static final String BADGE_TEXT = "AI生成";
    private static final String FALLBACK_FONT_NAME = "SansSerif";
    private static final int NEAR_WHITE_MIN_CHANNEL = 235;
    private static final int NEAR_WHITE_MAX_SPREAD = 20;

    private final Font baseFont;

    /**
     * Spring 装配入口：按配置路径加载标注字体；文件缺失或不可读时回退 SansSerif 并 WARN。
     *
     * @param fontPath 标注字体文件路径
     */
    @Autowired
    public CanvasComposer(
        @Value("${heron.illustration.label-font:data/fonts/NotoSansSC-Regular.otf}") String fontPath) {
        this.baseFont = loadFont(fontPath);
    }

    /**
     * 单测入口：直接传入字体。绘制时字号统一按画布尺寸派生（34px，AI 标识 20px）。
     *
     * @param font 基础字体，不能为 null
     */
    public CanvasComposer(Font font) {
        if (font == null) {
            throw new IllegalArgumentException("标注字体不能为 null");
        }
        this.baseFont = font;
    }

    /**
     * 合成一张 1920×1080 白底插画并叠加标注与 AI 标识。
     *
     * @param rawImage 模型原图字节（JPEG/PNG 等可被 ImageIO 解码的格式）
     * @param labels   标注词列表，允许为 null；超过 {@code card.labels.maxLabels} 时截断
     * @param card     风格卡，读取标注数量上限
     * @param aiBadge  是否在右上角绘制「AI生成」标识
     * @return PNG 字节、画布尺寸与标注落位
     * @throws IllegalArgumentException 原图为空或无法解码，或风格卡缺少标注规则
     */
    public ComposedImage compose(byte[] rawImage, List<String> labels, StyleCard card, boolean aiBadge) {
        if (rawImage == null || rawImage.length == 0) {
            throw new IllegalArgumentException("插画原图不能为空");
        }
        if (card == null || card.labels() == null) {
            throw new IllegalArgumentException("风格卡缺少标注规则");
        }
        BufferedImage source;
        try {
            source = ImageIO.read(new ByteArrayInputStream(rawImage));
        } catch (IOException e) {
            throw new IllegalArgumentException("插画原图无法解码", e);
        }
        if (source == null) {
            throw new IllegalArgumentException("插画原图无法解码");
        }

        BufferedImage canvas = new BufferedImage(CANVAS_WIDTH, CANVAS_HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = canvas.createGraphics();
        List<LabelPlacement> placements = new ArrayList<>();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, CANVAS_WIDTH, CANVAS_HEIGHT);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            int maxWidth = (int) Math.round(CANVAS_WIDTH * IMAGE_MAX_WIDTH_RATIO);
            int maxHeight = (int) Math.round(CANVAS_HEIGHT * IMAGE_MAX_HEIGHT_RATIO);
            double scale = Math.min(1.0, Math.min((double) maxWidth / source.getWidth(),
                (double) maxHeight / source.getHeight()));
            int drawWidth = Math.max(1, (int) Math.round(source.getWidth() * scale));
            int drawHeight = Math.max(1, (int) Math.round(source.getHeight() * scale));
            int imageX = (CANVAS_WIDTH - drawWidth) / 2;
            int imageY = (CANVAS_HEIGHT - drawHeight) / 2;
            graphics.drawImage(source, imageX, imageY, drawWidth, drawHeight, null);
            Box imageBox = new Box(imageX, imageY, drawWidth, drawHeight);

            Font labelFont = baseFont.deriveFont(Font.PLAIN, LABEL_FONT_SIZE);
            Font badgeFont = baseFont.deriveFont(Font.PLAIN, BADGE_FONT_SIZE);
            FontMetrics labelMetrics = graphics.getFontMetrics(labelFont);
            FontMetrics badgeMetrics = graphics.getFontMetrics(badgeFont);

            int badgeTextWidth = badgeMetrics.stringWidth(BADGE_TEXT);
            int badgeTextHeight = badgeMetrics.getAscent() + badgeMetrics.getDescent();
            int badgeTextX = CANVAS_WIDTH - MARGIN - badgeTextWidth;
            int badgeTextY = MARGIN;
            Box badgeBox = new Box(badgeTextX - BADGE_PADDING, badgeTextY - BADGE_PADDING,
                badgeTextWidth + 2 * BADGE_PADDING, badgeTextHeight + 2 * BADGE_PADDING);

            List<String> activeLabels = truncateLabels(labels, card.labels().maxLabels(), card.id());
            int[] integral = buildIntegral(canvas);
            List<Box> placedPadded = new ArrayList<>();
            int textHeight = labelMetrics.getAscent() + labelMetrics.getDescent();
            for (String label : activeLabels) {
                int textWidth = labelMetrics.stringWidth(label);
                if (textWidth <= 0) {
                    continue;
                }
                Box placement = findPlacement(integral, textWidth, textHeight, imageBox,
                    placedPadded, aiBadge ? badgeBox : null);
                if (placement == null) {
                    log.warn("插画画布无可用标注区，跳过标注词：cardId={} label={}", card.id(), label);
                    continue;
                }
                Box padded = placement.expand(LABEL_PADDING);
                graphics.setColor(Color.WHITE);
                graphics.fillRect(padded.x(), padded.y(), padded.width(), padded.height());
                graphics.setColor(Color.BLACK);
                graphics.setFont(labelFont);
                graphics.drawString(label, placement.x(), placement.y() + labelMetrics.getAscent());
                placements.add(new LabelPlacement(label, placement.x(), placement.y(),
                    placement.width(), placement.height()));
                placedPadded.add(padded);
            }

            if (aiBadge) {
                graphics.setColor(Color.WHITE);
                graphics.fillRect(badgeBox.x(), badgeBox.y(), badgeBox.width(), badgeBox.height());
                graphics.setColor(Color.BLACK);
                graphics.setFont(badgeFont);
                graphics.drawString(BADGE_TEXT, badgeTextX, badgeTextY + badgeMetrics.getAscent());
            }
        } finally {
            graphics.dispose();
        }

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(canvas, "png", output)) {
                throw new IllegalStateException("插画合成：没有可用的 PNG 写出器");
            }
        } catch (IOException e) {
            throw new IllegalStateException("插画合成 PNG 失败", e);
        }
        return new ComposedImage(output.toByteArray(), CANVAS_WIDTH, CANVAS_HEIGHT, placements);
    }

    private static List<String> truncateLabels(List<String> labels, int maxLabels, String cardId) {
        List<String> active = new ArrayList<>();
        if (labels != null) {
            for (String label : labels) {
                if (label != null && !label.isBlank()) {
                    active.add(label);
                }
            }
        }
        if (active.size() > maxLabels) {
            log.warn("插画标注词数量 {} 超过风格卡上限 {}，已截断：cardId={}", active.size(), maxLabels, cardId);
            return new ArrayList<>(active.subList(0, maxLabels));
        }
        return active;
    }

    private static Box findPlacement(int[] integral, int textWidth, int textHeight, Box imageBox,
                                     List<Box> placedPadded, Box badgeBox) {
        int maxX = CANVAS_WIDTH - textWidth - LABEL_PADDING;
        int maxY = CANVAS_HEIGHT - textHeight - LABEL_PADDING;
        if (maxX < LABEL_PADDING || maxY < LABEL_PADDING) {
            return null;
        }
        Box bestLow = null;
        long bestLowInk = Long.MAX_VALUE;
        boolean bestLowInside = true;
        int bestLowX = 0;
        int bestLowY = 0;
        Box bestFallback = null;
        long bestFallbackInk = Long.MAX_VALUE;
        boolean bestFallbackInside = true;
        int bestFallbackX = 0;
        int bestFallbackY = 0;
        Box badgeReserve = badgeBox == null ? null : badgeBox.expand(LABEL_GAP);

        for (int y = LABEL_PADDING; y <= maxY; y += SEARCH_STEP) {
            for (int x = LABEL_PADDING; x <= maxX; x += SEARCH_STEP) {
                Box candidate = new Box(x, y, textWidth, textHeight);
                Box padded = candidate.expand(LABEL_PADDING);
                if (!padded.within(CANVAS_WIDTH, CANVAS_HEIGHT)) {
                    continue;
                }
                if (badgeReserve != null && padded.intersects(badgeReserve)) {
                    continue;
                }
                if (overlapsAny(padded, placedPadded)) {
                    continue;
                }
                long ink = rectSum(integral, padded.x(), padded.y(), padded.width(), padded.height());
                double ratio = (double) ink / ((long) padded.width() * padded.height());
                boolean insideImage = padded.intersects(imageBox);
                if (ratio <= MAX_LABEL_AREA_INK_RATIO
                    && better(ink, insideImage, x, y, bestLowInk, bestLowInside, bestLowX, bestLowY)) {
                    bestLow = candidate;
                    bestLowInk = ink;
                    bestLowInside = insideImage;
                    bestLowX = x;
                    bestLowY = y;
                }
                if (better(ink, insideImage, x, y, bestFallbackInk, bestFallbackInside,
                    bestFallbackX, bestFallbackY)) {
                    bestFallback = candidate;
                    bestFallbackInk = ink;
                    bestFallbackInside = insideImage;
                    bestFallbackX = x;
                    bestFallbackY = y;
                }
            }
        }
        return bestLow != null ? bestLow : bestFallback;
    }

    /** 排序：非白像素少优先，其次避开原图主体，再按纵向、横向从上到下从左到右。 */
    private static boolean better(long ink, boolean insideImage, int x, int y,
                                  long bestInk, boolean bestInside, int bestX, int bestY) {
        if (bestInk == Long.MAX_VALUE) {
            return true;
        }
        if (ink != bestInk) {
            return ink < bestInk;
        }
        if (insideImage != bestInside) {
            return !insideImage;
        }
        if (y != bestY) {
            return y < bestY;
        }
        return x < bestX;
    }

    private static boolean overlapsAny(Box padded, List<Box> placedPadded) {
        for (Box placed : placedPadded) {
            if (padded.intersects(placed.expand(LABEL_GAP))) {
                return true;
            }
        }
        return false;
    }

    private static int[] buildIntegral(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int stride = width + 1;
        int[] integral = new int[(height + 1) * stride];
        int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
        for (int y = 0; y < height; y++) {
            int rowSum = 0;
            int rowOffset = y * width;
            for (int x = 0; x < width; x++) {
                if (isInk(pixels[rowOffset + x])) {
                    rowSum++;
                }
                integral[(y + 1) * stride + x + 1] = integral[y * stride + x + 1] + rowSum;
            }
        }
        return integral;
    }

    private static long rectSum(int[] integral, int x, int y, int width, int height) {
        int stride = CANVAS_WIDTH + 1;
        int x1 = Math.max(0, x);
        int y1 = Math.max(0, y);
        int x2 = Math.min(CANVAS_WIDTH, x + width);
        int y2 = Math.min(CANVAS_HEIGHT, y + height);
        if (x2 <= x1 || y2 <= y1) {
            return 0;
        }
        return (long) integral[y2 * stride + x2] - integral[y1 * stride + x2]
            - integral[y2 * stride + x1] + integral[y1 * stride + x1];
    }

    private static boolean isInk(int rgb) {
        int r = (rgb >>> 16) & 0xFF;
        int g = (rgb >>> 8) & 0xFF;
        int b = rgb & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        return !(min >= NEAR_WHITE_MIN_CHANNEL && max - min <= NEAR_WHITE_MAX_SPREAD);
    }

    private static Font loadFont(String fontPath) {
        if (fontPath == null || fontPath.isBlank()) {
            log.warn("插画标注字体路径未配置，回退到 SansSerif");
            return fallbackFont();
        }
        Path path = Path.of(fontPath);
        if (!Files.isRegularFile(path)) {
            log.warn("插画标注字体文件缺失：{}，回退到 SansSerif", fontPath);
            return fallbackFont();
        }
        try {
            return Font.createFont(Font.TRUETYPE_FONT, path.toFile()).deriveFont(Font.PLAIN, LABEL_FONT_SIZE);
        } catch (IOException | FontFormatException e) {
            log.warn("插画标注字体不可读：{}，回退到 SansSerif", fontPath, e);
            return fallbackFont();
        }
    }

    private static Font fallbackFont() {
        return new Font(FALLBACK_FONT_NAME, Font.PLAIN, 34);
    }

    private record Box(int x, int y, int width, int height) {
        boolean intersects(Box other) {
            return x < other.x + other.width && other.x < x + width
                && y < other.y + other.height && other.y < y + height;
        }

        Box expand(int padding) {
            return new Box(x - padding, y - padding, width + 2 * padding, height + 2 * padding);
        }

        boolean within(int maxWidth, int maxHeight) {
            return x >= 0 && y >= 0 && x + width <= maxWidth && y + height <= maxHeight;
        }
    }

    /**
     * 合成结果。
     *
     * @param png        PNG 图像字节
     * @param width      画布宽度（1920）
     * @param height     画布高度（1080）
     * @param placements 实际绘制的标注落位
     */
    public record ComposedImage(byte[] png, int width, int height, List<LabelPlacement> placements) {
        public ComposedImage {
            placements = placements == null ? List.of() : List.copyOf(placements);
        }
    }

    /**
     * 单个标注词在画布上的文本包围盒（左上角坐标 + 宽高，不含留白 padding）。
     *
     * @param text   标注词
     * @param x      文本左上角 X
     * @param y      文本左上角 Y
     * @param width  文本宽度
     * @param height 文本高度
     */
    public record LabelPlacement(String text, int x, int y, int width, int height) { }
}
