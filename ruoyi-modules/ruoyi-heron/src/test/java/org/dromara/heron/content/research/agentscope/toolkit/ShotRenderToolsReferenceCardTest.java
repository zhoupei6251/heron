package org.dromara.heron.content.research.agentscope.toolkit;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 弹药库工具契约：索引现算 frontmatter（卡片增删即刻生效）、读卡越界拒绝、
 * 参照资产与渲染产物互不越权（工具面只读弹药库，只写镜头 HTML）。
 */
@DisplayName("镜头创作：弹药库参考卡")
class ShotRenderToolsReferenceCardTest {

    @TempDir
    Path work;

    private ShotRenderTools tools() {
        Path root = work.resolve("creative-knowledge");
        return new ShotRenderTools(work.resolve("shots"), null, Map.of("profileId", "test"),
            ":root{}", "narrative", "scene-1", null, root);
    }

    @Test
    @DisplayName("索引按 frontmatter 现算，无 frontmatter 的说明文件跳过")
    void indexComesFromFrontmatter() {
        Path cards = work.resolve("creative-knowledge/reference-cards");
        write(cards.resolve("camera/crash-zoom-punch.md"), """
            ---
            name: crash-zoom-punch
            一句话: 全景一拍急推到目标特写
            适用: 功能段点名镜头
            时长: 约 0.5s
            能量: 高
            标签: effects
            ---
            正文
            """);
        write(cards.resolve("camera/plain-note.md"), "纯文本说明，不是参照卡");
        write(cards.resolve("camera/ATTRIBUTION.md"), "# 来源与授权说明");
        Path root = work.resolve("creative-knowledge");
        write(root.resolve("LICENSE"), "MIT");
        ShotRenderTools tools = tools();
        Map<String, Object> index = tools.listReferenceCards();
        assertEquals(1, index.get("count"));
        @SuppressWarnings("unchecked")
        Map<String, List<Map<String, String>>> groups = (Map<String, List<Map<String, String>>>) index.get("cards");
        Map<String, String> card = groups.get("camera").getFirst();
        assertEquals("camera/crash-zoom-punch", card.get("id"));
        assertEquals("全景一拍急推到目标特写", card.get("一句话"));
        assertEquals("高", card.get("能量"));
    }

    @Test
    @DisplayName("读卡正文完整返回，非法 id 与越界路径拒绝")
    void readCardValidatesBoundaries() {
        Path cards = work.resolve("creative-knowledge/reference-cards");
        write(cards.resolve("camera/card.md"), "---\n一句话: x\n---\n## 意图\n把产品拍成旅行");
        ShotRenderTools tools = tools();
        String text = tools.readReferenceCard("camera/card");
        assertTrue(text.contains("## 意图"));
        assertThrows(HeronBusinessException.class, () -> tools.readReferenceCard("camera/missing"));
        assertThrows(HeronBusinessException.class, () -> tools.readReferenceCard("../escape"));
        assertThrows(HeronBusinessException.class, () -> tools.readReferenceCard("flat"));
    }

    @Test
    @DisplayName("heron-kit 货架卡不占精读名额：两张配方卡读满后货架卡仍可读，第三张普通卡才被拒")
    void kitCardsDoNotConsumeTheReadQuota() {
        // 推测（未验证）：第 7、8 轮日志里每次尝试都恰好调用两次 read_reference_card，等于名额，而任务卡要求先读分镜点名的配方卡，
        // 货架卡可能因此读不到（日志当时不记卡名，无法确认）；货架卡不计名额是低成本的排除项。
        Path cards = work.resolve("creative-knowledge/reference-cards");
        write(cards.resolve("camera/a.md"), "---\n一句话: a\n---\n甲");
        write(cards.resolve("camera/b.md"), "---\n一句话: b\n---\n乙");
        write(cards.resolve("camera/c.md"), "---\n一句话: c\n---\n丙");
        write(cards.resolve("heron-kit/stage.md"), "---\n一句话: s\n---\n## 意图\n货架");
        ShotRenderTools tools = tools();
        tools.readReferenceCard("camera/a");
        tools.readReferenceCard("camera/b");
        assertTrue(tools.readReferenceCard("heron-kit/stage").contains("货架"));
        assertTrue(tools.readReferenceCard("camera/c").contains("不要再读卡"));
    }

    @Test
    @DisplayName("货架卡有独立 2 个名额，超额被拒，且被拒的读取不占工具预算")
    void kitCardsHaveTheirOwnCapAndRefusalsAreFree() {
        // 第 9 轮 math：货架卡不限量后模型把五张卡读了个遍，工具预算 8 次在写 HTML 之前耗尽，两发都没交付。
        Path cards = work.resolve("creative-knowledge/reference-cards");
        write(cards.resolve("camera/a.md"), "---\n一句话: a\n---\n甲");
        write(cards.resolve("heron-kit/stage.md"), "---\n一句话: s\n---\n舞台");
        write(cards.resolve("heron-kit/motion.md"), "---\n一句话: m\n---\n动作");
        write(cards.resolve("heron-kit/backdrop.md"), "---\n一句话: b\n---\n底层");
        var budget = new org.dromara.heron.content.research.agentscope.research.ResearchBudget(3, 0);
        ShotRenderTools tools = new ShotRenderTools(work.resolve("shots"), null, Map.of("profileId", "test"),
            ":root{}", "narrative", "scene-1", budget, work.resolve("creative-knowledge"));
        assertTrue(tools.readReferenceCard("heron-kit/stage").contains("舞台"));
        assertTrue(tools.readReferenceCard("heron-kit/motion").contains("动作"));
        assertTrue(tools.readReferenceCard("heron-kit/backdrop").contains("不要再读卡"));
        // 工具预算 3 次，已用 2 次：刚才被拒的那次不该占名额，配方卡仍能读。
        assertTrue(tools.readReferenceCard("camera/a").contains("甲"));
    }

    @Test
    @DisplayName("弹药库缺失时索引返回零并提示，不阻断创作")
    void missingLibraryDegradesGracefully() {
        ShotRenderTools tools = tools();
        Map<String, Object> index = tools.listReferenceCards();
        assertEquals(0, index.get("count"));
        assertFalse(((String) index.get("note")).isBlank());
        assertThrows(HeronBusinessException.class, () -> tools.readReferenceCard("camera/any"));
    }

    @Test
    @DisplayName("真实弹药库索引可扫出三类参照且规模合理")
    void realLibraryIndexes() {
        Path repo = Path.of("../..").toAbsolutePath().normalize();
        if (!Files.isDirectory(repo.resolve("data/creative-knowledge/reference-cards"))) {
            return;
        }
        ShotRenderTools tools = new ShotRenderTools(work, null, Map.of("profileId", "test"),
            ":root{}", "narrative", "scene-1", null, repo.resolve("data/creative-knowledge"));
        Map<String, Object> index = tools.listReferenceCards();
        int count = (int) index.get("count");
        // 下限而不是精确值：mg-styles-15/vibe-knowledge 收录与配方增删都会变总数，精确值只会让每次扩充都改测试。
        assertTrue(count >= 199, "弹药库规模异常偏小：" + count);
        @SuppressWarnings("unchecked")
        Map<String, List<Map<String, String>>> groups = (Map<String, List<Map<String, String>>>) index.get("cards");
        assertTrue(groups.containsKey("video-shotcraft/camera"));
        assertTrue(groups.containsKey("heron-kit"), "货架卡必须在 reference-cards/heron-kit 下才会被索引");
        assertTrue(groups.containsKey("recipes"), "仓库自有可执行配方必须出现在导演候选里");
        assertTrue(groups.get("recipes").size() >= 8, "可执行配方至少 8 张");
        String vox = tools.readReferenceCard("huashu-art-motion/animation-grammar/y2_vox");
        assertNotNull(vox);
        assertTrue(vox.contains("Vox"));
    }

    @Test
    void databaseShelfIsSharedByPlanningListingAndReadingWithoutFileFallback() {
        write(work.resolve("reference-cards/camera/file-only.md"), "# 文件卡\n正文");
        var shelf = Map.of("camera/legacy", new org.dromara.heron.studio.production.ReferenceCardService.Card(
            "旧卡", "---\n一句话: 数据库摘要\n---\n数据库正文"));
        var tools = new ShotRenderTools(work, null, Map.of(), "", "", "scene-1", null, work, shelf);

        var candidates = ShotRenderTools.databaseCandidates(shelf);
        assertEquals(1, candidates.size());
        assertEquals("camera/legacy", candidates.getFirst().id());
        assertEquals(1, tools.listReferenceCards().get("count"));
        assertTrue(tools.readReferenceCard("camera/legacy").contains("数据库正文"));
        assertThrows(HeronBusinessException.class, () -> tools.readReferenceCard("camera/file-only"));
    }

    @Test
    void productionCanListAndReadPackAlongsidePublishedCards() {
        Path pack = work.resolve("recipes/number-counter");
        write(pack.resolve("recipe.json"), """
            {"recipeId":"number-counter","version":1,"summary":"数字滚动","runtime":"hyperframes","deterministic":true}
            """);
        write(pack.resolve("index.html"), "<html>计数器骨架</html>");
        write(pack.resolve("NOTES.md"), "读数终点必须来自事实");
        var tools = new ShotRenderTools(work, null, Map.of(), "", "", "s1", null, work, Map.of());
        assertEquals(1, tools.listReferenceCards().get("count"));
        String card = tools.readReferenceCard("recipes/number-counter");
        assertTrue(card.contains("计数器骨架"));
        assertTrue(card.contains("读数终点必须来自事实"));
        assertTrue(ShotRenderTools.candidates(work, Map.of()).stream().anyMatch(c -> c.id().equals("recipes/number-counter")));
    }

    private static void write(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
