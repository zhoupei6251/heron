package org.dromara.heron.content.research.agentscope.toolkit;

import io.agentscope.core.tool.Tool;
import lombok.extern.slf4j.Slf4j;
import io.agentscope.core.tool.ToolParam;
import org.dromara.heron.content.research.agentscope.research.ResearchBudget;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.studio.production.ReferenceCardService.Card;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 单镜创作 Agent 的受控工具面：只读冻结素材与 Profile 纪律，只写当前镜头的 HTML。
 *
 * <p>渲染与检查不在这里：Agent 写完代码由 Java 执行渲染和闸门，
 * 报告通过 next-round 的 goal 回灌，Agent 看不到服务器其它任何文件。
 */
@Slf4j
public class ShotRenderTools {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_TEXT_CHARS = 40_000;
    private static final int MAX_HTML_CHARS = 60_000;
    private static final Pattern BANNED = Pattern.compile(
        "(?i)(fetch\\(|XMLHttpRequest|require\\(|data-composition-src|document\\.write|@import(?!\\s+(?:url\\()?['\"]?tokens\\.css))");
    /** 参考卡 frontmatter 字段行：`key: value`，frontmatter 由 `---` 围栏包裹。 */
    private static final Pattern CARD_FIELD = Pattern.compile("(?m)^([\\w\\u4e00-\\u9fa5]+):\\s*(.+)$");
    /** 围栏代码块：连语言标记一起吃掉，避免留下空的 ``` 残壳。 */
    private static final Pattern FENCED_CODE = Pattern.compile("(?s)```[^\\n]*\\n.*?```");
    /** 裸内联脚本：参考母本里常见 `<script src="cdn…">` 与整段绘制代码。 */
    private static final Pattern INLINE_SCRIPT = Pattern.compile("(?s)<script\\b[^>]*>.*?</script>");
    /** 剥离后原位替换的说明，保留「这里原本有代码」的位置信息。 */
    private static final String CODE_STRIPPED = "[代码已剥离：本卡为手法参照，实现须按 tokens.css 与 GSAP 时间轴重写]";
    private static final int MAX_CARD_CHARS = 16_000;
    /** 弹药库里的说明文件：有标题行但不是参照卡，不进索引。 */
    private static final java.util.Set<String> NON_CARDS = java.util.Set.of("ATTRIBUTION.md", "aesthetic-rules.md",
        "NOTICE.md", "ACKNOWLEDGEMENTS.md", "upstream-README.md");
    /** 本地配方命名空间；精确到该前缀才读 recipes 目录，防止误读任意文件。 */
    private static final String RECIPE_PREFIX = "recipes/";

    private final Path shotDir;
    private final JsonNode dataset;
    private final Map<String, Object> profile;
    private final String profileTokens;
    private final String narrative;
    private final ResearchBudget budget;
    private final String shotId;
    private final Path referenceRoot;
    private final Map<String, Card> databaseShelf;
    private final Map<String, Card> recipes;
    /** 每镜最多精读两张配方卡、两张货架卡：配方卡定风格与动作，货架卡定用法；再多会把迭代与工具预算耗在读卡上。 */
    private static final int CARD_READS = 2;
    /** 货架卡目录前缀（reference-cards/heron-kit/）：单独计数，不与配方卡抢名额。 */
    private static final String KIT_CARD_PREFIX = "heron-kit/";
    private final java.util.concurrent.atomic.AtomicInteger cardRead = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger kitCardRead = new java.util.concurrent.atomic.AtomicInteger();

    /** @return 当前镜头 id，用于会话标识与输出文件名 */
    public String shotId() {
        return shotId;
    }

    /** 不接弹药库的简用装配。 */
    public ShotRenderTools(Path shotDir, JsonNode dataset, Map<String, Object> profile,
                           String profileTokens, String narrative, String shotId, ResearchBudget budget) {
        this(shotDir, dataset, profile, profileTokens, narrative, shotId, budget, null);
    }

    /**
     * @param shotDir             镜头输出目录，只允许写这里
     * @param dataset             本片冻结数据快照，可为 null（无数据片）
     * @param profile             传给模型的 Profile 元信息
     * @param profileTokens       Profile 的 tokens.css 文本
     * @param narrative           镜头任务卡文本
     * @param shotId              镜头 id
     * @param budget              本次镜头创作的预算；null 表示不限
     * @param creativeKnowledgeRoot 弹药库根目录；null 表示未配置，参考卡工具会如实报不可用
     */
    public ShotRenderTools(Path shotDir, JsonNode dataset, Map<String, Object> profile,
                           String profileTokens, String narrative, String shotId, ResearchBudget budget,
                           Path creativeKnowledgeRoot) {
        this(shotDir, dataset, profile, profileTokens, narrative, shotId, budget, creativeKnowledgeRoot, null);
    }

    /** 数据库替代旧 Markdown 货架；仓库自有的可执行配方独立于数据库上架状态。 */
    public ShotRenderTools(Path shotDir, JsonNode dataset, Map<String, Object> profile,
                           String profileTokens, String narrative, String shotId, ResearchBudget budget,
                           Path creativeKnowledgeRoot, Map<String, Card> databaseShelf) {
        this.databaseShelf = databaseShelf;
        this.shotDir = shotDir;
        this.dataset = dataset;
        this.profile = profile;
        this.profileTokens = profileTokens;
        this.narrative = narrative;
        this.shotId = shotId;
        this.budget = budget;
        // 弹药库：reference-cards 下的镜头配方/风格配方/官方组件，参照资产不是可渲染模板
        this.referenceRoot = creativeKnowledgeRoot == null ? null
            : creativeKnowledgeRoot.resolve("reference-cards").toAbsolutePath().normalize();
        this.recipes = loadRecipes(creativeKnowledgeRoot);
    }

    /**
     * @return 镜头任务卡：shotId、narrative、profile、tokensCss，以及 datasetAvailable
     */
    @Tool(name = "read_shot_brief", description = "读取当前镜头的任务卡：画面目的、旁白、时长、镜头语言与 Profile 视觉纪律", readOnly = true)
    public Map<String, Object> readShotBrief() {
        acquire();
        return Map.of("shotId", shotId, "narrative", narrative, "profile", profile,
            "tokensCss", profileTokens, "datasetAvailable", dataset != null);
    }

    /**
     * @return 冻结数据快照 JSON；本片没有快照时返回一句「不要呈现图表或数值」的说明
     */
    @Tool(name = "read_dataset", description = "读取本片冻结数据快照（图表与数字的唯一真值，禁止自编数字）", readOnly = true)
    public String readDataset() {
        acquire();
        if (dataset == null) {
            return "本片没有数据快照，不要在画面上呈现图表或数值";
        }
        return JSON.writeValueAsString(dataset);
    }

    /**
     * 写入当前镜头的 HTML；写前做静态校验，不通过直接拒绝。
     *
     * @param html 完整 HTML 文档；必须含 data-composition-id、tokens.css 与 vendor/gsap.min.js，
     *             可选外链 vendor/heron-kit.js（货架，用法见 reference-cards/heron-kit）；
     *             长度 200 到 60000 字符，且不得出现网络请求、import、require、子组合等被禁语法
     * @return {@code written} 文件名与 {@code chars} 字符数
     * @throws HeronBusinessException 校验不通过时抛 400，写入失败时抛 503
     */
    @Tool(name = "write_shot_html", description = "写入当前镜头的 HTML 代码（完整文档；只允许引用本地 tokens.css、vendor/gsap.min.js 与可选的货架 vendor/heron-kit.js）")
    public Map<String, Object> writeShotHtml(
        @ToolParam(name = "html", description = "完整 HTML；呈现业务数值时以本镜证据和冻结数据为准，画布与时间参数用任务卡", required = true) String html) {
        acquire();
        String lower = html == null ? "" : html.toLowerCase(java.util.Locale.ROOT);
        if (html == null || html.length() < 200 || html.length() > MAX_HTML_CHARS
            || !lower.contains("<html") || !lower.contains("<body")
            || !html.contains("data-composition-id") || BANNED.matcher(html).find()
            || !html.contains("vendor/gsap.min.js") || !html.contains("tokens.css")) {
            // 拒绝原因回灌给 Agent：只说「不合法」它下一轮会盲改，说清缺哪一项才能一次修对。
            String reason = html == null ? "HTML 为空"
                : html.length() < 200 || html.length() > MAX_HTML_CHARS ? "HTML 长度越界"
                : !lower.contains("<html") || !lower.contains("<body") ? "缺少完整 HTML 文档外壳（html/body）"
                : !html.contains("data-composition-id") ? "缺少 data-composition-id"
                : !html.contains("tokens.css") ? "缺少 tokens.css 引用"
                : !html.contains("vendor/gsap.min.js") ? "缺少 vendor/gsap.min.js 引用"
                : "含被禁语法（网络请求、require、子组合或外部 @import）";
            log.warn("镜头 HTML 被拒 shot={}：{}", shotId, reason);
            throw new HeronBusinessException(400, "shot_html_invalid", "镜头 HTML 被拒：" + reason);
        }
        try {
            Path file = shotDir.resolve(shotId + ".html");
            Files.writeString(file, html, StandardCharsets.UTF_8);
            return Map.of("written", file.getFileName().toString(), "chars", html.length());
        } catch (IOException e) {
            throw new HeronBusinessException(503, "shot_write_failed", "镜头 HTML 写入失败", e);
        }
    }

    /**
     * @return 上一轮返工笔记；没有记录时提示这是第一轮，记录不可读时提示从头创作，
     *         有记录但 notes 为空时返回整份 JSON 文本；不抛异常
     */
    @Tool(name = "read_rework_notes", description = "读取上一轮渲染与检查失败的具体报告，返工前必读", readOnly = true)
    public List<String> readReworkNotes() {
        acquire();
        Path notes = shotDir.resolve(shotId + ".rework.json");
        if (!Files.isRegularFile(notes)) {
            return List.of("没有返工记录，这是第一轮创作");
        }
        try {
            JsonNode node = JSON.readTree(Files.readString(notes, StandardCharsets.UTF_8));
            List<String> out = new java.util.ArrayList<>();
            for (JsonNode item : node.path("notes")) {
                out.add(item.asString(""));
            }
            return out.isEmpty() ? List.of(node.toString()) : List.copyOf(out);
        } catch (IOException | RuntimeException e) {
            return List.of("返工记录不可读，按检查失败从头创作");
        }
    }

    /**
     * 弹药库索引：当前任务的数据库货架，或本地文件验收装配。两者沿用同一套摘要格式。
     *
     * @return {@code count} 与按类别分组的 {@code cards}，每张卡带 id 与一句话摘要；
     *         弹药库未配置时返回 count=0 与提示
     */
    @Tool(name = "list_reference_cards", description = "列出弹药库参考卡索引：镜头配方（camera/effects/opening 等类别）与画派风格、解说语法，每张带一句话摘要。先查此表再选要精读的卡", readOnly = true)
    public Map<String, Object> listReferenceCards() {
        acquire();
        Map<String, List<Map<String, String>>> cards = new java.util.TreeMap<>();
        if (!recipes.isEmpty()) {
            cards.put("recipes", recipes.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry -> Map.of("id", entry.getKey(), "一句话", entry.getValue().title())).toList());
        }
        if (databaseShelf != null) {
            databaseShelf.entrySet().stream().filter(entry -> !entry.getKey().startsWith(RECIPE_PREFIX))
                .sorted(Map.Entry.comparingByKey()).forEach(entry -> {
                    String id = entry.getKey();
                    Card card = entry.getValue();
                    var parsed = cardSummary(id, card.body());
                    var summary = parsed == null ? Map.of("id", id, "一句话", card.title()) : parsed;
                    String group = id.substring(0, id.lastIndexOf('/'));
                    cards.computeIfAbsent(group, key -> new java.util.ArrayList<>()).add(summary);
                });
        } else if (referenceRoot != null && Files.isDirectory(referenceRoot)) {
            addLegacyCards(cards);
        } else if (recipes.isEmpty()) {
            return Map.of("count", 0, "cards", Map.of(), "note", "弹药库未配置，直接按任务卡创作");
        }
        int count = cards.values().stream().mapToInt(List::size).sum();
        return Map.of("count", count, "cards", cards);
    }

    /** 合并本地 Markdown 装配；recipes 命名空间专供目录式配方。 */
    private void addLegacyCards(Map<String, List<Map<String, String>>> cards) {
        try (var walk = Files.walk(referenceRoot, 3)) {
            for (Path file : walk.filter(Files::isRegularFile)
                .filter(path -> path.getFileName().toString().endsWith(".md")).sorted().toList()) {
                Path relative = referenceRoot.relativize(file);
                // 卡必须是 <集>/<卡>.md 两级以上且不在说明文件黑名单里；LICENSE/ATTRIBUTION/审美准则不是参照卡
                if (relative.getNameCount() < 2 || relative.getName(0).toString().equals("recipes")
                    || NON_CARDS.contains(file.getFileName().toString())) {
                    continue;
                }
                Map<String, String> summary = cardSummary(file, relative);
                if (summary == null) {
                    continue;
                }
                String group = relative.getParent().toString().replace('\\', '/');
                cards.computeIfAbsent(group, key -> new java.util.ArrayList<>()).add(summary);
            }
        } catch (IOException e) {
            throw new HeronBusinessException(503, "reference_cards_unavailable", "弹药库参考卡无法扫描", e);
        }
    }

    /**
     * 精读一张参考卡或本地可执行配方。
     *
     * @param cardId 必须来自 list_reference_cards，形如 camera/crash-zoom-punch 或 recipes/number-counter
     * @return 卡片文本，超过 16000 字符截断
     */
    @Tool(name = "read_reference_card", description = "精读一张参考卡全文（意图、动作阶段、参数表、已知坑）。cardId 必须来自 list_reference_cards", readOnly = true)
    public String readReferenceCard(
        @ToolParam(name = "cardId", description = "list_reference_cards 返回的 id（如 camera/crash-zoom-punch）", required = true) String cardId) {
        validateCardId(cardId);
        Path file = null;
        Card card = recipes.get(cardId);
        if (card == null) {
            if (databaseShelf == null && !cardId.startsWith(RECIPE_PREFIX)) {
                file = resolveCard(cardId);
            } else {
                card = cardId.startsWith(RECIPE_PREFIX) ? null : databaseShelf.get(cardId);
                if (card == null) {
                    throw new HeronBusinessException(404, "reference_card_missing", "参考卡不存在或未上架：" + cardId);
                }
            }
        }
        boolean kitCard = cardId.startsWith(KIT_CARD_PREFIX);
        // 名额检查在 acquire 之前：被拒的读取不占工具预算。否则读卡越多越早耗尽预算，真正的 write_shot_html 反被拒（第 9 轮 math 的死法）。
        var reads = kitCard ? kitCardRead : cardRead;
        if (reads.incrementAndGet() > CARD_READS) {
            log.info("镜头读卡超额 shot={} card={} kit={}", shotId, cardId, kitCard);
            return "本镜已精读两张" + (kitCard ? "货架卡" : "参考卡") + "；请直接 write_shot_html 交付完整 HTML，不要再读卡。";
        }
        acquire();
        log.info("镜头读卡 shot={} card={} kit={}", shotId, cardId, kitCard);
        try {
            String text = card == null ? Files.readString(file, StandardCharsets.UTF_8) : card.body();
            text = withoutCopyableCode(text);
            return text.length() <= MAX_CARD_CHARS ? text : text.substring(0, MAX_CARD_CHARS) + "\n…[已截断]";
        } catch (IOException e) {
            throw new HeronBusinessException(503, "reference_card_unreadable", "参考卡无法读取：" + cardId, e);
        }
    }

    /**
     * 只给手法，不给能直接抄的代码。
     *
     * <p>{@code portability=reference-only} 的卡（rAF / Three.js / 外部 seek 契约）代码抄进 composition
     * 会被确定性检查直接判错；读回时剥掉围栏代码块与内联脚本，保留意图、参数表与已知坑——
     * 一张卡真正值钱的是那几行坑，不是那段跑不动的实现。
     */
    private static String withoutCopyableCode(String text) {
        if (!"reference-only".equals(cardField(text, "portability"))) {
            return text;
        }
        String stripped = FENCED_CODE.matcher(text).replaceAll(CODE_STRIPPED);
        return INLINE_SCRIPT.matcher(stripped).replaceAll(CODE_STRIPPED);
    }

    /** frontmatter 的单个字段；不是 frontmatter 结构或字段缺失时返回 null。 */
    private static String cardField(String text, String key) {
        String[] parts = text.split("---", 3);
        if (parts.length < 3 || !parts[0].isBlank()) {
            return null;
        }
        java.util.regex.Matcher matcher = CARD_FIELD.matcher(parts[1]);
        while (matcher.find()) {
            if (matcher.group(1).equals(key)) {
                return matcher.group(2).trim().replaceAll("^[\"']|[\"']$", "");
            }
        }
        return null;
    }

    /**
     * 导演选卡用的候选清单：id 与一句话摘要。
     *
     * <p>只发 id 时导演没法判断哪张和题材有关，192 张卡等于没有；摘要来自卡片 frontmatter，
     * 与 {@code list_reference_cards} 同一份真源，不额外维护清单。
     *
     * @param creativeKnowledgeRoot 弹药库根目录，可为 null
     * @return 候选卡；弹药库未配置时返回空列表
     */
    public static List<org.dromara.heron.domain.CreativeContracts.RecipeCard> candidates(Path creativeKnowledgeRoot) {
        return candidates(creativeKnowledgeRoot, null);
    }

    /** 即使生产使用数据库货架，也从同一根目录读取仓库自有配方。 */
    public static List<org.dromara.heron.domain.CreativeContracts.RecipeCard> candidates(
            Path creativeKnowledgeRoot, Map<String, Card> shelf) {
        return new ShotRenderTools(null, null, Map.of(), "", "", "", null, creativeKnowledgeRoot, shelf).recipeCandidates();
    }

    /** 只配置数据库、不配置仓库自有配方时的候选。 */
    public static List<org.dromara.heron.domain.CreativeContracts.RecipeCard> databaseCandidates(Map<String, Card> shelf) {
        return candidates(null, shelf);
    }

    private List<org.dromara.heron.domain.CreativeContracts.RecipeCard> recipeCandidates() {
        var index = JSON.valueToTree(listReferenceCards());
        List<org.dromara.heron.domain.CreativeContracts.RecipeCard> cards = new java.util.ArrayList<>();
        for (JsonNode group : index.path("cards")) {
            for (JsonNode card : group) {
                cards.add(new org.dromara.heron.domain.CreativeContracts.RecipeCard(
                    card.path("id").asString(), card.path("一句话").asString("")));
            }
        }
        return List.copyOf(cards);
    }

    /** 仓库配方按目录装配为卡；只通过受控工具交付文本，不从工具执行目录内的代码。 */
    private static Map<String, Card> loadRecipes(Path root) {
        if (root == null || !Files.exists(root.resolve("recipes"))) {
            return Map.of();
        }
        Path directory = root.resolve("recipes").toAbsolutePath().normalize();
        Map<String, Card> cards = new LinkedHashMap<>();
        try (var files = Files.list(directory)) {
            Path realDirectory = directory.toRealPath();
            if (!realDirectory.startsWith(root.toRealPath())) {
                throw new IOException("recipes 目录越界");
            }
            for (Path pack : files.filter(Files::isDirectory).sorted().toList()) {
                String name = pack.getFileName().toString();
                if (!name.matches("[a-z][a-z0-9-]{0,79}") || !pack.toRealPath().startsWith(realDirectory)) {
                    throw new IOException("配方目录非法：" + name);
                }
                String metadata = recipeText(realDirectory, pack.resolve("recipe.json"));
                JsonNode meta = JSON.readTree(metadata);
                String summary = meta.path("summary").asString("");
                if (!name.equals(meta.path("recipeId").asString()) || summary.isBlank()
                    || meta.path("version").asInt(0) < 1 || !"hyperframes".equals(meta.path("runtime").asString())
                    || !meta.path("deterministic").asBoolean(false)) {
                    throw new IOException("配方 recipe.json 非法：" + name);
                }
                String body = "```json\n" + metadata.strip() + "\n```\n\n"
                    + recipeText(realDirectory, pack.resolve("NOTES.md")).strip() + "\n\n```html\n"
                    + recipeText(realDirectory, pack.resolve("index.html")).strip() + "\n```";
                if (body.length() > MAX_CARD_CHARS) {
                    throw new IOException("配方超出读卡上限：" + name);
                }
                cards.put(RECIPE_PREFIX + name, new Card(summary, body));
            }
        } catch (IOException | RuntimeException e) {
            log.warn("可执行配方装载失败 path={}", directory, e);
            throw new HeronBusinessException(503, "reference_cards_unavailable", "可执行配方无法装载：" + e.getMessage(), e);
        }
        return Map.copyOf(cards);
    }

    private static String recipeText(Path root, Path path) throws IOException {
        Path realPath = path.toRealPath();
        if (!realPath.startsWith(root) || !Files.isRegularFile(realPath) || Files.size(realPath) > MAX_CARD_CHARS * 4L) {
            throw new IOException("配方文件越界或超限：" + path.getFileName());
        }
        return Files.readString(realPath, StandardCharsets.UTF_8);
    }

    /** 卡片路径只允许库内一~三级目录，拒绝越界引用。 */
    private Path resolveCard(String cardId) {
        if (referenceRoot == null) {
            throw new HeronBusinessException(400, "reference_card_invalid", "弹药库未配置");
        }
        validateCardId(cardId);
        Path file = referenceRoot.resolve(cardId + ".md").toAbsolutePath().normalize();
        if (!file.startsWith(referenceRoot) || !Files.isRegularFile(file)) {
            throw new HeronBusinessException(404, "reference_card_missing", "参考卡不存在：" + cardId);
        }
        return file;
    }

    private static void validateCardId(String cardId) {
        if (cardId == null || !cardId.matches("[\\w\\u4e00-\\u9fa5-]{1,80}(/[\\w\\u4e00-\\u9fa5-]{1,80}){1,2}")) {
            throw new HeronBusinessException(400, "reference_card_invalid", "参考卡 id 不合法：" + cardId);
        }
    }

    private Map<String, String> cardSummary(Path file, Path relative) {
        String id = relative.toString().replace('\\', '/').replaceFirst("\\.md$", "");
        try {
            return cardSummary(id, Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }

    /** 两种既有卡格式沿用同一口径：frontmatter 或首行标题。 */
    private static Map<String, String> cardSummary(String id, String text) {
        Map<String, String> summary = new LinkedHashMap<>();
        summary.put("id", id);
        String[] parts = text.split("---", 3);
        if (parts.length >= 3 && parts[0].isBlank()) {
            Map<String, String> fields = new LinkedHashMap<>();
            java.util.regex.Matcher matcher = CARD_FIELD.matcher(parts[1]);
            while (matcher.find()) {
                fields.putIfAbsent(matcher.group(1), matcher.group(2).trim());
            }
            if (!fields.containsKey("一句话")) {
                return null;
            }
            fields.forEach((key, value) -> {
                if (List.of("一句话", "适用", "时长", "能量", "runtime", "portability").contains(key)) {
                    summary.put(key, value);
                }
            });
            return summary;
        }
        String firstLine = text.lines().findFirst().orElse("");
        if (firstLine.startsWith("# ") && firstLine.length() > 3) {
            summary.put("一句话", firstLine.substring(2).strip().replaceFirst("^\\S+\\s*·\\s*", ""));
            return summary;
        }
        return null;
    }

    /** 预算到点让本次调用失败，模型会转去输出当前最佳版本。 */
    private void acquire() {
        if (budget == null) {
            return;
        }
        String rejection = budget.tryAcquireTool();
        if (rejection != null) {
            throw new HeronBusinessException(429, rejection, "镜头创作预算已用尽，请输出当前最佳版本");
        }
    }
}
