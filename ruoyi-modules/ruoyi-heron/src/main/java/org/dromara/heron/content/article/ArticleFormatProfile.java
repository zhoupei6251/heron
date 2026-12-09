package org.dromara.heron.content.article;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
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
 * 段数与正文长度。真实传播数据证明某格式更适合账号之前，这些值是编辑假设，不是预测。
 */
public record ArticleFormatProfile(String id, String version, String narrative, List<String> skeletons,
                                   int minParagraphs, int maxParagraphs, int minBody, int maxBody) {

    /** 历史默认格式：没有显式选择时保持原契约。 */
    public static final String DEFAULT_ID = "standard";
    /** 档案集合版本；新增/修改档案时递增，进入阶段缓存指纹。 */
    public static final String VERSION = "article-format/1";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, ArticleFormatProfile> PROFILES = profiles();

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
        if (minParagraphs < 1 || maxParagraphs > 12 || minParagraphs > maxParagraphs) {
            throw new HeronBusinessException(400, "article_format_paragraphs", "文章格式段数区间不合法：" + id);
        }
        if (minBody < 300 || maxBody > 4000 || minBody > maxBody) {
            throw new HeronBusinessException(400, "article_format_body", "文章格式字数区间不合法：" + id);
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
        canonical.put("minParagraphs", minParagraphs);
        canonical.put("maxParagraphs", maxParagraphs);
        canonical.put("minBody", minBody);
        canonical.put("maxBody", maxBody);
        return DigestUtil.sha256Hex(JSON.writeValueAsString(canonical).getBytes(StandardCharsets.UTF_8));
    }

    /** 结构闸区间：质量评分只消费这四个值，其余平台契约保持统一。 */
    ArticleQualityGate.Limits limits() {
        return new ArticleQualityGate.Limits(minParagraphs, maxParagraphs, minBody, maxBody);
    }

    private static Map<String, ArticleFormatProfile> profiles() {
        Map<String, ArticleFormatProfile> map = new LinkedHashMap<>();
        put(map, new ArticleFormatProfile("standard", VERSION,
            "按事件钩子、关键事实、机制或影响、读者后果推进；每段必须新增信息，不做同义反复。",
            List.of("热点解读", "对比拆解", "清单指南", "痛点解法", "反差悬念", "机制解释", "冲突推进", "判断分析"),
            6, 8, 1300, 2200));
        put(map, new ArticleFormatProfile("breaking-news", VERSION,
            "先给事件与已确认事实，再给影响和仍未确认的边界；不铺长背景，不用历史回顾凑段。",
            List.of("热点解读", "反差悬念", "冲突推进", "判断分析"), 5, 7, 1000, 1600));
        put(map, new ArticleFormatProfile("deep-explainer", VERSION,
            "从反常识现象切入，依次讲背景、原因、机制、影响与边界；每一段回答一个新问题。",
            List.of("机制解释", "对比拆解", "热点解读", "判断分析"), 7, 9, 1600, 2200));
        put(map, new ArticleFormatProfile("data-story", VERSION,
            "围绕一组数据反差展开：数字变化、原因解释、受影响的人、可验证结论；不堆无来源形容词。",
            List.of("对比拆解", "反差悬念", "判断分析", "机制解释"), 6, 8, 1200, 2000));
        put(map, new ArticleFormatProfile("industry-analysis", VERSION,
            "沿产业链和利益关系推进：谁受益、谁承压、约束条件、可能走向；判断必须落在证据上。",
            List.of("判断分析", "对比拆解", "机制解释"), 7, 9, 1500, 2200));
        put(map, new ArticleFormatProfile("practical-guide", VERSION,
            "从读者痛点切入，给步骤、案例和注意事项；每一步可执行，不写空泛建议。",
            List.of("清单指南", "痛点解法", "对比拆解"), 6, 8, 1200, 2200));
        put(map, new ArticleFormatProfile("opinion", VERSION,
            "先亮明核心观点，再用证据推进，主动处理反方最强论点，最后给出边界与结论。",
            List.of("判断分析", "冲突推进", "反差悬念"), 6, 8, 1300, 2200));
        put(map, new ArticleFormatProfile("knowledge", VERSION,
            "用问题切入，拆解概念与机制，再落到实际意义；避免术语堆砌。",
            List.of("机制解释", "清单指南"), 6, 8, 1300, 2200));
        return Map.copyOf(map);
    }

    private static void put(Map<String, ArticleFormatProfile> map, ArticleFormatProfile profile) {
        map.put(profile.id(), profile);
    }
}
