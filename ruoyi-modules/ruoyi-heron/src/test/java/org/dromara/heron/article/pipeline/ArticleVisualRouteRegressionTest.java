package org.dromara.heron.article.pipeline;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.image.IllustrationSource;
import org.dromara.heron.article.image.VisualImageSource;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.quality.ArticleVisualAudit;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.visual.VisualKind;
import org.dromara.heron.domain.visual.VisualProvenance;
import org.dromara.heron.domain.visual.VisualRenderResult;
import org.dromara.heron.domain.visual.VisualRoute;
import org.dromara.heron.domain.visual.VisualSpec;
import org.dromara.heron.kernel.illustration.IllustrationBrief;
import org.dromara.heron.kernel.illustration.IllustrationProvenance;
import org.dromara.heron.kernel.illustration.StyleCard;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.dromara.heron.kernel.visual.VisualRenderer;
import org.dromara.heron.kernel.visual.VisualSpecs;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.*;

/** P3b 图文视觉路由：契约回填/越权、题材默认、双路线回退、共享闸、溯源进冻结包。 */
class ArticleVisualRouteRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String Q1 = "从 12 月 8 日起，桌面同步功能开始向 Windows 用户分批开放，首批覆盖 3 个地区。";
    private static final String Q2 = "设置页面会显示“可体验”状态，看不到这个状态，说明这一批还没有轮到。";
    private static final String SOURCE = Q1 + " " + Q2;
    private static final Map<String, byte[]> PNG_CACHE = new ConcurrentHashMap<>();
    private static final Color[] COLORS = {
        Color.RED, Color.BLUE, Color.GREEN, Color.ORANGE, Color.MAGENTA, Color.CYAN,
        Color.PINK, Color.YELLOW, new Color(20, 60, 120), new Color(120, 30, 90)};

    @Test
    void legacyPlanBackfillsKindFromImageRoleAndStaysInherited() {
        var plan = JSON.createObjectNode();
        var intents = plan.putArray("image_intents");
        intents.addObject().put("section", 1).put("image_role", "concept");
        intents.addObject().put("section", 2).put("image_role", "scene");
        intents.addObject().put("section", 3).put("image_role", "history");
        intents.addObject().put("section", 4).put("image_role", "science");
        intents.addObject().put("section", 5);

        ArticleVisualContract.freezeVisualKinds(plan);

        assertEquals("concept_illustration", intents.get(0).path("visual_kind").asString());
        assertEquals("scene_photo", intents.get(1).path("visual_kind").asString());
        assertEquals("history_photo", intents.get(2).path("visual_kind").asString());
        assertEquals("science_photo", intents.get(3).path("visual_kind").asString());
        assertEquals("scene_photo", intents.get(4).path("visual_kind").asString());
        assertTrue(intents.get(0).path("visual_kind_inherited").asBoolean());
        assertTrue(ArticleVisualContract.explicitKind(intents.get(0)).isEmpty());
        // 旧段落（未经过策划冻结）直接按旧 image_role 行为识别，不进入新契约路由。
        var legacy = JSON.createObjectNode().put("image_role", "concept");
        assertTrue(ArticleVisualContract.explicitKind(legacy).isEmpty());
        assertEquals(VisualKind.CONCEPT_ILLUSTRATION, ArticleVisualContract.effectiveKind(legacy));
    }

    @Test
    void unknownKindAndOverreachingRoutesEnterPlanRepairIssues() {
        var format = ArticleFormatProfile.standard();
        var badKind = validPlan(format);
        ((ObjectNode) badKind.path("image_intents").get(0)).put("visual_kind", "poster");
        var kindError = assertThrows(HeronBusinessException.class,
            () -> planner().validatePlan(badKind, SOURCE, format));
        assertEquals("article_auto_plan", kindError.getCode());
        assertTrue(kindError.getMessage().contains("visual_kind"), kindError.getMessage());

        for (Object[] item : List.of(
            new Object[] {"chart", "generate"},
            new Object[] {"scene_photo", "code"},
            new Object[] {"concept_illustration", "search"},
            new Object[] {"atmosphere", "code"})) {
            var plan = validPlan(format);
            var intent = (ObjectNode) plan.path("image_intents").get(0);
            intent.put("visual_kind", (String) item[0]).put("visual_route", (String) item[1]);
            var error = assertThrows(HeronBusinessException.class,
                () -> planner().validatePlan(plan, SOURCE, format), item[0] + "/" + item[1]);
            assertEquals("article_auto_plan", error.getCode());
            assertTrue(error.getMessage().contains("越权"), error.getMessage());
        }
    }

    @Test
    void codeRouteRequiresRegisteredThemeMapping() {
        var noTheme = new StyleCard("no-theme-card", "1", "无主题卡", "dna",
            Map.of("default", "fragment"),
            new StyleCard.GateThresholds(0.5, 0.9, 0.01, 0.5, 0.5, 0.5),
            new StyleCard.LabelRules(4, 6));
        var cards = new java.util.ArrayList<>(new StyleCardRegistry().all());
        cards.add(noTheme);
        var planner = new ArticlePlanner(null, null, new StyleCardRegistry(cards));
        var format = ArticleFormatProfile.standard();
        var plan = validPlan(format);
        var intent = (ObjectNode) plan.path("image_intents").get(0);
        intent.put("visual_kind", "chart");
        ((ObjectNode) intent.path("illustration_brief")).put("style_card", "no-theme-card");

        var error = assertThrows(HeronBusinessException.class, () -> planner.validatePlan(plan, SOURCE, format));

        assertTrue(error.getMessage().contains("visual_theme_unknown"), error.getMessage());
    }

    @Test
    void conceptIllustrationPrefersCodeForDataAndKnowledgeAndGenerateForNewsStory() {
        Optional<VisualRoute> none = Optional.empty();
        assertEquals(List.of(VisualRoute.CODE, VisualRoute.GENERATE),
            ArticleVisualContract.routeSequence(VisualKind.CONCEPT_ILLUSTRATION, none, "data-story", "", "",
                "plain-sketch", true));
        assertEquals(List.of(VisualRoute.CODE, VisualRoute.GENERATE),
            ArticleVisualContract.routeSequence(VisualKind.CONCEPT_ILLUSTRATION, none, "knowledge", "", "",
                "plain-sketch", true));
        assertEquals(List.of(VisualRoute.CODE, VisualRoute.GENERATE),
            ArticleVisualContract.routeSequence(VisualKind.CONCEPT_ILLUSTRATION, none, "practical-guide", "", "",
                "plain-sketch", true));
        assertEquals(List.of(VisualRoute.CODE, VisualRoute.GENERATE),
            ArticleVisualContract.routeSequence(VisualKind.CONCEPT_ILLUSTRATION, none, "", "DATA_STORY", "",
                "plain-sketch", true));
        assertEquals(List.of(VisualRoute.GENERATE, VisualRoute.CODE),
            ArticleVisualContract.routeSequence(VisualKind.CONCEPT_ILLUSTRATION, none, "breaking-news", "", "",
                "plain-sketch", true));
        assertEquals(List.of(VisualRoute.GENERATE, VisualRoute.CODE),
            ArticleVisualContract.routeSequence(VisualKind.CONCEPT_ILLUSTRATION, none, "opinion", "", "",
                "plain-sketch", true));
        assertEquals(List.of(VisualRoute.GENERATE, VisualRoute.CODE),
            ArticleVisualContract.routeSequence(VisualKind.CONCEPT_ILLUSTRATION, none, "standard", "HUMAN_STORY", "",
                "plain-sketch", true));
        // 风格卡没有代码主题映射时不走 code：默认概念插画只走 generate，显式 code 则拒收。
        assertEquals(List.of(VisualRoute.GENERATE),
            ArticleVisualContract.routeSequence(VisualKind.CONCEPT_ILLUSTRATION, none, "data-story", "", "",
                "unknown-theme", false));
        var explicit = assertThrows(HeronBusinessException.class,
            () -> ArticleVisualContract.routeSequence(VisualKind.CONCEPT_ILLUSTRATION,
                Optional.of(VisualRoute.CODE), "data-story", "", "", "unknown-theme", false));
        assertEquals("visual_spec_invalid", explicit.getCode());
        // 结构化六类只接受 code，且不降级检索/生图；氛围图不走 code。
        assertEquals(List.of(VisualRoute.CODE), ArticleVisualContract.routeSequence(VisualKind.CHART,
            Optional.of(VisualRoute.CODE), "data-story", "", "", "plain-sketch", true));
        assertEquals(List.of(VisualRoute.SEARCH), ArticleVisualContract.routeSequence(VisualKind.SCIENCE_PHOTO,
            none, "data-story", "", "", "plain-sketch", true));
        assertThrows(HeronBusinessException.class, () -> ArticleVisualContract.routeSequence(VisualKind.ATMOSPHERE,
            Optional.of(VisualRoute.CODE), "", "", "", "plain-sketch", true));
    }

    @Test
    void conceptRouteSwitchesBetweenCodeAndGenerateBeforeRetrievalFallback() {
        var images = mock(ArticleImageSources.class);
        var illustrations = mock(IllustrationSource.class);
        var renderer = mock(VisualRenderer.class);
        var visualSource = new VisualImageSource(renderer);
        var visuals = new ArticleVisuals(images, illustrations, visualSource);
        when(images.search(anyString(), anyString())).thenReturn(List.of(pexels("p1")));
        when(illustrations.openBudget(anyInt())).thenReturn(null);
        var provenance = new IllustrationProvenance("model-a", "vendor", "plain-sketch", "1", "prompt", 7L,
            "2026-12-15T00:00:00Z");
        var generated = new IllustrationSource.GeneratedIllustration("gen-1", "批次分布", new byte[] {9}, 1920, 1080,
            List.of("区域"), provenance);
        when(illustrations.generate(any(IllustrationBrief.class), anyString(),
            nullable(IllustrationSource.ArticleBudget.class))).thenReturn(generated);
        when(illustrations.candidate(generated)).thenReturn(new ArticleImageSources.Candidate("illustration", "gen-1",
            "批次分布", "AI", "GENERATED", URI.create("urn:test:gen-1")));

        // 数据类默认 code 优先：生成器可用也不调用，直接产程序化候选。
        doAnswer(call -> renderResult(call.getArgument(0), false)).when(renderer).render(any(), any());
        var codeFirst = visuals.buildOffers(draft(conceptParagraph("data-story")), "pexels");
        assertEquals(VisualImageSource.PROVIDER, codeFirst.get(1).getFirst().provider());
        verify(illustrations, never()).generate(any(), anyString(), any());

        // code 失败时切 generate（只换路线，不拿检索图顶替）。
        doThrow(new HeronBusinessException(503, "visual_render_failed", "渲染进程失败"))
            .when(renderer).render(any(), any());
        var codeFailed = visuals.buildOffers(draft(conceptParagraph("data-story")), "pexels");
        assertEquals("illustration", codeFailed.get(1).getFirst().provider());
        verify(images, never()).search(anyString(), anyString());

        // 新闻类默认 generate 优先；generate 失败时切 code。
        doThrow(new HeronBusinessException(503, "illustration_model_failed", "模型链失败"))
            .when(illustrations).generate(any(IllustrationBrief.class), anyString(),
                nullable(IllustrationSource.ArticleBudget.class));
        doAnswer(call -> renderResult(call.getArgument(0), false)).when(renderer).render(any(), any());
        var newsFallback = visuals.buildOffers(draft(conceptParagraph("breaking-news")), "pexels");
        assertEquals(VisualImageSource.PROVIDER, newsFallback.get(1).getFirst().provider());
        verify(images, never()).search(anyString(), anyString());

        // 两条路线都失败后才回退现有检索链。
        doThrow(new HeronBusinessException(409, "visual_gate_failed", "质量闸失败"))
            .when(renderer).render(any(), any());
        var bothFailed = visuals.buildOffers(draft(conceptParagraph("breaking-news")), "pexels");
        assertEquals("pexels", bothFailed.get(1).getFirst().provider());
        verify(images).search("pexels", "desktop app");
    }

    @Test
    void structuredRenderFailureIsNamedAndNeverUsesRetrievalOrGeneration() {
        var images = mock(ArticleImageSources.class);
        var illustrations = mock(IllustrationSource.class);
        when(illustrations.openBudget(anyInt())).thenReturn(null);
        when(images.search(anyString(), anyString())).thenReturn(List.of(pexels("p1")));
        var renderer = mock(VisualRenderer.class);
        doThrow(new HeronBusinessException(503, "visual_render_failed", "渲染进程失败"))
            .when(renderer).render(any(), any());
        var visuals = new ArticleVisuals(images, illustrations, new VisualImageSource(renderer));

        var error = assertThrows(HeronBusinessException.class,
            () -> visuals.buildOffers(draft(structuredParagraph(VisualKind.CHART)), "pexels"));

        assertEquals("article_auto_visual_render_failed", error.getCode());
        assertTrue(error.getMessage().contains("visual_render_failed"), error.getMessage());
        verify(images, never()).search(anyString(), anyString());
        verify(illustrations, never()).generate(any(), anyString(), any());

        // 渲染器缺失：结构化具名拒绝，概念插画回退 generate（未装配时再检索）。
        var missingRenderer = new ArticleVisuals(images, illustrations, new VisualImageSource(null));
        var missing = assertThrows(HeronBusinessException.class,
            () -> missingRenderer.buildOffers(draft(structuredParagraph(VisualKind.CHART)), "pexels"));
        assertEquals("article_auto_visual_render_failed", missing.getCode());
        var concept = missingRenderer.buildOffers(draft(conceptParagraph("data-story")), "pexels");
        assertEquals("pexels", concept.get(1).getFirst().provider());
    }

    @Test
    void unboundOrMismatchedNumbersFailVisualGate() {
        var images = mock(ArticleImageSources.class);
        var illustrations = mock(IllustrationSource.class);
        when(illustrations.openBudget(anyInt())).thenReturn(null);
        var renderer = mock(VisualRenderer.class);
        doAnswer(call -> renderResult(call.getArgument(0), false)).when(renderer).render(any(), any());
        var visuals = new ArticleVisuals(images, illustrations, new VisualImageSource(renderer));

        // 段落数字 999 不在证据卡引文（3）里：共享闸按 ref 数值集合拒收。
        var mismatch = structuredParagraph(VisualKind.CHART);
        mismatch.put("text", "首批覆盖 999 个地区。");
        var mismatchError = assertThrows(HeronBusinessException.class,
            () -> visuals.buildOffers(draft(mismatch), "pexels"));
        assertEquals("article_auto_visual_gate_failed", mismatchError.getCode());
        assertTrue(mismatchError.getMessage().contains("visual_gate_failed"), mismatchError.getMessage());
        verify(images, never()).search(anyString(), anyString());

        // 没有证据卡绑定：ref 查不到账本，同样过不了共享闸。
        var unbound = structuredParagraph(VisualKind.KNOWLEDGE_CARD);
        unbound.remove("visual_ref");
        unbound.remove("visual_evidence");
        var unboundError = assertThrows(HeronBusinessException.class,
            () -> visuals.buildOffers(draft(unbound), "pexels"));
        assertEquals("article_auto_visual_gate_failed", unboundError.getCode());
        assertTrue(unboundError.getMessage().contains("visual_gate_failed"), unboundError.getMessage());

        // 渲染器 manifest 报溢出/裁切也走 visual_gate_failed。
        doAnswer(call -> renderResult(call.getArgument(0), true)).when(renderer).render(any(), any());
        var overflow = assertThrows(HeronBusinessException.class,
            () -> visuals.buildOffers(draft(structuredParagraph(VisualKind.PROCESS)), "pexels"));
        assertEquals("article_auto_visual_gate_failed", overflow.getCode());
        assertTrue(overflow.getMessage().contains("visual_gate_failed"), overflow.getMessage());
    }

    @Test
    void codeProvenanceIsWrittenIntoFrozenAssetsManifest() throws Exception {
        var images = mock(ArticleImageSources.class);
        var illustrations = mock(IllustrationSource.class);
        when(illustrations.openBudget(anyInt())).thenReturn(null);
        var renderer = mock(VisualRenderer.class);
        doAnswer(call -> renderResult(call.getArgument(0), false)).when(renderer).render(any(), any());
        var visualSource = new VisualImageSource(renderer);
        var visuals = new ArticleVisuals(images, illustrations, visualSource);

        var draft = JSON.createObjectNode().put("title", "批次分布");
        var paragraphs = draft.putArray("paragraphs");
        paragraphs.add(structuredParagraph(VisualKind.CHART));
        for (int i = 2; i <= 4; i++) {
            paragraphs.addObject().put("text", "第" + i + "段说明").put("card", i)
                .put("image_query", "q" + i).put("image_role", "scene");
        }
        when(images.search("pexels", "q2")).thenReturn(List.of(pexels("13")));
        when(images.search("pexels", "q3")).thenReturn(List.of(pexels("14")));
        when(images.search("pexels", "q4")).thenReturn(List.of(pexels("15")));

        var offers = visuals.buildOffers(draft, "pexels");
        assertEquals(VisualImageSource.PROVIDER, offers.get(1).getFirst().provider());
        var picked = visuals.usablePick(offers.get(1), 1, new HashSet<>(), new ArrayList<>(), 1, List::of);
        assertEquals(VisualImageSource.PROVIDER, picked.selection().provider());
        assertEquals("OWNED", picked.rightsStatus());
        assertNotNull(picked.visual());
        assertEquals("chart-v1", picked.visual().template());

        var sources = mock(ArticleImageSources.class);
        when(sources.load("pexels", "13")).thenReturn(ArticleBundleServiceTest.image(13, 13, 48));
        when(sources.load("pexels", "14")).thenReturn(ArticleBundleServiceTest.image(14, 14, 48));
        when(sources.load("pexels", "15")).thenReturn(ArticleBundleServiceTest.image(15, 15, 48));
        var picks = new HashMap<String, ArticleBundleService.Selection>();
        for (var entry : offers.entrySet()) {
            picks.put(Integer.toString(entry.getKey()),
                new ArticleBundleService.Selection(entry.getValue().getFirst().provider(),
                    entry.getValue().getFirst().id()));
        }
        var bundles = new ArticleBundleService(sources, null, visualSource);
        byte[] zip = bundles.build(ArticleBundleServiceTest.article(), picks);
        var manifest = JSON.readTree(unzip(zip).get("assets.json"));
        JsonNode visualAsset = null;
        for (JsonNode asset : manifest.path("images")) {
            if ("programmatic".equals(asset.path("provider").asString())) visualAsset = asset;
        }
        assertNotNull(visualAsset);
        assertEquals("code", visualAsset.path("route").asString());
        assertEquals("code", visualAsset.path("visual_route").asString());
        assertFalse(visualAsset.path("ai_generated").asBoolean());
        assertEquals("OWNED", visualAsset.path("rights_status").asString());
        var visual = visualAsset.path("visual");
        assertEquals("programmatic", visual.path("provider").asString());
        assertEquals("chart", visual.path("kind").asString());
        assertEquals("chart-v1", visual.path("template").asString());
        assertEquals("visual-renderer/1", visual.path("rendererVersion").asString());
        assertEquals("plain-sketch", visual.path("theme").asString());
        assertFalse(visual.path("specHash").asString().isBlank());
        assertEquals(7L, visual.path("seed").asLong());
        assertEquals("claim:card-1", visual.path("refs").get(0).asString());
        assertEquals("code", visual.path("route").asString());
        // 检索图也写实际路线。
        for (JsonNode asset : manifest.path("images")) {
            if ("pexels".equals(asset.path("provider").asString())) {
                assertEquals("search", asset.path("route").asString());
            }
        }
    }


    @Test
    void visualAuditCarriesProgrammaticRouteAndTemplate() {
        var metric = new ArticleVisualAudit.ImageMetric("1", "programmatic", "asset-1", 1920, 1080,
            0x1234_5678_9abc_def0L, "code", "chart-v1", "plain-sketch", "spec-hash");
        var report = ArticleVisualAudit.inspect(Map.of("1", metric));

        assertTrue(report.pass(), report.findings().toString());
        var json = report.toJson();
        assertEquals("code", json.path("routes").path("1").asString());
        assertEquals("chart-v1", json.path("templates").path("1").asString());
    }

    @Test
    void legacyConceptWithoutVisualRendererStillUsesGenerateChain() {
        var images = mock(ArticleImageSources.class);
        var illustrations = mock(IllustrationSource.class);
        var visuals = new ArticleVisuals(images, illustrations);
        var paragraph = JSON.createObjectNode().put("text", Q1).put("image_query", "desktop app")
            .put("image_role", "concept");
        paragraph.set("illustration_brief", JSON.readTree(
            "{\"style_card\":\"plain-sketch\",\"anchor\":\"批次分布\",\"structure_type\":\"流程\","
                + "\"metaphor\":\"分批开放\",\"elements\":[\"desktop\"],\"labels\":[\"区域\"],\"seed\":7}"));
        when(illustrations.openBudget(1)).thenReturn(null);
        var provenance = new IllustrationProvenance("model-a", "vendor", "plain-sketch", "1", "prompt", 7L,
            "2026-12-15T00:00:00Z");
        var generated = new IllustrationSource.GeneratedIllustration("gen-7", "批次分布", new byte[] {9}, 1920,
            1080, List.of("区域"), provenance);
        when(illustrations.generate(any(IllustrationBrief.class), eq("第 1 段"),
            nullable(IllustrationSource.ArticleBudget.class))).thenReturn(generated);
        when(illustrations.candidate(generated)).thenReturn(new ArticleImageSources.Candidate("illustration", "gen-7",
            "批次分布", "AI", "GENERATED", URI.create("urn:test:gen-7")));

        var offers = visuals.buildOffers(draft(paragraph), "pexels");

        assertEquals("illustration", offers.get(1).getFirst().provider());
        verify(images, never()).search(anyString(), anyString());
    }

    private static ObjectNode structuredParagraph(VisualKind kind) {
        var part = JSON.createObjectNode().put("text", "首批覆盖 3 个地区。").put("card", 1)
            .put("image_query", "region rollout").put("image_role", "concept")
            .put("visual_kind", kind.code()).put("visual_theme", "plain-sketch")
            .put("visual_format", "data-story").put("visual_ref", "claim:card-1").put("visual_title", "批次分布");
        part.putObject("visual_evidence").put("claim", "首批覆盖 3 个地区").put("quote", "首批覆盖 3 个地区。");
        var brief = part.putObject("illustration_brief");
        brief.put("style_card", "plain-sketch").put("anchor", "批次分布").put("structure_type", "流程")
            .put("metaphor", "分批开放").put("seed", 7);
        brief.putArray("elements").add("desktop").add("tablet");
        brief.putArray("labels").add("区域").add("时间");
        return part;
    }

    private static ObjectNode conceptParagraph(String format) {
        var part = JSON.createObjectNode().put("text", "首批覆盖 3 个地区。").put("card", 1)
            .put("image_query", "desktop app").put("image_role", "concept")
            .put("visual_kind", "concept_illustration").put("visual_theme", "plain-sketch")
            .put("visual_format", format).put("visual_ref", "claim:card-1").put("visual_title", "批次分布");
        part.putObject("visual_evidence").put("claim", "首批覆盖 3 个地区").put("quote", "首批覆盖 3 个地区。");
        var brief = part.putObject("illustration_brief");
        brief.put("style_card", "plain-sketch").put("anchor", "批次分布").put("structure_type", "流程")
            .put("metaphor", "分批开放").put("seed", 7);
        brief.putArray("elements").add("desktop").add("tablet");
        brief.putArray("labels").add("区域").add("时间");
        return part;
    }

    private static ObjectNode draft(ObjectNode paragraph) {
        var draft = JSON.createObjectNode().put("title", "批次分布").put("category", "knowledge");
        draft.putArray("paragraphs").add(paragraph);
        return draft;
    }

    private static ArticleImageSources.Candidate pexels(String id) {
        return new ArticleImageSources.Candidate("pexels", id, "Desktop app", "Author", "PEXELS",
            URI.create("https://www.pexels.com/photo/" + id + "/"));
    }

    private static VisualRenderResult renderResult(VisualSpec spec, boolean overflow) {
        int[] dims = VisualSpecs.expectedDimensions(spec.aspect());
        String key = dims[0] + "x" + dims[1];
        byte[] png = PNG_CACHE.computeIfAbsent(key, k -> {
            try {
                var image = new BufferedImage(dims[0], dims[1], BufferedImage.TYPE_INT_RGB);
                Graphics2D g = image.createGraphics();
                try {
                    g.setColor(Color.WHITE);
                    g.fillRect(0, 0, dims[0], dims[1]);
                    for (int i = 0; i < COLORS.length; i++) {
                        g.setColor(COLORS[i]);
                        g.fillRect(60 + i * 170, 200 + (i % 3) * 180, 120, 100);
                    }
                } finally {
                    g.dispose();
                }
                var out = new ByteArrayOutputStream();
                ImageIO.write(image, "png", out);
                return out.toByteArray();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        String template = spec.kind() + "-v1";
        var provenance = new VisualProvenance(VisualProvenance.PROVIDER, spec.kind(), template,
            "visual-renderer/1", spec.theme(), "spec-" + spec.kind() + "-" + spec.title(), spec.seed(),
            VisualSpecs.refs(spec));
        return new VisualRenderResult(png, "<svg/>", provenance, dims[0], dims[1],
            Map.ofEntries(Map.entry("templateId", template), Map.entry("rendererVersion", "visual-renderer/1"),
                Map.entry("kind", spec.kind()), Map.entry("theme", spec.theme()), Map.entry("aspect", spec.aspect()),
                Map.entry("width", dims[0]), Map.entry("height", dims[1]), Map.entry("overflow", overflow),
                Map.entry("clipped", overflow), Map.entry("seed", spec.seed()), Map.entry("issues", List.of())));
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws Exception {
        var entries = new HashMap<String, byte[]>();
        try (var in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                entries.put(entry.getName(), in.readAllBytes());
            }
        }
        return entries;
    }

    private static ArticlePlanner planner() {
        return new ArticlePlanner(null, null, new StyleCardRegistry());
    }

    private static ObjectNode validPlan(ArticleFormatProfile format) {
        var plan = JSON.createObjectNode().put("category", "technology").put("viral_potential", 8)
            .put("skeleton", "清单指南")
            .put("reader", "正在用桌面和平板交替处理资料的普通用户")
            .put("promise", "判断自己这一批能不能用上桌面同步")
            .put("angle", "不是所有账号同时开放，先看设置页状态而不是版本号")
            .put("hook_fact", Q1)
            .put("stakes", "判断错了会白等，也可能把正常的分批开放当成故障")
            .put("counter", "看不到入口不等于功能没上线，只说明这一批还没有轮到")
            .put("ending_question", "你手里的设备设置页里出现同步状态了吗？");
        plan.putArray("delta").addObject()
            .put("point", "同题报道没讲分批顺序，先看设置页再决定用不用等")
            .put("card", 1);
        int cards = Math.min(format.maxCards(), Math.max(format.minCards(), (format.minBody() + 299) / 300));
        var outline = plan.putArray("outline");
        var evidence = plan.putArray("evidence_cards");
        for (int i = 1; i <= cards; i++) {
            outline.add("推进点" + i + "：本条补齐一个可核对的信息");
            evidence.addObject()
                .put("claim", "桌面同步从12月8日起向Windows用户分批开放")
                .put("quote", Q1);
        }
        var visual = plan.putObject("visual_direction");
        var candidates = visual.putArray("candidates");
        candidates.addObject().put("style_card", "plain-sketch")
            .put("direction", "白底手绘流程示意，把设置页检查顺序画成一条线")
            .put("reason", "本篇是操作顺序类内容，手绘线稿最能讲清先看哪后看哪");
        candidates.addObject().put("style_card", "flat-editorial")
            .put("direction", "扁平色块并排对比桌面与平板两种入口状态")
            .put("reason", "本篇主题是两种设备的开关差异，扁平色块便于并排对照");
        visual.put("selected", "plain-sketch").put("reason", "先看设置页的顺序是全文主线，线稿流程比色块对比更直接");

        var titles = plan.putArray("title_candidates");
        titles.addObject().put("formula", "数字清单").put("text", "12月8日起桌面同步分批开放，三个地区首批可用").put("evidence_quote", Q1);
        titles.addObject().put("formula", "疑问悬念").put("text", "桌面同步开始开放，为什么平板端还要手动打开").put("evidence_quote", Q2);
        titles.addObject().put("formula", "实用指南").put("text", "先开开关再看联网：桌面同步的检查顺序别弄反").put("evidence_quote", Q1);
        titles.addObject().put("formula", "反转结论").put("text", "不是所有账号都能用：桌面同步的三个状态").put("evidence_quote", Q2);
        titles.addObject().put("formula", "对比站队").put("text", "桌面同步和平板同步，差的不是一个开关").put("evidence_quote", Q1);
        titles.addObject().put("formula", "情绪共鸣").put("text", "等不到桌面同步入口的人，先别急着重装程序").put("evidence_quote", Q2);

        var intents = plan.putArray("image_intents");
        int images = format.minImages();
        for (int i = 0; i < images; i++) {
            var intent = intents.addObject().put("section", (i % cards) + 1).put("role", "scene")
                .put("image_role", i == 0 ? "concept" : "scene").put("query", "desktop app")
                .put("caption_hint", "资料图：桌面程序界面");
            if (i == 0) {
                var brief = intent.putObject("illustration_brief");
                brief.put("anchor", "桌面与平板之间同步文件").put("structure_type", "流程")
                    .put("metaphor", "两台设备经中转箭头连接");
                brief.putArray("elements").add("desktop").add("tablet");
                brief.putArray("labels").add("本机").add("云端");
            }
        }
        plan.putObject("cover_brief")
            .put("promise", "判断自己这一批能不能用上桌面同步，再看要不要等下一批")
            .put("visual", "desktop sync settings")
            .put("avoid", "看不到入口不等于功能没上线，不要暗示全部账号");
        return plan;
    }
}
