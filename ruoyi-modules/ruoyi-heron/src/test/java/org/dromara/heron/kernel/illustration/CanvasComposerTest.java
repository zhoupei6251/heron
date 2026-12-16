package org.dromara.heron.kernel.illustration;

import org.dromara.heron.kernel.illustration.canvas.CanvasComposer;
import org.dromara.heron.kernel.illustration.canvas.CanvasComposer.ComposedImage;
import org.dromara.heron.kernel.illustration.canvas.CanvasComposer.LabelPlacement;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("画布合成与标注叠加")
class CanvasComposerTest {

    private final StyleCard card = new StyleCardRegistry().require("plain-sketch");
    private final CanvasComposer composer = new CanvasComposer(new Font("SansSerif", Font.PLAIN, 34));

    @Test
    @DisplayName("400x400 深色块 + 2 标注 + 无 AI 标识：输出 1920x1080 PNG，标注落在留白且不重叠")
    void composesCanvasWithLabelsInWhitespace() throws IOException {
        byte[] raw = png(darkBlock(400, 400));

        ComposedImage composed = composer.compose(raw, List.of("锚点", "结构"), card, false);

        assertEquals(1920, composed.width());
        assertEquals(1080, composed.height());
        BufferedImage output = ImageIO.read(new ByteArrayInputStream(composed.png()));
        assertNotNull(output, "输出必须是可解码 PNG");
        assertEquals(1920, output.getWidth());
        assertEquals(1080, output.getHeight());
        assertEquals(2, composed.placements().size());

        // 400x400 原图不放大，居中于 (760, 340)；标注不得压主体
        Rectangle subject = new Rectangle(760, 340, 400, 400);
        for (LabelPlacement placement : composed.placements()) {
            Rectangle box = new Rectangle(placement.x(), placement.y(), placement.width(), placement.height());
            assertTrue(box.x >= 0 && box.y >= 0 && box.x + box.width <= 1920 && box.y + box.height <= 1080,
                "标注不得越界：" + placement);
            assertFalse(box.intersects(subject), "标注不得压主体：" + placement);
            int probeX = Math.max(0, placement.x() - 4);
            int probeY = Math.max(0, placement.y() - 4);
            assertEquals(0xFFFFFF, output.getRGB(probeX, probeY) & 0xFFFFFF,
                "标注外圈应是白底：" + placement);
        }
        Rectangle first = box(composed.placements().get(0));
        Rectangle second = box(composed.placements().get(1));
        assertFalse(first.intersects(second), "标注之间不得重叠");
        assertFalse((output.getRGB(960, 540) & 0xFFFFFF) == 0xFFFFFF, "主体中心应保持深色");
    }

    @Test
    @DisplayName("标注词超过风格卡上限时截断")
    void truncatesLabelsBeyondMax() throws IOException {
        byte[] raw = png(darkBlock(400, 400));

        ComposedImage composed = composer.compose(raw, List.of("一", "二", "三", "四", "五", "六"), card, false);

        assertEquals(card.labels().maxLabels(), composed.placements().size());
        assertEquals(List.of("一", "二", "三", "四"),
            composed.placements().stream().map(LabelPlacement::text).toList());
    }

    @Test
    @DisplayName("aiBadge=true 时右上角绘制 AI生成 标识")
    void drawsAiBadgeInTopRight() throws IOException {
        byte[] raw = png(darkBlock(200, 200));

        ComposedImage composed = composer.compose(raw, List.of(), card, true);

        BufferedImage output = ImageIO.read(new ByteArrayInputStream(composed.png()));
        assertNotNull(output);
        boolean foundInk = false;
        for (int y = 0; y < 90 && !foundInk; y++) {
            for (int x = 1920 - 220; x < 1920; x++) {
                if ((output.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                    foundInk = true;
                    break;
                }
            }
        }
        assertTrue(foundInk, "右上角应出现 AI生成 文字");
    }

    @Test
    @DisplayName("字体文件缺失时回退 SansSerif，不抛错")
    void missingFontFallsBack() throws IOException {
        CanvasComposer fallback = new CanvasComposer("data/fonts/definitely-missing.otf");

        ComposedImage composed = fallback.compose(png(darkBlock(100, 100)), List.of("锚点"), card, false);

        assertEquals(1920, composed.width());
        assertNotNull(ImageIO.read(new ByteArrayInputStream(composed.png())));
    }

    @Test
    @DisplayName("原图无法解码时抛 IllegalArgumentException")
    void rejectsUndecodableRawImage() {
        assertThrows(IllegalArgumentException.class,
            () -> composer.compose("bad-bytes".getBytes(StandardCharsets.UTF_8), List.of(), card, false));
    }

    private static Rectangle box(LabelPlacement placement) {
        return new Rectangle(placement.x(), placement.y(), placement.width(), placement.height());
    }

    private static BufferedImage darkBlock(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(24, 24, 24));
            graphics.fillRect(0, 0, width, height);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
