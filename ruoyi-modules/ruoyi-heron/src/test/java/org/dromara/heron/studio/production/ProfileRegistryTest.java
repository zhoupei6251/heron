package org.dromara.heron.studio.production;

import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * {@code renderMode} 是 profile 对渲染能力的承诺：声明 {@code webgl} 必须在加载期被拒，
 * 缺省时回落 {@code canvas2d}，仓库自带的每个 profile 都要能通过校验。
 */
class ProfileRegistryTest {

    private static final Path SHIPPED = Path.of("..", "..", "data", "profiles");
    private static final String VOICE = "zh-CN-XiaoxiaoNeural";

    private static ProfileRegistry registry(Path root) {
        HeronProductionProperties properties = new HeronProductionProperties();
        properties.setNewsProfile(root);
        return new ProfileRegistry(properties);
    }

    /** 最小可加载的 profile 目录：四个文件齐全，_shared 只有一个非空占位（校验只要求非空）。 */
    private static Path compose(Path root, String id, String line, String visualMode, String renderMode,
                                int width, int height, int subtitleTop) throws IOException {
        Path dir = Files.createDirectories(root.resolve(id));
        Path shared = Files.createDirectories(root.resolve("_shared"));
        Path fonts = Files.createDirectories(shared.resolve("fonts"));
        Path vendor = Files.createDirectories(shared.resolve("vendor"));
        Files.writeString(fonts.resolve("NotoSansSC-Regular.otf"), "x", StandardCharsets.UTF_8);
        Files.writeString(vendor.resolve("gsap.min.js"), "x", StandardCharsets.UTF_8);
        String renderer = renderMode == null ? "" : ",\n  \"renderMode\": \"" + renderMode + "\"";
        Files.writeString(dir.resolve("profile.json"), """
            {
              "profileId": "%s",
              "version": 1,
              "bizLine": "%s",
              "visualMode": "%s"%s,
              "themeTone": "dark",
              "canvas": { "width": %d, "height": %d },
              "fonts": ["Noto Sans SC"],
              "accentDefault": "#18b7c9",
              "caption": "caption.css",
              "skeletonRules": "skeleton-rules.json"
            }
            """.formatted(id, line, visualMode, renderer, width, height), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("tokens.css"), ":root { --bg: #000; }", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("caption.css"), ".caption { color: #fff; }", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("skeleton-rules.json"), """
            {"schemaVersion":"skeleton-rules/1","canvas":{"width":%d,"height":%d},"subtitleBandY":{"minY":%d}}
            """.formatted(width, height, subtitleTop), StandardCharsets.UTF_8);
        return root;
    }

    @Test
    void canvas3dIsAcceptedAndReadBack(@TempDir Path temp) throws IOException {
        Path root = compose(temp, "data-board-3d", "data_board", "3d", "canvas3d", 1080, 1920, 1280);

        ProfileRegistry.Profile profile = registry(root).load(ProductionBizType.data_board, "data-board-3d", VOICE);

        assertEquals("canvas3d", profile.renderMode());
        assertEquals("3d", profile.mode());
    }

    @Test
    void missingRenderModeFallsBackToCanvas2d(@TempDir Path temp) throws IOException {
        Path root = compose(temp, "data-board", "data_board", "2d", null, 1080, 1920, 1280);

        ProfileRegistry.Profile profile = registry(root).load(ProductionBizType.data_board, "data-board", VOICE);

        assertEquals("canvas2d", profile.renderMode());
    }

    @Test
    void webglIsRejectedBeforeAnyRendererRuns(@TempDir Path temp) throws IOException {
        Path root = compose(temp, "data-board", "data_board", "2d", "webgl", 1080, 1920, 1280);

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> registry(root).load(ProductionBizType.data_board, "data-board", VOICE));

        assertTrue(error.getMessage().contains("渲染器"), "拒绝理由必须点名渲染器：" + error.getMessage());
    }

    @Test
    void threeDimensionalVisualModeRequiresCanvas3d(@TempDir Path temp) throws IOException {
        // 声明要空间关系却只给二维渲染器：两个字段各说各话，必须在加载期拦下。
        Path root = compose(temp, "data-board-3d", "data_board", "3d", "canvas2d", 1080, 1920, 1280);

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> registry(root).load(ProductionBizType.data_board, "data-board-3d", VOICE));

        assertTrue(error.getMessage().contains("不一致"), "拒绝理由必须点名两个声明冲突：" + error.getMessage());
    }

    /**
     * 仓库自带的 profile 分两类：可达的（{@code select()} 能返回）必须全部通过校验且渲染器与维度一致；
     * {@code mood} 的 {@code bizLine="mood_story"} 在 {@code ProductionBizType} 里没有枚举值，
     * 永远过不了 {@code load()}——这是既有缺陷，本测试只覆盖可达集合，不把它当作通过。
     */
    @Test
    void everyReachableProfileDeclaresASupportedRenderer() {
        assumeTrue(Files.isDirectory(SHIPPED), "仓库未带 data/profiles，跳过发行版核对");
        List<String> reachable = List.of("article", "sprint", "data-board", "data-board-3d",
            "data-board-landscape", "data-investigation", "knowledge");

        for (String id : reachable) {
            ProductionBizType line = switch (id) {
                case "article", "sprint" -> ProductionBizType.news_explainer;
                case "data-investigation" -> ProductionBizType.trend_insight;
                case "knowledge" -> ProductionBizType.knowledge_explainer;
                default -> ProductionBizType.data_board;
            };
            ProfileRegistry.Profile profile = registry(SHIPPED).load(line, id, VOICE);
            assertTrue(ProfileRegistry.RENDER_MODES.contains(profile.renderMode()),
                id + " 声明了白名单外的渲染器：" + profile.renderMode());
            assertEquals(id.equals("data-board-3d") ? "canvas3d" : "canvas2d", profile.renderMode(),
                id + " 的渲染器与它是否真的画三维不一致");
        }
    }
}
