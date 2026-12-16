package org.dromara.heron.kernel.illustration;

import org.dromara.heron.kernel.illustration.gate.IllustrationGate;
import org.dromara.heron.kernel.illustration.gate.IllustrationGate.GateReport;
import org.dromara.heron.kernel.illustration.gate.IllustrationGate.GateResult;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("插画机检闸：各闸独立判定与失败定位")
class IllustrationGateTest {

    private final StyleCard card = new StyleCardRegistry().require("plain-sketch");
    private final IllustrationGate gate = new IllustrationGate();

    @Test
    @DisplayName("白底加居中黑色块通过全部闸，并回报宽高")
    void cleanLineArtPassesAllGates() throws IOException {
        BufferedImage image = whiteImage(200, 200);
        fill(image, 50, 60, 100, 80, new Color(30, 30, 30));

        GateReport report = gate.check(png(image), card);

        assertTrue(report.passed(), () -> "应全部通过：" + report.results());
        GateResult format = result(report, "format");
        assertTrue(format.passed());
        assertTrue(format.detail().contains("200x200"), format.detail());
    }

    @Test
    @DisplayName("纯白图过白：inkRatio 失败")
    void pureWhiteFailsInkRatio() throws IOException {
        GateReport report = gate.check(png(whiteImage(200, 200)), card);

        assertFalse(report.passed());
        assertFalse(result(report, "inkRatio").passed());
        assertTrue(result(report, "inkRatio").detail().contains("inkRatio=0.0000"));
        assertTrue(result(report, "format").passed());
    }

    @Test
    @DisplayName("满黑图：inkRatio 与标题区等多闸同时失败，仍跑完全部项")
    void allBlackFailsMultipleGates() throws IOException {
        BufferedImage image = whiteImage(200, 200);
        fill(image, 0, 0, 200, 200, Color.BLACK);

        GateReport report = gate.check(png(image), card);

        assertFalse(report.passed());
        assertTrue(result(report, "format").passed());
        assertFalse(result(report, "whiteRatio").passed());
        assertFalse(result(report, "inkRatio").passed());
        assertFalse(result(report, "titleInkDensity").passed());
        assertTrue(result(report, "colorRatio").passed(), "纯黑无彩度，colorRatio 为 0");
        assertTrue(report.results().size() == 5);
    }

    @Test
    @DisplayName("含 10% 红色块：colorRatio 失败而其余闸通过")
    void coloredBlockFailsColorRatio() throws IOException {
        BufferedImage image = whiteImage(200, 200);
        fill(image, 50, 100, 100, 40, new Color(220, 30, 30));

        GateReport report = gate.check(png(image), card);

        assertFalse(report.passed());
        assertFalse(result(report, "colorRatio").passed());
        assertTrue(result(report, "whiteRatio").passed());
        assertTrue(result(report, "inkRatio").passed());
        assertTrue(result(report, "titleInkDensity").passed());
        assertTrue(result(report, "format").passed());
    }

    @Test
    @DisplayName("左上标题区有墨迹：titleInkDensity 失败而白底率与墨迹率仍通过")
    void titleRegionInkFailsTitleDensity() throws IOException {
        BufferedImage image = whiteImage(200, 200);
        fill(image, 0, 0, 50, 20, Color.BLACK);
        fill(image, 100, 100, 70, 20, Color.BLACK);

        GateReport report = gate.check(png(image), card);

        assertFalse(report.passed());
        assertFalse(result(report, "titleInkDensity").passed());
        assertTrue(result(report, "whiteRatio").passed());
        assertTrue(result(report, "inkRatio").passed());
        assertTrue(result(report, "colorRatio").passed());
        assertTrue(result(report, "format").passed());
    }

    @Test
    @DisplayName("坏字节无法解码：格式闸失败且五项都给出结果")
    void badBytesFailFormatGate() {
        GateReport report = gate.check("not-an-image".getBytes(StandardCharsets.UTF_8), card);

        assertFalse(report.passed());
        assertTrue(report.results().size() == 5);
        assertFalse(result(report, "format").passed());
        assertTrue(result(report, "format").detail().contains("无法解码"));
        assertFalse(result(report, "whiteRatio").passed());
        assertFalse(result(report, "inkRatio").passed());
        assertFalse(result(report, "colorRatio").passed());
        assertFalse(result(report, "titleInkDensity").passed());
    }

    private static GateResult result(GateReport report, String name) {
        return report.results().stream()
            .filter(item -> name.equals(item.name()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("缺少闸结果：" + name));
    }

    private static BufferedImage whiteImage(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static void fill(BufferedImage image, int x, int y, int width, int height, Color color) {
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(color);
            graphics.fillRect(x, y, width, height);
        } finally {
            graphics.dispose();
        }
    }

    private static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
