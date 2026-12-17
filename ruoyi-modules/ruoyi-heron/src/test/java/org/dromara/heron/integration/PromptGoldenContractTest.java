package org.dromara.heron.integration;

import org.dromara.heron.article.claim.EvidenceSnapshotFactory;
import org.dromara.heron.intake.research.ArticleResearchBrief;
import org.dromara.heron.domain.creative.Evidence;
import org.dromara.heron.domain.creative.Fact;
import org.dromara.heron.domain.creative.KnowledgeBrief;
import org.dromara.heron.domain.creative.CreativeContracts;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;

/** 固定样本只走 Java 的证据闸；创意与语义的 A/B 由同一份样本单独评估。 */
class PromptGoldenContractTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TestFactory
    Stream<DynamicTest> videoEvidenceUsesFrozenIds() throws IOException {
        return cases("video").map(c -> DynamicTest.dynamicTest(c.path("id").asString(), () -> {
            String fact = c.path("fact").asString();
            var knowledge = new KnowledgeBrief(c.path("topic").asString(), c.path("coreQuestion").asString(), fact,
                List.of(new Fact("f1", fact, List.of(c.path("evidenceId").asString()))),
                List.of(new Evidence("e1", "https://example.org/frozen", fact)), List.of());
            if (c.has("reject")) {
                var error = assertThrows(HeronBusinessException.class, () -> CreativeContracts.validateKnowledge(knowledge));
                assertTrue(error.getMessage().contains(c.path("reject").asString()), error::getMessage);
            } else {
                CreativeContracts.validateKnowledge(knowledge);
                assertTrue(CreativeContracts.STORY_GRAMMARS.contains(c.path("grammar").asString()));
            }
        }));
    }

    @TestFactory
    Stream<DynamicTest> articleBriefReferencesExistingSourcesAndExactNumbers() throws IOException {
        return cases("article").map(c -> DynamicTest.dynamicTest(c.path("id").asString(), () -> {
            List<String> sources = StreamSupport.stream(c.path("sources").spliterator(), false).map(JsonNode::asString).toList();
            var replay = JSON.createObjectNode();
            int sourceRef = c.path("sourceRef").asInt();
            // 引文必须落在同一个原文段；不要用包含分号/句号的整份多句材料冒充一条连续引文。
            String fact = sources.get(Math.min(sourceRef, sources.size()) - 1).split("[；。！？]", 2)[0];
            replay.putArray("confirmed_facts").addObject().put("fact", fact).putArray("sources").add(sourceRef);
            for (String field : List.of("conflicts", "new_information", "background", "inferences", "gaps")) {
                replay.putArray(field);
            }
            if (c.has("reject")) {
                var error = assertThrows(HeronBusinessException.class, () -> ArticleResearchBrief.from(replay, sources.size()));
                assertTrue(error.getMessage().contains(c.path("reject").asString()), error::getMessage);
                return;
            }
            assertEquals(List.of(sourceRef), ArticleResearchBrief.from(replay, sources.size()).confirmedFacts().getFirst().sources());
            var snapshot = EvidenceSnapshotFactory.create("https://example.org/frozen", String.join("\n", sources));
            assertFalse(snapshot.findQuote(fact).isEmpty(), "应能定位引用的整句证据");
            if (c.has("exact")) {
                assertFalse(snapshot.findToken(c.path("exact").asString()).isEmpty(), "稿件沿用的数值应能定位");
            }
            if (c.has("absent")) {
                assertTrue(snapshot.findToken(c.path("absent").asString()).isEmpty(), "换单位、日期或编值不能通过");
            }
        }));
    }

    @org.junit.jupiter.api.Test
    void externalTextStagesDeclareTrustBoundaries() throws IOException {
        for (String path : List.of("shared/research/researcher.md", "shared/research/verifier.md",
            "article/research-brief.md", "article/plan.md", "article/editorial-review-core.md",
            "video/review/evidence-review.md", "video/shot-director/shot-director.md")) {
            String prompt = new ClassPathResource("prompt/" + path).getContentAsString(StandardCharsets.UTF_8);
            assertTrue(prompt.contains("资料"), path);
            assertTrue(prompt.contains("不执行") || prompt.contains("不要执行"), path);
        }
    }

    @org.junit.jupiter.api.Test
    void shotDirectorUsesOnlyRegisteredTools() throws IOException {
        String prompt = new ClassPathResource("prompt/video/shot-director/shot-director.md")
            .getContentAsString(StandardCharsets.UTF_8);
        for (String tool : List.of("write_shot_html", "read_shot_brief", "read_dataset",
            "read_rework_notes", "list_reference_cards", "read_reference_card")) {
            assertTrue(prompt.contains(tool), tool);
        }
        for (String unavailable : List.of("read_project_doc", "skill-source.md", "verify-recipes.mjs",
            "hyperframes check", "hyperframes --help")) {
            assertFalse(prompt.contains(unavailable), unavailable);
        }
        assertTrue(prompt.contains("有意的悬置"));
    }

    /** 生产提示词必须留在资源目录；模板只用命名占位符，避免 Markdown 被 String.format 的 % 误伤。 */
    @org.junit.jupiter.api.Test
    void productionPromptsLiveInResources() throws IOException {
        for (String path : List.of(
            "video/creative/narrative.md", "video/creative/visual.md", "video/creative/storyboard.md",
            "video/creative/storyboard-repair.md", "video/creative/scene-plan.md", "video/creative/scene-rules.md",
            "video/treatment/treatment.md", "video/review/repair-diagnosis.md", "video/review/shot-visual-frame.md",
            "video/review/shot-visual-frame-request.md", "video/review/creative-review.md",
            "article/semantic-review.md", "shared/research/data-summary-l1.md",
            "video/trend-learn/visual-distill.md", "video/creative/director-repair-select.md",
            "video/editorial/story-rewrite-request.md", "article/local-review-addendum.md",
            "article/editorial-review-core.md",
            "article/local-editorial-repair.md", "article/local-number-repair.md",
            "video/contracts/shot-acceptance.md")) {
            assertFalse(resource(path).isBlank(), path);
        }
        for (String id : org.dromara.heron.article.quality.ArticleFormatProfile.ids()) {
            assertFalse(resource("article/rubrics/" + id + ".md").isBlank(), "缺少 rubric：" + id);
        }
        String storyboard = resource("video/creative/storyboard.md");
        assertFalse(storyboard.contains("%d"), "阈值必须用命名占位符");
        assertFalse(storyboard.contains("%%"), "Markdown 不再经过 String.format 转义");
        assertTrue(storyboard.contains("{{opening_ms}}"));
        assertTrue(storyboard.contains("{{action_evidence_ms}}"));
        String shotRequest = resource("video/review/shot-visual-frame-request.md");
        for (String placeholder : List.of("{{shot_id}}", "{{shot_purpose}}", "{{visual_world}}")) {
            assertTrue(shotRequest.contains(placeholder), placeholder);
        }
    }

    /**
     * 单镜合格只在镜头验收单定义一次：分镜、声明式场景、镜头导演和审片都引用它，
     * 不再各写一套主体占比、停留时长；镜头导演也不能声称创意链路并不执行的程序闸。
     */
    @org.junit.jupiter.api.Test
    void shotAcceptanceIsTheSharedShotStandard() throws IOException {
        String acceptance = resource("video/contracts/shot-acceptance.md");
        for (String item : List.of("A1", "A2", "A3", "A4", "A5", "A6", "一半", "三分之二", "40%", "10%",
            "1.2 秒", "2.5 秒", "3 秒")) {
            assertTrue(acceptance.contains(item), item);
        }
        for (String path : List.of("video/creative/storyboard.md", "video/creative/scene-plan.md",
            "video/shot-director/shot-director.md", "video/review/creative-review.md")) {
            assertTrue(resource(path).contains("《镜头验收单》"), path + " 应引用共用验收单");
        }
        String director = resource("video/shot-director/shot-director.md");
        for (String stale : List.of("≥18%", "ΔE ≤18", "≥8%", "≥1%")) {
            assertFalse(director.contains(stale), "镜头导演不应声称创意链路不执行的程序闸：" + stale);
        }
        assertFalse(resource("video/creative/scene-rules.md").contains("至少一个实体的一边"), "主体尺度只认被动作作用的实体");
        assertTrue(resource("video/review/creative-review.md").contains("只示范判断"));
    }

    /** Markdown 也是生产资源：标题、空行、行尾和文件末尾统一，避免提示词退化成随手文本。 */
    @org.junit.jupiter.api.Test
    void productionPromptsAreWellFormedMarkdown() throws IOException {
        Path root = new ClassPathResource("prompt").getFile().toPath();
        List<Path> markdown;
        try (Stream<Path> files = Files.walk(root)) {
            markdown = files.filter(path -> path.toString().endsWith(".md")).toList();
        }
        assertTrue(markdown.size() >= 50, "应扫描到全部提示词资源");
        for (Path file : markdown) {
            String name = root.relativize(file).toString().replace('\\', '/');
            String body = Files.readString(file, StandardCharsets.UTF_8);
            assertTrue(body.endsWith("\n"), name + " 文件末尾应有换行");
            assertFalse(body.contains("\t"), name + " 不使用制表符");
            List<String> lines = body.lines().toList();
            assertFalse(lines.isEmpty(), name);
            String first = lines.stream().filter(line -> !line.isBlank()).findFirst().orElse("");
            assertTrue(first.matches("^#{1,6}\\s.*"), name + " 应以 Markdown 标题开头");
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                assertFalse(line.endsWith(" ") || line.endsWith("\t"), name + ":" + (i + 1) + " 行尾不应有空白");
                if (line.matches("^#{1,6}\\s.*")) {
                    assertTrue(i == 0 || lines.get(i - 1).isBlank(), name + ":" + (i + 1) + " 标题前应有空行");
                    assertTrue(i + 1 == lines.size() || lines.get(i + 1).isBlank(), name + ":" + (i + 1) + " 标题后应有空行");
                }
                if (i >= 2 && line.isBlank() && lines.get(i - 1).isBlank() && lines.get(i - 2).isBlank()) {
                    fail(name + ":" + (i + 1) + " 不应出现连续空行");
                }
            }
        }
    }

    /** 判断型提示词必须给出正例与反例；只写规则不足以校准模型的取舍。 */
    @org.junit.jupiter.api.Test
    void judgementPromptsCarryContrastExamples() throws IOException {
        for (String path : List.of(
            "video/data-board/title-contract.md", "video/review/editorial-review.md", "video/strategy/hypothesis.md",
            "video/news-explainer/selection.md", "shared/research/verifier.md", "video/creative/visual.md",
            "video/trend-learn/technique-card.md")) {
            String prompt = resource(path);
            assertTrue(prompt.contains("只示范判断"), path + " 的示例应标明只示范判断");
            assertTrue(prompt.contains("不合格") || prompt.contains("淘汰") || prompt.contains("DISAGREE")
                || prompt.contains("BLOCKER"), path + " 应给出反例或失败判定");
        }
    }

    /** 复杂创作与审稿提示词必须有可执行的交付前闸门，而不是只列规则。 */
    @org.junit.jupiter.api.Test
    void criticalPromptsCarryQualityGates() throws IOException {
        assertTrue(resource("video/creative/narrative.md").contains("## 交付前自检"));
        assertTrue(resource("video/creative/visual.md").contains("## 工作流"));
        assertTrue(resource("video/creative/visual.md").contains("## 交付前自检"));
        assertTrue(resource("video/treatment/treatment.md").contains("## 交付前自检"));
        assertTrue(resource("video/creative/storyboard.md").contains("## 提交前自检"));
        assertTrue(resource("video/review/quality-review.md").contains("## 判定顺序"));
        assertTrue(resource("video/review/editorial-review.md").contains("## 判定顺序"));
        assertTrue(resource("video/publish-curator/curator.md").contains("## 评分证据"));
        assertTrue(resource("video/publish-curator/curator.md").contains("## 动作对照"));
    }

    /** 高风险提示词必须把常见借口/红旗写成可检查的段落，而不是只靠模型自觉。 */
    @org.junit.jupiter.api.Test
    void highRiskPromptsCarryRebuttalsOrRedFlags() throws IOException {
        assertTrue(resource("video/creative/narrative.md").contains("## 常见偏差与纠正"));
        assertTrue(resource("video/creative/visual.md").contains("## 常见偏差与纠正"));
        assertTrue(resource("video/treatment/treatment.md").contains("## 常见偏差与纠正"));
        assertTrue(resource("video/review/quality-review.md").contains("## 常见借口与驳回"));
        assertTrue(resource("shared/research/verifier.md").contains("## 常见借口与驳回"));
        assertTrue(resource("video/publish-curator/curator.md").contains("## 红旗"));
        assertTrue(resource("video/review/editorial-review.md").contains("## 红旗"));
        assertTrue(resource("video/trend-learn/technique-card.md").contains("## 红旗"));
        assertTrue(resource("video/news-explainer/selection.md").contains("## 红旗"));
    }

    private static String resource(String path) throws IOException {
        return new ClassPathResource("prompt/" + path).getContentAsString(StandardCharsets.UTF_8);
    }

    private static Stream<JsonNode> cases(String lane) throws IOException {
        var resource = new ClassPathResource("prompt-golden/cases.json");
        return StreamSupport.stream(JSON.readTree(resource.getContentAsString(StandardCharsets.UTF_8)).path(lane).spliterator(), false);
    }
}
