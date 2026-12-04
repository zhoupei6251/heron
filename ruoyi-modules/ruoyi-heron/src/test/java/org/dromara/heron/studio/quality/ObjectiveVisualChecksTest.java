package org.dromara.heron.studio.quality;

import cn.hutool.crypto.digest.DigestUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("可测量视觉检查：8 条检查的好/坏 fixture")
class ObjectiveVisualChecksTest {

    private final ObjectiveVisualChecks checks = new ObjectiveVisualChecks();

    @TempDir
    Path temp;

    @Test
    @DisplayName("subject_area：主体面积低于阈值命中 subject_too_small")
    void subjectArea() throws IOException {
        Path frame = solid("subject.png", 100, 100, Color.GRAY);
        assertEquals(ObjectiveVisualChecks.Status.PASSED,
            checks.subjectArea(evidence(frame).subjectBox(new Rectangle(25, 25, 50, 50)).build()).status());
        assertEquals(ObjectiveVisualChecks.Status.FAILED,
            checks.subjectArea(evidence(frame).subjectBox(new Rectangle(40, 40, 20, 20)).build()).status());
    }

    @Test
    @DisplayName("layer_seam：接缝边缘密度不足命中 layer_seam_unreadable")
    void layerSeam() throws IOException {
        Path seam = halfAndHalf("seam.png", 100, 100);
        Path flat = solid("flat.png", 100, 100, Color.GRAY);
        assertEquals(ObjectiveVisualChecks.Status.PASSED,
            checks.layerSeam(evidence(seam).seamBox(new Rectangle(45, 20, 10, 60)).build()).status());
        assertEquals(ObjectiveVisualChecks.Status.FAILED,
            checks.layerSeam(evidence(flat).seamBox(new Rectangle(45, 20, 10, 60)).build()).status());
    }

    @Test
    @DisplayName("palette_match：四角颜色偏离 world palette 命中 world_palette_drift")
    void paletteMatch() throws IOException {
        Path blue = solid("blue.png", 100, 100, new Color(0x11, 0x22, 0x33));
        Path red = solid("red.png", 100, 100, Color.RED);
        assertEquals(ObjectiveVisualChecks.Status.PASSED,
            checks.paletteMatch(evidence(blue).worldPalette(List.of("#112233")).build()).status());
        assertEquals(ObjectiveVisualChecks.Status.FAILED,
            checks.paletteMatch(evidence(red).worldPalette(List.of("#112233")).build()).status());
    }

    @Test
    @DisplayName("motif_hash：组件拓扑哈希漂移命中 motif_drift")
    void motifHash() {
        String expected = DigestUtil.sha256Hex("card|{\"layers\":2}");
        assertEquals(ObjectiveVisualChecks.Status.PASSED,
            checks.motifHash(evidence(null).componentId("card").topologyJson("{\"layers\": 2}")
                .expectedMotifHash(expected).build()).status());
        assertEquals(ObjectiveVisualChecks.Status.FAILED,
            checks.motifHash(evidence(null).componentId("card").topologyJson("{\"layers\": 3}")
                .expectedMotifHash(expected).build()).status());
    }

    @Test
    @DisplayName("caption_action：字幕动作在 plan 中无对应动作命中 caption_action_mismatch")
    void captionAction() {
        assertEquals(ObjectiveVisualChecks.Status.PASSED,
            checks.captionAction(evidence(null).caption("把纸对折，厚度翻倍").actionPlan("对折纸张并展示层缝").build()).status());
        assertEquals(ObjectiveVisualChecks.Status.FAILED,
            checks.captionAction(evidence(null).caption("展示最终结果").actionPlan("对折纸张并展示层缝").build()).status());
    }

    @Test
    @DisplayName("text_safe：超出 90% 安全区或字号过小命中 text_overflow")
    void textSafe() throws IOException {
        Path frame = solid("text.png", 100, 100, Color.DARK_GRAY);
        assertEquals(ObjectiveVisualChecks.Status.PASSED,
            checks.textSafe(evidence(frame).textBox(new Rectangle(10, 10, 50, 20)).fontSizePx(20).build()).status());
        assertEquals(ObjectiveVisualChecks.Status.FAILED,
            checks.textSafe(evidence(frame).textBox(new Rectangle(0, 0, 100, 20)).fontSizePx(20).build()).status());
        assertEquals(ObjectiveVisualChecks.Status.FAILED,
            checks.textSafe(evidence(frame).textBox(new Rectangle(10, 10, 50, 20)).fontSizePx(12).build()).status());
    }

    @Test
    @DisplayName("motion_delta：黑帧或冻帧命中 freeze_or_black")
    void motionOrBlack() throws IOException {
        Path first = solid("first.png", 100, 100, Color.GRAY);
        Path second = withRect("second.png", 100, 100);
        assertEquals(ObjectiveVisualChecks.Status.PASSED,
            checks.motionOrBlack(evidence(second).previousFrame(first).build()).status());
        assertEquals(ObjectiveVisualChecks.Status.FAILED,
            checks.motionOrBlack(evidence(first).previousFrame(first).build()).status());
        assertEquals(ObjectiveVisualChecks.Status.FAILED,
            checks.motionOrBlack(evidence(solid("black.png", 100, 100, Color.BLACK)).build()).status());
    }

    @Test
    @DisplayName("scene_cut：切点数量与分镜预期不一致命中 scene_cut_missing")
    void sceneCut() {
        assertEquals(ObjectiveVisualChecks.Status.PASSED,
            checks.sceneCut(evidence(null).sceneScores(List.of(0.1, 0.8, 0.2)).expectedCuts(1).build()).status());
        assertEquals(ObjectiveVisualChecks.Status.FAILED,
            checks.sceneCut(evidence(null).sceneScores(List.of(0.1, 0.2)).expectedCuts(1).build()).status());
    }

    private ObjectiveVisualChecks.ShotEvidence.Builder evidence(Path frame) {
        return ObjectiveVisualChecks.ShotEvidence.builder("s1").frame(frame);
    }

    private Path solid(String name, int width, int height, Color color) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(color);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        Path path = temp.resolve(name);
        ImageIO.write(image, "png", path.toFile());
        return path;
    }

    private Path halfAndHalf(String name, int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.BLACK);
        graphics.fillRect(0, 0, width / 2, height);
        graphics.setColor(Color.WHITE);
        graphics.fillRect(width / 2, 0, width - width / 2, height);
        graphics.dispose();
        Path path = temp.resolve(name);
        ImageIO.write(image, "png", path.toFile());
        return path;
    }

    private Path withRect(String name, int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.GRAY);
        graphics.fillRect(0, 0, width, height);
        graphics.setColor(Color.WHITE);
        graphics.fillRect(10, 10, 40, 40);
        graphics.dispose();
        Path path = temp.resolve(name);
        ImageIO.write(image, "png", path.toFile());
        return path;
    }
}
