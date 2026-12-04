package org.dromara.heron.content.research.agentscope.toolkit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 参考卡的执行契约：{@code reference-only} 的卡读回时剥掉代码，只留手法；
 * {@code direct} 的卡逐字不变；两个标签都要在索引摘要里透出，否则模型选卡时看不见代价。
 */
class ShotRenderToolsTest {

    private static final String RISKY = """
        ---
        一句话: 点阵球与飞线
        runtime: three-rAF
        portability: reference-only
        ---

        ## 意图
        球面点阵按经度自转，远端压暗。

        ```html
        <script src="vendor/three.min.js"></script>
        <script>new THREE.WebGLRenderer();</script>
        ```

        ## 已知坑
        背面点不压暗会把球读成圆盘。
        """;

    private static final String PLAIN = """
        ---
        一句话: 推镜配方
        runtime: gsap
        portability: direct
        ---

        ## 动作
        0.4s 内 scale 到 1.12。

        ```js
        tl.fromTo(el, { scale: 1 }, { scale: 1.12, duration: 0.4 });
        ```
        """;

    private static ShotRenderTools tools(Path root) throws IOException {
        Path cards = Files.createDirectories(root.resolve("reference-cards").resolve("demo"));
        Files.writeString(cards.resolve("risky.md"), RISKY, StandardCharsets.UTF_8);
        Files.writeString(cards.resolve("plain.md"), PLAIN, StandardCharsets.UTF_8);
        Path shots = Files.createDirectories(root.resolve("shots"));
        return new ShotRenderTools(shots, null, Map.of(), "", "任务卡", "s1", null, root);
    }

    @Test
    void referenceOnlyCardLosesItsCodeButKeepsTheCraft(@TempDir Path temp) throws IOException {
        ShotRenderTools tools = tools(temp);

        String text = tools.readReferenceCard("demo/risky");

        assertFalse(text.contains("new THREE"), "Three.js 代码必须被剥掉：" + text);
        assertFalse(text.contains("<script"), "内联脚本必须被剥掉：" + text);
        assertFalse(text.contains("```html"), "围栏代码块必须整块剥掉：" + text);
        assertTrue(text.contains("球面点阵按经度自转"), "手法描述必须保留");
        assertTrue(text.contains("背面点不压暗"), "已知坑必须保留");
        assertTrue(text.contains("代码已剥离"), "剥掉的位置要留说明");
    }

    @Test
    void directCardIsHandedOverVerbatim(@TempDir Path temp) throws IOException {
        ShotRenderTools tools = tools(temp);

        String text = tools.readReferenceCard("demo/plain");

        assertTrue(text.contains("tl.fromTo(el"), "可移植的代码不能被误剥");
        assertTrue(text.contains("scale: 1.12"), "参数表原样保留");
    }

    @Test
    void indexExposesRuntimeAndPortability(@TempDir Path temp) throws IOException {
        ShotRenderTools tools = tools(temp);

        @SuppressWarnings("unchecked")
        Map<String, List<Map<String, String>>> groups =
            (Map<String, List<Map<String, String>>>) tools.listReferenceCards().get("cards");

        Map<String, String> risky = groups.get("demo").stream()
            .filter(card -> "demo/risky".equals(card.get("id"))).findFirst().orElseThrow();
        assertTrue("three-rAF".equals(risky.get("runtime")), "摘要要透出运行时：" + risky);
        assertTrue("reference-only".equals(risky.get("portability")), "摘要要透出可移植性：" + risky);
    }
}
