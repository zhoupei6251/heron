package org.dromara.heron.article.pipeline;

import cn.hutool.crypto.digest.DigestUtil;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.strategy.ArticleTopicStrategy;
import org.dromara.heron.article.workbench.ArticleVoiceService;
import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.kernel.illustration.StyleCard;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.dromara.heron.kernel.visual.VisualThemes;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.LEAD_MAX;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.MAX_PARAGRAPH;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.MIN_PARAGRAPH;
import static org.dromara.heron.article.pipeline.ArticleModelCall.JSON;
import lombok.extern.slf4j.Slf4j;

/**
 * 自动文稿线的提示词资源、审稿 rubric、提示词拼装与版本指纹。
 *
 * <p>资源在类初始化时读入，缺文件启动即失败；指纹进阶段缓存键，提示词改动自动失效。
 * 账号画像与文章格式只约束表达和结构，不新增事实，也不放宽事实与证据边界。</p>
 */
@Slf4j(topic = "org.dromara.heron.article.pipeline.ArticleAutoContent")
final class ArticlePrompts {

    static final String PROFILE_SYSTEM = resource("/prompt/article/account-profile.md");
    static final String PLAN_SYSTEM = PROFILE_SYSTEM + "\n\n---\n\n" + resource("/prompt/article/plan.md");
    static final String PLAN_REPAIR_SYSTEM = resource("/prompt/article/plan-repair.md");
    static final String DRAFT_SYSTEM = PROFILE_SYSTEM + "\n\n---\n\n"
        + resource("/prompt/article/writing-style.md")
        + "\n\n---\n\n" + resource("/prompt/article/draft-contract.md");
    /** 复用冻结证据与已冻结初稿的最小修订提示词：合并复述段、拆长句、补段落职责，不重新策划。 */
    static final String DRAFT_REVISION_SYSTEM = PROFILE_SYSTEM + "\n\n---\n\n"
        + resource("/prompt/article/writing-style.md")
        + "\n\n---\n\n" + resource("/prompt/article/draft-revision.md");
    static final String REVIEW_CORE = resource("/prompt/article/editorial-review-core.md");
    static final String LOCAL_REVIEW_ADDENDUM =
        resource("/prompt/article/local-review-addendum.md");
    /** 每格式自己的编辑 rubric；与格式档案一一对应，缺文件时启动即失败而不是静默套通用标准。 */
    static final Map<String, String> REVIEW_RUBRICS = rubrics();
    static final String LOCAL_EDITORIAL_REPAIR_SYSTEM =
        resource("/prompt/article/local-editorial-repair.md");
    static final String LOCAL_NUMBER_REPAIR_SYSTEM =
        resource("/prompt/article/local-number-repair.md");
    static final String REPAIR_SYSTEM = resource("/prompt/article/article-repair.md");
    /** 事实判负后的修复规划与证据定点修复：先诊断定策略，再按计划改授权段落。 */
    static final String FACT_REPAIR_PLAN_SYSTEM = resource("/prompt/article/fact-repair-plan.md");
    static final String FACT_EVIDENCE_REPAIR_SYSTEM = resource("/prompt/article/fact-evidence-repair.md");
    static final String RESEARCH_BRIEF_SYSTEM = resource("/prompt/article/research-brief.md");

    static String voiceAware(String system, String account, ArticleVoiceService voiceProfiles) {
        if (voiceProfiles == null || account == null || account.isBlank()) return system;
        try {
            String voice = voiceProfiles.promptFor(account);
            if (voice == null || voice.isBlank()) return system;
            return system + "\n\n---\n\n## 账号文风（只改表达，不新增事实）\n\n" + voice;
        } catch (RuntimeException e) {
            log.warn("图文文风读取失败，沿用默认提示词 account={} reason={}", account, e.getClass().getSimpleName());
            return system;
        }
    }

    static String planInput(String title, String modelSource, String researchBrief,
                             AccountProfileSnapshot profile, ArticleFormatProfile format) {
        return planInput(title, modelSource, researchBrief, null, profile, format, null, List.of(), Map.of());
    }

    /** 人工「一句话意图」随策划输入下发：只影响角度与承诺，不替代语料。 */
    static String planInput(String title, String modelSource, String researchBrief, String intent,
                             AccountProfileSnapshot profile, ArticleFormatProfile format) {
        return planInput(title, modelSource, researchBrief, intent, profile, format, null, List.of(), Map.of());
    }

    /** 带题材策略的策划输入：把编辑目标、叙事、证据/配图要求和禁区一起交给模型。 */
    static String planInput(String title, String modelSource, String researchBrief, String intent,
                             AccountProfileSnapshot profile, ArticleFormatProfile format,
                             ArticleTopicStrategy topicStrategy) {
        return planInput(title, modelSource, researchBrief, intent, profile, format, topicStrategy,
            List.of(), Map.of());
    }

    /** 完整策划输入：附可用风格卡清单与近期已用方向统计，供 visual_direction 候选与选定。 */
    static String planInput(String title, String modelSource, String researchBrief, String intent,
                             AccountProfileSnapshot profile, ArticleFormatProfile format,
                             ArticleTopicStrategy topicStrategy, List<StyleCard> styleCards,
                             Map<String, Integer> recentVisualDirections) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("topic", title);
        input.put("body", modelSource);
        if (researchBrief != null && !researchBrief.isBlank()) {
            input.put("research_brief", researchBrief);
        }
        if (StringUtils.isNotBlank(intent)) {
            input.put("intent", intent.strip());
        }
        if (profile != null) {
            if (StringUtils.isNotBlank(profile.audience())) input.put("audience", profile.audience());
            if (!profile.platforms().isEmpty()) input.put("platforms", List.copyOf(profile.platforms()));
            if (!profile.topics().isEmpty()) input.put("topics", List.copyOf(profile.topics()));
        }
        if (format != null && !format.isDefault()) {
            Map<String, Object> shape = new LinkedHashMap<>();
            shape.put("id", format.id());
            shape.put("narrative", format.narrative());
            shape.put("skeletons", format.skeletons());
            shape.put("cards", format.minCards() + "-" + format.maxCards());
            shape.put("paragraphs", format.minParagraphs() + "-" + format.maxParagraphs());
            shape.put("body_chars", format.minBody() + "-" + format.maxBody());
            input.put("format", shape);
        }
        if (topicStrategy != null) {
            Map<String, Object> strategy = new LinkedHashMap<>();
            strategy.put("id", topicStrategy.id());
            strategy.put("label", topicStrategy.label());
            strategy.put("editorial_goal", topicStrategy.editorialGoal());
            strategy.put("reader", topicStrategy.reader());
            strategy.put("angle", topicStrategy.angle());
            strategy.put("narrative", topicStrategy.narrative());
            strategy.put("evidence", topicStrategy.evidence());
            strategy.put("images", topicStrategy.images());
            strategy.put("quality_dimensions", topicStrategy.qualityDimensions());
            strategy.put("forbidden", topicStrategy.forbidden());
            input.put("topic_strategy", strategy);
        }
        List<Map<String, Object>> catalog = styleCardInputs(styleCards);
        if (!catalog.isEmpty()) input.put("style_cards", catalog);
        if (recentVisualDirections != null && !recentVisualDirections.isEmpty()) {
            input.put("recent_visual_directions", recentVisualDirections);
        }
        return JSON.writeValueAsString(input);
    }

    /** 风格卡输入视图：给策划与策划修复看的可用卡清单（id、显示名、风格 DNA）。 */
    static List<Map<String, Object>> styleCardInputs(List<StyleCard> styleCards) {
        if (styleCards == null || styleCards.isEmpty()) return List.of();
        List<Map<String, Object>> catalog = new ArrayList<>();
        for (StyleCard card : styleCards) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", card.id());
            item.put("name", card.name());
            item.put("style_dna", card.styleDna());
            item.put("code_theme", VisualThemes.supports(card.id()));
            catalog.add(item);
        }
        return catalog;
    }

    static String profileAware(String system, AccountProfileSnapshot profile) {
        StringBuilder block = new StringBuilder("\n\n---\n\n## 账号画像（冻结版本 ")
            .append(profile.version()).append("；只约束表达与边界，不新增事实、经历或身份）");
        if (StringUtils.isNotBlank(profile.audience())) block.append("\n- 读者：").append(profile.audience());
        if (!profile.platforms().isEmpty()) block.append("\n- 目标平台：").append(String.join("、", profile.platforms()));
        if (!profile.topics().isEmpty()) block.append("\n- 栏目方向：").append(String.join("、", profile.topics()));
        if (StringUtils.isNotBlank(profile.voice())) block.append("\n- 表达文风：").append(profile.voice());
        if (!profile.redLines().isEmpty()) {
            block.append("\n- 红线（禁止项，不得违反；不得引入原文没有的事实、经历或身份）：");
            profile.redLines().forEach(red -> block.append("\n  - ").append(red));
        }
        return system + block;
    }

    static String formatAware(String system, ArticleFormatProfile format) {
        if (format == null || format.isDefault()) return system;
        return system + "\n\n---\n\n## 本次文章格式（冻结档案 " + format.id()
            + "；优先于画像的结构偏好和默认结构，不放宽事实与证据边界）\n- 叙事：" + format.narrative()
            + "\n- 允许的结构骨架：" + String.join("、", format.skeletons())
            + "\n- 证据卡：" + format.minCards() + "-" + format.maxCards() + " 张（一卡一段是正常形态，确有必要且本卡有新增量时才展开更多段）"
            + "\n- 段落：实际区间按证据卡数收窄（下限取卡数，上限 " + format.maxParagraphs() + "），以输入 shape 为准；不要为了凑格式原始下限把同一事实拆段复述"
            + "\n- 正文：" + format.minBody() + "-" + format.maxBody() + " 字（以输入 shape 为准）"
            + "\n- 标题 18-30 字、首段不超过 " + LEAD_MAX + " 字、其余每段 " + MIN_PARAGRAPH + "-" + MAX_PARAGRAPH
            + " 字保持不变"
            + "\n- 配图：" + format.minImages() + "-" + format.maxImages() + " 个 image_query（按本格式，优先于通用提示里的 4-8 个）"
            + "\n- 正文数字/比例：" + (format.gate().minNumbers() == 0
                ? "不设下限，机制、步骤讲清楚比凑数字重要；有原文数字时照抄"
                : "至少 " + format.gate().minNumbers() + " 处，且只能照抄原文") + "。";
    }

    static String reviewSystem(ArticleFormatProfile format) {
        ArticleFormatProfile effective = format == null ? ArticleFormatProfile.standard() : format;
        String rubric = REVIEW_RUBRICS.get(effective.id());
        if (rubric == null) throw new IllegalStateException("缺少审稿 rubric：" + effective.id());
        return REVIEW_CORE.replace("<!-- EDITORIAL-RUBRIC -->", rubric.strip());
    }

    /** 审稿也要看到冻结的题材策略：题材决定读者承诺、段落职责和取舍标准，不能只在策划端生效。 */
    static String reviewSystem(ArticleFormatProfile format, ArticleTopicStrategy topic) {
        String base = reviewSystem(format);
        if (topic == null) return base;
        StringBuilder block = new StringBuilder("\n\n---\n\n## 本次题材策略（").append(topic.id()).append("：")
            .append(topic.label()).append("）\n- 编辑目标：").append(topic.editorialGoal())
            .append("\n- 目标读者：").append(topic.reader())
            .append("\n- 叙事：").append(topic.narrative())
            .append("\n- 角度：").append(topic.angle());
        if (!topic.qualityDimensions().isEmpty()) {
            block.append("\n- 质量重点：").append(String.join("、", topic.qualityDimensions()));
        }
        if (!topic.forbidden().isEmpty()) {
            block.append("\n- 禁止：").append(String.join("、", topic.forbidden()));
        }
        block.append("\n- 按本题材的核心问题检查段落职责与信息增量；题材偏好不放宽事实与证据边界。");
        return base + block;
    }

    static String localReviewSystem(ArticleFormatProfile format) {
        return reviewSystem(format) + "\n\n---\n\n" + LOCAL_REVIEW_ADDENDUM;
    }

    static String localReviewSystem(ArticleFormatProfile format, ArticleTopicStrategy topic) {
        return reviewSystem(format, topic) + "\n\n---\n\n" + LOCAL_REVIEW_ADDENDUM;
    }

    static Map<String, String> rubrics() {
        Map<String, String> map = new LinkedHashMap<>();
        for (String id : ArticleFormatProfile.ids()) {
            map.put(id, resource("/prompt/article/rubrics/" + id + ".md"));
        }
        return Map.copyOf(map);
    }

    static String resource(String path) {
        try (InputStream stream = ArticlePrompts.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("缺少提示词资源 " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("提示词资源不可读 " + path, e);
        }
    }

    static String planPromptVersion() {
        return fingerprint(PROFILE_SYSTEM + "\n" + PLAN_SYSTEM + "\n" + PLAN_REPAIR_SYSTEM);
    }

    /** 风格卡库指纹进入策划缓存键；新增或改版风格卡时旧阶段缓存自动失效。 */
    static String styleCatalogVersion() {
        String catalog = new StyleCardRegistry().all().stream()
            .map(card -> card.id() + "@" + card.version())
            .collect(Collectors.joining("|"));
        return fingerprint(catalog);
    }

    static String draftPromptVersion() {
        return fingerprint("draft-gates/4\n" + PROFILE_SYSTEM + "\n" + DRAFT_SYSTEM + "\n" + DRAFT_REVISION_SYSTEM
            + "\n" + REPAIR_SYSTEM);
    }

    static String auditPromptVersion() {
        return fingerprint("local-repair/12\n" + REVIEW_CORE + "\n"
            + String.join("\u0000", REVIEW_RUBRICS.values()) + "\n"
            + LOCAL_REVIEW_ADDENDUM + "\n" + ArticleTopicStrategy.VERSION + "\n"
            + LOCAL_EDITORIAL_REPAIR_SYSTEM + "\n" + LOCAL_NUMBER_REPAIR_SYSTEM + "\n" + REPAIR_SYSTEM + "\n"
            + FACT_REPAIR_PLAN_SYSTEM + "\n" + FACT_EVIDENCE_REPAIR_SYSTEM);
    }

    static String fingerprint(String value) {
        return DigestUtil.sha256Hex(value.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    private ArticlePrompts() {
    }
}

