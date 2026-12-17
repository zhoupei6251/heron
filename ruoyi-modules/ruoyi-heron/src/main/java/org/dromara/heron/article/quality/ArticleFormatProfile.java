package org.dromara.heron.article.quality;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 文章格式档案：决定这篇稿子用什么叙事结构写，而不是所有题材都套同一个模板。
 *
 * <p>档案只约束创作契约，不替代账号画像：画像回答“给谁看、用什么语气”，格式回答
 * “这篇按什么结构推进”。Run 创建时按 id 冻结，后续阶段只按冻结值执行；
 * 默认档案 {@link #DEFAULT_ID} 与历史契约完全一致，未显式选择时行为不变。
 *
 * <p>标题、段长、首段和配图节奏是平台契约，由所有档案共用；档案只调整叙事、骨架白名单、
 * 段数与正文长度。质量闸门策略（权重、通过线、AI 腔上限）随档案冻结：不同叙事承诺的
 * 稿子不能被别的格式的风格标准扣分。
 *
 * <p>档案、闸门策略与选题形态选择规则都来自 {@code prompt/article/article-formats.json}；
 * 改档案即改资源，版本与哈希随文件变化，不需要改 Java。
 */
public record ArticleFormatProfile(String id, String version, String narrative, List<String> skeletons,
                                   int minCards, int maxCards,
                                   int minParagraphs, int maxParagraphs, int minBody, int maxBody,
                                   int minImages, int maxImages, GatePolicy gate) {

    /** 历史默认格式：没有显式选择时保持原契约。 */
    public static final String DEFAULT_ID = "standard";

    /**
     * 质量闸门策略：编辑分权重合计必须为 100，通过线与 AI 腔上限按格式冻结。
     *
     * <p>{@code earlyStake} 是确定性结构闸里“前两段须出现具体的人”的权重；知识解释类
     * 档案不承诺人物出场，置 0 而不是把别的格式的风格要求强加给它。
     *
     * <p>{@code minNumbers} 是正文数字/比例的达标线：低于它结构分扣分并进入修复提示。数据稿没有数字
     * 等于没写；知识解释、实操指南的价值在机制与步骤，置 0 时数字只是加分项，不再逼模型凑数字。
     */
    public record GatePolicy(int threshold, int maxAiSmell, int hook, int clarity, int specificity,
                             int insight, int informationGain, int emotional, int readability, int platform,
                             int earlyStake, int minNumbers) {
        public GatePolicy {
            int sum = hook + clarity + specificity + insight + informationGain + emotional + readability + platform;
            if (sum != 100) throw new IllegalArgumentException("编辑分权重必须合计 100：" + sum);
            if (threshold < 0 || threshold > 100) throw new IllegalArgumentException("通过线不合法：" + threshold);
            if (maxAiSmell < 0 || earlyStake < 0 || minNumbers < 0) {
                throw new IllegalArgumentException("闸门策略权重不能为负");
            }
        }

        /** 默认策略：七维之外单独度量「信息增量」，避免合规稿拿高分却什么都没多讲。 */
        public static GatePolicy standard() {
            return new GatePolicy(78, 3, 16, 10, 16, 14, 14, 10, 12, 8, 6, 2);
        }
    }

    /**
     * 选题形态选择规则：按优先级做来源类型、关键词与分类的确定性匹配，不让模型临时选结构。
     *
     * <p>{@code sourceTypes} 是证据形态（数据集/趋势/知识包）：证据长什么样，文章就该按什么结构写，
     * 所以它先于标题关键词匹配；新闻不进这张表，仍按标题与分类选。
     */
    public record SelectionRule(String id, int priority, List<String> sourceTypes, List<String> keywords,
                                List<String> categories) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode DEFINITION = readDefinition();
    /** 档案集合版本；来自资源文件，改动即变，进入冻结与阶段缓存指纹。 */
    public static final String VERSION = DEFINITION.path("version").asString("article-format/0");
    private static final Map<String, ArticleFormatProfile> PROFILES = profiles();
    private static final List<SelectionRule> SELECTION = selectionRules(DEFINITION);

    public ArticleFormatProfile {
        if (id == null || !id.matches("[a-z][a-z0-9-]{0,31}")) {
            throw new HeronBusinessException(400, "article_format_id", "文章格式标识不合法");
        }
        if (narrative == null || narrative.isBlank()) {
            throw new HeronBusinessException(400, "article_format_narrative", "文章格式缺少叙事说明：" + id);
        }
        if (skeletons == null || skeletons.isEmpty()) {
            throw new HeronBusinessException(400, "article_format_skeletons", "文章格式缺少结构骨架：" + id);
        }
        if (minCards < 1 || maxCards > 12 || minCards > maxCards) {
            throw new HeronBusinessException(400, "article_format_cards", "文章格式证据卡区间不合法：" + id);
        }
        if (minParagraphs < 1 || maxParagraphs > 40 || minParagraphs > maxParagraphs) {
            throw new HeronBusinessException(400, "article_format_paragraphs", "文章格式段数区间不合法：" + id);
        }
        // 每张证据卡至少展开一段；否则冻结卡数多于段数，写稿无法逐段备证据。
        if (minParagraphs < minCards) {
            throw new HeronBusinessException(400, "article_format_paragraphs",
                "文章格式最少段数应不小于卡片数：" + id);
        }
        if (minBody < 300 || maxBody > 4000 || minBody > maxBody) {
            throw new HeronBusinessException(400, "article_format_body", "文章格式字数区间不合法：" + id);
        }
        // 配图数量按题材定：短讯三张够用，长解释稿要更多；上限仍是平台的 8 张，且不多于段数上限。
        if (minImages < 2 || maxImages > 8 || minImages > maxImages || maxImages > maxParagraphs) {
            throw new HeronBusinessException(400, "article_format_images", "文章格式配图区间不合法：" + id);
        }
        skeletons = List.copyOf(skeletons);
    }

    /** 空值回到默认档案；未知 id 明确拒绝，不静默退回默认。 */
    public static ArticleFormatProfile resolve(String id) {
        if (id == null || id.isBlank()) return standard();
        ArticleFormatProfile profile = PROFILES.get(id.strip().toLowerCase(Locale.ROOT));
        if (profile == null) {
            throw new HeronBusinessException(400, "article_format_unknown",
                "未知文章格式：" + id + "；可选 " + String.join("/", PROFILES.keySet()));
        }
        return profile;
    }

    public static ArticleFormatProfile standard() {
        return PROFILES.get(DEFAULT_ID);
    }

    public static List<String> ids() {
        return List.copyOf(PROFILES.keySet());
    }

    /** 档案 id 是否已登记；题材策略推荐格式时用来过滤不存在的档案。 */
    public static boolean isKnown(String id) {
        return id != null && PROFILES.containsKey(id.strip().toLowerCase(Locale.ROOT));
    }

    /** 选择规则按优先级排序；关键词先于分类匹配。 */
    public static List<SelectionRule> selectionRules() {
        return SELECTION;
    }

    public boolean isDefault() {
        return DEFAULT_ID.equals(id);
    }

    /** 规范化内容哈希：字段顺序固定，不含时间等易变值；同档案同哈希。 */
    public String contentHash() {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("id", id);
        canonical.put("version", version);
        canonical.put("narrative", narrative);
        canonical.put("skeletons", skeletons);
        canonical.put("minCards", minCards);
        canonical.put("maxCards", maxCards);
        canonical.put("minParagraphs", minParagraphs);
        canonical.put("maxParagraphs", maxParagraphs);
        canonical.put("minBody", minBody);
        canonical.put("maxBody", maxBody);
        canonical.put("minImages", minImages);
        canonical.put("maxImages", maxImages);
        canonical.put("gate", List.of(gate.threshold(), gate.maxAiSmell(), gate.hook(), gate.clarity(),
            gate.specificity(), gate.insight(), gate.informationGain(), gate.emotional(), gate.readability(),
            gate.platform(), gate.earlyStake(), gate.minNumbers()));
        return DigestUtil.sha256Hex(JSON.writeValueAsString(canonical).getBytes(StandardCharsets.UTF_8));
    }

    /** 结构闸区间：段数、篇幅与配图数量随格式冻结，其余平台契约保持统一。 */
    public ArticleQualityGate.Limits limits() {
        return new ArticleQualityGate.Limits(minParagraphs, maxParagraphs, minBody, maxBody, minImages, maxImages);
    }

    /**
     * 按策划定下的正文目标收窄篇幅区间：目标上下浮动 20%，并落在格式允许区间内。
     *
     * <p>素材只够一千字的题，不该为了格式下限注水到两千二；目标由策划按证据卡数给出，
     * 写稿与质量闸都按这条浮动带判，而不是按格式的两端。
     *
     * @param bodyTarget 策划给出的正文目标字数；0 或越界时退回格式区间
     */
    public ArticleQualityGate.Limits limitsFor(int bodyTarget) {
        if (bodyTarget <= 0) return limits();
        int low = Math.max(minBody, (int) Math.round(bodyTarget * 0.8));
        int high = Math.min(maxBody, (int) Math.round(bodyTarget * 1.2));
        if (low > high) return limits();
        return new ArticleQualityGate.Limits(minParagraphs, maxParagraphs, low, high, minImages, maxImages);
    }

    /**
     * 段数与篇幅都按素材收窄：每张证据卡展开一到两段，段数区间取 {@code [卡数, 卡数×2]}，
     * 再夹进档案上限。档案里写死的段数下限只是没有卡数时的兜底——卡少却要求更多段，
     * 只会逼写稿把同一张卡连着复述，审稿随即判重复，修复链又没有删段的路径。
     *
     * @param bodyTarget 策划给出的正文目标字数；0 或越界时退回格式区间
     * @param cards      冻结证据卡数量；0 表示未知，按档案区间
     */
    public ArticleQualityGate.Limits limitsFor(int bodyTarget, int cards) {
        ArticleQualityGate.Limits base = limitsFor(bodyTarget);
        if (cards <= 0) return base;
        // 下限跟卡走（每卡至少一段），上限仍取档案上限：卡少不等于篇幅必须短。
        // 一张卡可以展开多段，前提是每段有本卡支持的新信息；见写稿契约的同一条口径。
        // 不能把上限也压成 cards×2：标准格式 6 张卡、下限 18 段，两者会互相矛盾。
        int low = Math.min(minParagraphs, cards);
        int high = maxParagraphs;
        if (low > high) low = high;
        return new ArticleQualityGate.Limits(low, high, base.minBody(), base.maxBody(), minImages, maxImages);
    }

    private static JsonNode readDefinition() {
        try (InputStream stream = ArticleFormatProfile.class
            .getResourceAsStream("/prompt/article/article-formats.json")) {
            if (stream == null) throw new IllegalStateException("缺少文章格式定义 prompt/article/article-formats.json");
            return JSON.readTree(stream);
        } catch (IOException e) {
            throw new IllegalStateException("文章格式定义不可读", e);
        }
    }

    private static Map<String, ArticleFormatProfile> profiles() {
        Map<String, ArticleFormatProfile> map = new LinkedHashMap<>();
        for (JsonNode node : DEFINITION.path("profiles")) {
            JsonNode gate = node.path("gate");
            ArticleFormatProfile profile = new ArticleFormatProfile(
                node.path("id").asString(), VERSION, node.path("narrative").asString(),
                texts(node.path("skeletons")),
                node.path("minCards").asInt(), node.path("maxCards").asInt(),
                node.path("minParagraphs").asInt(), node.path("maxParagraphs").asInt(),
                node.path("minBody").asInt(), node.path("maxBody").asInt(),
                node.path("minImages").asInt(), node.path("maxImages").asInt(),
                new GatePolicy(gate.path("threshold").asInt(), gate.path("maxAiSmell").asInt(),
                    gate.path("hook").asInt(), gate.path("clarity").asInt(), gate.path("specificity").asInt(),
                    gate.path("insight").asInt(), gate.path("informationGain").asInt(),
                    gate.path("emotional").asInt(), gate.path("readability").asInt(),
                    gate.path("platform").asInt(), gate.path("earlyStake").asInt(),
                    required(node, "minNumbers", node.path("id").asString())));
            if (map.put(profile.id(), profile) != null) {
                throw new IllegalStateException("文章格式定义重复：" + profile.id());
            }
        }
        if (map.isEmpty()) throw new IllegalStateException("文章格式定义为空");
        if (!map.containsKey(DEFAULT_ID)) throw new IllegalStateException("文章格式定义缺少默认档案：" + DEFAULT_ID);
        return Map.copyOf(map);
    }

    /** 0 是合法取值（不设数字下限），所以缺字段必须显式报错，不能让 asInt() 静默给 0。 */
    private static int required(JsonNode node, String field, String profile) {
        if (!node.path(field).isIntegralNumber()) {
            throw new IllegalStateException("文章格式 " + profile + " 缺少整数字段 " + field);
        }
        return node.path(field).asInt();
    }

    private static List<SelectionRule> selectionRules(JsonNode definition) {
        List<SelectionRule> rules = new ArrayList<>();
        for (JsonNode node : definition.path("profiles")) {
            JsonNode select = node.path("select");
            if (select.isMissingNode()) continue;
            rules.add(new SelectionRule(node.path("id").asString(), select.path("priority").asInt(99),
                texts(select.path("sourceTypes")), texts(select.path("keywords")), texts(select.path("categories"))));
        }
        rules.sort(Comparator.comparingInt(SelectionRule::priority));
        return List.copyOf(rules);
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        if (array.isArray()) {
            for (JsonNode item : array) {
                String value = item.asString("").strip();
                if (!value.isEmpty()) values.add(value);
            }
        }
        return List.copyOf(values);
    }
}
