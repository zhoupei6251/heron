package org.dromara.heron.article.pipeline;

import cn.hutool.crypto.digest.DigestUtil;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.article.claim.NumericTokens;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.article.workbench.ArticleVoiceService;
import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.dromara.heron.article.pipeline.ArticleAutoContent.PlanStage;
import org.dromara.heron.article.pipeline.ArticleModelCall.ModelBudget;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.HOOK_TYPES;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.IMAGE_QUERY;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.LEAD_MAX;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.MAX_PARAGRAPH;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.MIN_PARAGRAPH;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.QUOTED;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.TITLE_FORMULAS;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.TOPICS;
import static org.dromara.heron.article.pipeline.ArticleModelCall.JSON;
import static org.dromara.heron.article.pipeline.ArticleModelCall.denied;
import static org.dromara.heron.article.pipeline.ArticleModelCall.dump;
import static org.dromara.heron.article.pipeline.ArticlePlanner.strengthViolation;
import static org.dromara.heron.article.pipeline.ArticlePrompts.DRAFT_REVISION_SYSTEM;
import static org.dromara.heron.article.pipeline.ArticlePrompts.DRAFT_SYSTEM;
import static org.dromara.heron.article.pipeline.ArticlePrompts.REPAIR_SYSTEM;
import static org.dromara.heron.article.pipeline.ArticlePrompts.formatAware;
import static org.dromara.heron.article.pipeline.ArticlePrompts.profileAware;
import static org.dromara.heron.article.pipeline.ArticlePrompts.voiceAware;
import static org.dromara.heron.article.pipeline.ArticleRepairer.cardIndex;
import static org.dromara.heron.article.pipeline.ArticleRepairer.draftFingerprint;
import static org.dromara.heron.article.pipeline.ArticleRepairer.repairPayload;
import static org.dromara.heron.article.pipeline.ArticleRepairer.repairText;
import static org.dromara.heron.article.pipeline.ArticleVisuals.imageQuery;
import static org.dromara.heron.article.pipeline.ArticleVisuals.plannedIllustrationBrief;
import static org.dromara.heron.article.pipeline.ArticleVisuals.plannedImageQuery;
import lombok.extern.slf4j.Slf4j;

/**
 * 起稿阶段：初稿生成与成稿结构闸（段落/证据卡/引语/事实强度/数字）。
 *
 * <p>结构闸在写稿后立即执行；修复提示词只修结构，避免把图片可用性问题混进写稿阶段。</p>
 */
@Slf4j(topic = "org.dromara.heron.article.pipeline.ArticleAutoContent")
final class ArticleDrafter {

    private final ArticleModelCall model;
    private final int repairRounds;
    private final ArticleVoiceService voiceProfiles;

    ArticleDrafter(ArticleModelCall model, int repairRounds, ArticleVoiceService voiceProfiles) {
        this.model = model;
        this.repairRounds = repairRounds;
        this.voiceProfiles = voiceProfiles;
    }

    private String voiceAware(String system, String account) {
        return ArticlePrompts.voiceAware(system, account, voiceProfiles);
    }

    /**
     * 初稿阶段：只写正文和配图意图，不搜图、不做事实审核。
     *
     * <p>结构闸仍在写稿后立即执行；修复提示词只修结构，避免把图片可用性问题混进写稿阶段。
     */
    JsonNode draftStage(String title, NewsArticleBody evidence, PlanStage planned) {
        String draftSystem = planned.profile() != null
            ? profileAware(DRAFT_SYSTEM, planned.profile()) : voiceAware(DRAFT_SYSTEM, planned.account());
        draftSystem = formatAware(draftSystem, planned.format());
        // 2200-3000 字整篇重写单次约 1-3 分钟，5 轮修复加写稿与形状修复，10 分钟会在最后一轮被截断。
        var budget = new ModelBudget("draft.compose", 8, Duration.ofMinutes(20));
        JsonNode draft = model.call(draftSystem, JSON.writeValueAsString(Map.of(
            "topic", title, "brief", planned.plan(), "body", planned.modelSource(),
            "shape", shape(planned))), budget);
        dump("draft", draft);
        String repairSystem = planned.profile() != null
            ? profileAware(REPAIR_SYSTEM, planned.profile()) : voiceAware(REPAIR_SYSTEM, planned.account());
        repairSystem = formatAware(repairSystem, planned.format());
        return ensureDraftShape(draft, planned, repairRounds, repairSystem, budget);
    }

    /**
     * 最小修订稿：只消费冻结证据、冻结策划和已有初稿，不重抓来源、不重新策划。
     * 预检查的软项写进 issues，修完按同一结构/证据/数字闸复核；过不了时用一次定向修复兜底。
     */
    JsonNode reviseDraftStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode original) {
        ArticleFormatProfile effectiveFormat = planned.format() == null
            ? ArticleFormatProfile.standard() : planned.format();
        ArticlePrecheck.Report precheck = ArticlePrecheck.inspect(original, planned.plan(), planned.source(),
            effectiveFormat, null);
        String revisionSystem = planned.profile() != null
            ? profileAware(DRAFT_REVISION_SYSTEM, planned.profile()) : voiceAware(DRAFT_REVISION_SYSTEM, planned.account());
        revisionSystem = formatAware(revisionSystem, effectiveFormat);
        var budget = new ModelBudget("draft.compose", 2, Duration.ofMinutes(20));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", title);
        payload.put("brief", planned.plan());
        payload.put("body", planned.modelSource());
        payload.put("draft", original);
        payload.put("issues", precheck.hints());
        payload.put("shape", shape(planned));
        JsonNode proposed = model.call(revisionSystem, JSON.writeValueAsString(payload), budget);
        dump("draft-revision", proposed);
        JsonNode normalized = normalizeRevision(proposed, original, planned, effectiveFormat);
        String repairSystem = planned.profile() != null
            ? profileAware(REPAIR_SYSTEM, planned.profile()) : voiceAware(REPAIR_SYSTEM, planned.account());
        repairSystem = formatAware(repairSystem, effectiveFormat);
        try {
            rejectDraftShape(normalized, planned.plan(), planned.source(), effectiveFormat);
            return normalized;
        } catch (HeronBusinessException e) {
            log.info("图文最小修订稿未过结构闸，按原闸定向修复一次 code={} reason={}", e.getCode(), e.getMessage());
            return ensureDraftShape(normalized, planned, 1, repairSystem, budget);
        }
    }

    /** 最小修订稿的确定性收口：标题与原卡结构沿用冻结初稿；段数变化时只认递增的 card 并按卡补回冻结视觉意图。 */
    static JsonNode normalizeRevision(JsonNode proposed, JsonNode original, PlanStage planned,
                                      ArticleFormatProfile format) {
        if (!(proposed instanceof ObjectNode proposal) || !(original instanceof ObjectNode before)
            || !proposal.path("paragraphs").isArray() || !before.path("paragraphs").isArray()
            || proposal.path("paragraphs").isEmpty()) {
            throw denied("article_auto_contract", "最小修订稿缺少正文段落或不是 JSON 对象");
        }
        JsonNode sourceParts = before.path("paragraphs");
        JsonNode proposedParts = proposal.path("paragraphs");
        ObjectNode result = before.deepCopy();
        boolean sameShape = proposedParts.size() == sourceParts.size();
        if (sameShape) {
            for (int i = 0; i < proposedParts.size(); i++) {
                String text = repairText(proposedParts.get(i).path("text")).strip();
                if (text.isBlank()) throw denied("article_auto_contract", "最小修订稿第 " + (i + 1) + " 段正文为空");
                ((ObjectNode) result.path("paragraphs").get(i)).put("text", text);
            }
            return result;
        }
        result.remove("paragraphs");
        ArrayNode fresh = result.putArray("paragraphs");
        Set<Integer> seenCards = new HashSet<>();
        int cards = cardsOf(planned.plan());
        for (int i = 0; i < proposedParts.size(); i++) {
            JsonNode part = proposedParts.get(i);
            String text = repairText(part.path("text")).strip();
            int card = part.path("card").asInt(0);
            if (text.isBlank()) throw denied("article_auto_contract", "最小修订稿第 " + (i + 1) + " 段正文为空");
            if (card < 1 || card > cards) {
                throw denied("article_auto_contract", "最小修订稿第 " + (i + 1) + " 段 card 不在 1-" + cards);
            }
            ObjectNode freshPart = fresh.addObject().put("text", text).put("card", card);
            // 每张卡只给首个段落挂冻结视觉意图：同卡第二段不该重复配同一张示意图。
            boolean firstOfCard = seenCards.add(card);
            String query = firstOfCard ? plannedImageQuery(planned.plan(), card) : null;
            if (query != null) {
                freshPart.put("image_query", query);
                String role = ArticleVisuals.plannedImageRole(planned.plan(), card);
                if (role != null) freshPart.put("image_role", role);
                JsonNode brief = plannedIllustrationBrief(planned.plan(), card);
                if (brief != null) freshPart.set("illustration_brief", brief.deepCopy());
                ArticleVisualContract.freezeParagraphVisual(planned.plan(), card, freshPart);
            }
        }
        if (cards > 0 && seenCards.size() < cards) {
            throw denied("article_auto_contract", "最小修订稿必须覆盖全部 " + cards + " 张证据卡，当前缺少 "
                + (cards - seenCards.size()) + " 张");
        }
        result.set("title", before.path("title"));
        if (before.has("category")) result.set("category", before.path("category"));
        if (before.has("title_formula")) result.set("title_formula", before.path("title_formula"));
        if (before.has("hook_type") && HOOK_TYPES.contains(before.path("hook_type").asString(""))) {
            result.set("hook_type", before.path("hook_type"));
        } else {
            result.remove("hook_type");
        }
        return result;
    }

    /** 写稿与最小修订共用同一份收窄后的段数/字数/配图范围，避免提示词按格式原始区间逼出复述段。 */
    static Map<String, Object> shape(PlanStage planned) {
        ArticleFormatProfile format = planned.format() == null ? ArticleFormatProfile.standard() : planned.format();
        var limits = format.limitsFor(planned.plan().path("body_target").asInt(0), cardsOf(planned.plan()));
        Map<String, Object> shape = new LinkedHashMap<>();
        shape.put("paragraphs_min", limits.minParagraphs());
        shape.put("paragraphs_max", limits.maxParagraphs());
        shape.put("body_min", limits.minBody());
        shape.put("body_max", limits.maxBody());
        shape.put("images_min", limits.minImages());
        shape.put("images_max", limits.maxImages());
        shape.put("cards", cardsOf(planned.plan()));
        shape.put("ending_question", planned.plan().path("ending_question").asString(""));
        return shape;
    }

    JsonNode ensureDraftShape(JsonNode draft, PlanStage planned, int maxRounds, String repairSystem, ModelBudget budget) {
        ArticleFormatProfile effectiveFormat = planned.format() == null ? ArticleFormatProfile.standard() : planned.format();
        Set<String> seenCandidates = new HashSet<>();
        // 篇幅修复和强度/数字修复常在同轮互相抵消：一轮只修短处，下一轮又把强调词写回来。
        // 留出一段额外轮次，只用于篇幅类问题，避免合格初稿因“修了 A 又坏 B”整篇退稿。
        int floorRounds = 0;
        int round = 0;
        while (true) {
            try {
                rejectDraftShape(draft, planned.plan(), planned.source(), effectiveFormat);
                if (budget != null) budget.remaining();
                return draft;
            } catch (HeronBusinessException e) {
                boolean floorIssue = e.getMessage() != null && e.getMessage().contains("正文") && e.getMessage().contains("字");
                if (floorIssue && floorRounds < 2 && round >= maxRounds) {
                    floorRounds++;
                } else if (round >= maxRounds) {
                    throw e;
                }
                if (!seenCandidates.add(draftFingerprint(draft)) || "article_auto_topic".equals(e.getCode())) throw e;
                round++;
                log.info("图文初稿未过闸，进入定向修复 round={} code={} reason={}", round, e.getCode(), e.getMessage());
                var issues = new ArrayList<String>();
                if (e instanceof DraftParagraphException paragraphErrors) {
                    paragraphErrors.issues().values().forEach(issues::addAll);
                } else {
                    issues.add(e.getMessage());
                }
                issues.add("必须满足：" + shapeRule(effectiveFormat, planned.plan())
                    + "保留策划锁定的段卡、标题及结尾问题。"
                    + "数字只能来自本段证据卡，标题数字逐字照抄原文；引号里只能放原文原句，转述不要加引号。"
                    + "若 issues 提到事实强度闸或只能/只要/唯一/全部等词，删掉该词或改弱为 evidence_card.claim 允许的表述。");
                issues.add(bodyGap(draft, effectiveFormat, planned.plan()));
                JsonNode proposed = model.call(repairSystem, JSON.writeValueAsString(
                    repairPayload(planned.modelSource(), planned.plan(), draft, issues)), budget);
                JsonNode originalParts = draft.path("paragraphs");
                JsonNode parts = proposed.path("paragraphs");
                if (e instanceof DraftParagraphException paragraphErrors && draft instanceof ObjectNode original
                    && parts.size() == originalParts.size()) {
                    // 段数一致时按段号拼回原文：段卡以原文为准，修复只取 text，文本仍按原卡重新过闸。
                    ObjectNode candidate = original.deepCopy();
                    for (int paragraph : paragraphErrors.issues().keySet()) {
                        String text = repairText(parts.path(paragraph - 1).path("text"));
                        if (text.isBlank()) {
                            throw denied(e.getCode(), e.getMessage() + "；第 " + paragraph + " 段修复后正文为空");
                        }
                        ((ObjectNode) candidate.path("paragraphs").get(paragraph - 1)).put("text", text);
                    }
                    draft = candidate;
                } else if (parts.isArray() && !parts.isEmpty()) {
                    // 模型整篇重写（段数变了）或不是段落问题时，按整稿修复处理：下一轮由同一组结构闸重新判定。
                    rebindCardsByNumbers(proposed, planned.plan());
                    // 整稿重写常顺手把段落改短，正文跌破篇幅下限；这时保留原稿，下一轮按原问题重判，
                    // 不让「修结构」变成「把篇幅修没」——审核与单段修订两条路径共用同一条下限。
                    draft = ArticleRepairer.guardWholeDraftFloor(proposed, planned, draft,
                        DigestUtil.sha256Hex(draft.toString()));
                }
                // 修复没给出可用稿件时保持原稿：下一轮按原问题重判，不把一段无关 JSON 当成稿件。
                dump("draft-shape-" + round, draft);
            }
        }
    }

    /** 冻结证据卡数量；未知返回 0，段数区间退回档案上限。 */
    static int cardsOf(JsonNode plan) {
        JsonNode cards = plan == null ? null : plan.path("evidence_cards");
        return cards != null && cards.isArray() ? cards.size() : 0;
    }

    /**
     * 整篇重写常把一段的数字搬到另一张卡的段里（例：卡 6 的「24 小时」写进卡 8 的段）。
     * 数字全部能在另一张卡的引文里找到时，把这一段改绑那张卡；找不到就保持原样，交给数字闸拒。
     *
     * <p>只动 {@code card}，不改正文、不新增事实；卡号仍须落在冻结卡范围内。
     */
    static void rebindCardsByNumbers(JsonNode draft, JsonNode plan) {
        JsonNode cards = plan.path("evidence_cards");
        if (!cards.isArray() || !(draft.path("paragraphs") instanceof ArrayNode paragraphs)) return;
        int count = cards.size();
        for (JsonNode part : paragraphs) {
            if (!(part instanceof ObjectNode paragraph)) continue;
            String text = paragraph.path("text").asString("");
            int bound = paragraph.path("card").asInt(0);
            if (bound < 1 || bound > count) continue;
            var unsupported = NumericTokens.unsupported(
                text, cards.get(bound - 1).path("quote").asString(""));
            if (unsupported.isEmpty()) continue;
            for (int i = 0; i < count; i++) {
                if (i == bound - 1) continue;
                var quote = cards.get(i).path("quote").asString("");
                if (NumericTokens.unsupported(text, quote).isEmpty()) {
                    log.info("图文结构修复后按数字回填卡号 from={} to={}", bound, i + 1);
                    paragraph.put("card", i + 1);
                    break;
                }
            }
        }
    }

    static String shapeRule(ArticleFormatProfile format, JsonNode plan) {
        var limits = format.limitsFor(plan.path("body_target").asInt(0), cardsOf(plan));
        return "标题18-30字；证据卡" + format.minCards() + "-" + format.maxCards()
            + "张、每卡通常展开一到两段（再展开必须带本卡的新信息，不重复本卡已说过的话）；正文"
            + limits.minParagraphs() + "-" + limits.maxParagraphs()
            + "段、合计" + limits.minBody() + "-" + limits.maxBody() + "字；每段"
            + MIN_PARAGRAPH + "-" + MAX_PARAGRAPH + "字；首段不超过" + LEAD_MAX
            + "字；" + limits.minImages() + "-" + limits.maxImages() + "个image_query；";
    }

    /** 只报实测篇幅和冻结范围的差额，避免向超长段发出不能缩短的指令。 */
    static String bodyGap(JsonNode draft, ArticleFormatProfile format, JsonNode plan) {
        var limits = format.limitsFor(plan.path("body_target").asInt(0), cardsOf(plan));
        int body = 0;
        for (JsonNode part : draft.path("paragraphs")) {
            body += ArticleQualityGate.codePoints(part.path("text").asString("").strip());
        }
        String measured = "正文实测 " + body + " 字，";
        if (body < limits.minBody()) {
            return measured + "低于下限 " + (limits.minBody() - body) + " 字。";
        }
        if (body > limits.maxBody()) {
            return measured + "超出上限 " + (body - limits.maxBody()) + " 字。";
        }
        return measured + "已在 " + limits.minBody() + "–" + limits.maxBody() + " 字区间。";
    }

    static void rejectDraftShape(JsonNode draft, JsonNode plan, String source, ArticleFormatProfile format) {
        if ("reject".equals(draft.path("category").asString(""))) {
            throw denied("article_auto_topic", "选题闸：题材不适合自动图文白名单");
        }
        if (!TOPICS.contains(draft.path("category").asString(""))) {
            throw denied("article_auto_topic", "选题或写稿闸：题材不在自动白名单（" + draft.path("category").asString("") + "）");
        }
        String title = draft.path("title").asString("").strip();
        int titleLength = ArticleQualityGate.codePoints(title);
        if (titleLength < 18 || titleLength > 30) {
            throw denied("article_auto_contract", "成稿结构闸：标题应为 18-30 字，当前 " + titleLength + " 字");
        }
        String formula = draft.path("title_formula").asString("");
        if (!TITLE_FORMULAS.contains(formula)) throw denied("article_auto_contract", "成稿结构闸：标题公式不在白名单");
        var titleNumbers = NumericTokens.unsupported(title, source);
        if (!titleNumbers.isEmpty()) {
            throw denied("article_auto_contract", "成稿数字闸：标题的数字或日期「" + String.join("、", titleNumbers)
                + "」在原文中找不到依据；标题只能逐字照抄原文数字，不能取整或换算");
        }
        if (draft.has("hook_type") && !HOOK_TYPES.contains(draft.path("hook_type").asString(""))) {
            // 开场类型只是写作提示，没有下游消费；修复模型偶尔自造标签，记日志后忽略，不为一个标签报废整篇。
            log.warn("图文开场类型不在白名单，忽略该字段 hook_type={}", draft.path("hook_type").asString(""));
            if (draft instanceof ObjectNode node) node.remove("hook_type");
        }
        ArticleFormatProfile effective = format == null ? ArticleFormatProfile.standard() : format;
        var paragraphs = draft.path("paragraphs");
        var shapeLimits = effective.limitsFor(plan.path("body_target").asInt(0), cardsOf(plan));
        if (!paragraphs.isArray() || paragraphs.size() < shapeLimits.minParagraphs()
            || paragraphs.size() > shapeLimits.maxParagraphs()) {
            throw denied("article_auto_contract", "成稿结构闸：段落数应为 " + shapeLimits.minParagraphs()
                + "–" + shapeLimits.maxParagraphs() + "（格式 " + effective.id() + "，按证据卡数）");
        }
        var evidenceCards = plan.path("evidence_cards");
        int cards = evidenceCards.isArray() ? evidenceCards.size() : 0;
        if (cards > 0) {
            int previous = 0;
            for (int i = 0; i < paragraphs.size(); i++) {
                int card = paragraphs.get(i).path("card").asInt(0);
                // 一张卡可展开多段，但卡号必须落在冻结卡范围内且不倒退，否则后段会借到前段的事实。
                if (card < 1 || card > cards || card < previous) {
                    throw denied("article_auto_contract", "成稿证据闸：第 " + (i + 1) + " 段 card 应为 1-"
                        + cards + " 且不倒退，实际为 " + (card == 0 ? "空" : String.valueOf(card)));
                }
                previous = card;
            }
        }
        int imageQueries = 0;
        int bodyLength = 0;
        Map<Integer, List<String>> paragraphErrors = new LinkedHashMap<>();
        for (int i = 0; i < paragraphs.size(); i++) {
            String text = paragraphs.get(i).path("text").asString("").strip();
            bodyLength += ArticleQualityGate.codePoints(text);
            JsonNode card = cards == 0 ? evidenceCards : evidenceCards.path(cardIndex(paragraphs, i + 1) - 1);
            if (!card.isMissingNode() && !ArticleQualityGate.containsQuote(source, card.path("quote").asString(""))) {
                throw denied("article_auto_contract", "成稿证据闸：第 " + (i + 1) + " 段证据卡引文无法在原文定位");
            }
            List<String> textIssues = paragraphTextIssues(i + 1, text,
                supplementedCard(card, paragraphs.get(i), source, i + 1), source);
            if (!textIssues.isEmpty()) paragraphErrors.put(i + 1, textIssues);
            String query = imageQuery(paragraphs.get(i));
            if (query != null) {
                imageQueries++;
                if (!IMAGE_QUERY.matcher(query).matches()) {
                    throw denied("article_auto_image_query", "配图闸：第 " + (i + 1) + " 段的图库检索词不合规");
                }
                // 配图意图绑在证据卡上：同卡展开的多段用同一检索词，不能另起一套词。
                String plannedQuery = plannedImageQuery(plan, cardIndex(paragraphs, i + 1));
                if (plannedQuery != null && !plannedQuery.equals(query)) {
                    throw denied("article_auto_image_query", "配图闸：第 " + (i + 1)
                        + " 段必须使用所属证据卡冻结的视觉检索词「" + plannedQuery + "」，不能改成「" + query + "」");
                }
                // 段落用途以策划冻结为准：草稿漏写或被整稿修复丢掉时回填，避免历史/科学段错走通用链。
                int sectionCard = cardIndex(paragraphs, i + 1);
                String plannedRole = ArticleVisuals.plannedImageRole(plan, sectionCard);
                if (plannedRole != null && paragraphs.get(i) instanceof ObjectNode partNode) {
                    partNode.put("image_role", plannedRole);
                }
                // concept 简报只能来自策划冻结；写稿自带的简报一律丢弃，防止改写生成约束。
                JsonNode plannedBrief = plannedIllustrationBrief(plan, sectionCard);
                if (paragraphs.get(i) instanceof ObjectNode partNode) {
                    if (plannedBrief != null) partNode.set("illustration_brief", plannedBrief.deepCopy());
                    else partNode.remove("illustration_brief");
                    ArticleVisualContract.freezeParagraphVisual(plan, sectionCard, partNode);
                }
            }
        }
        if (!paragraphErrors.isEmpty()) throw new DraftParagraphException(paragraphErrors);
        var bodyLimits = effective.limitsFor(plan.path("body_target").asInt(0), cardsOf(plan));
        if (bodyLength < bodyLimits.minBody() || bodyLength > bodyLimits.maxBody()) {
            throw denied("article_auto_contract", "成稿结构闸：正文 " + bodyLength + " 字，应为 "
                + bodyLimits.minBody() + "–" + bodyLimits.maxBody() + "（格式 " + effective.id() + "）");
        }
        if (imageQueries < shapeLimits.minImages() || imageQueries > shapeLimits.maxImages()) {
            throw denied("article_auto_contract", "成稿结构闸：需要 " + shapeLimits.minImages() + "–"
                + shapeLimits.maxImages() + " 段配图检索词（格式 " + effective.id() + "）");
        }
        // 互动结尾是爆款链路的明确要求：末段必须以策划阶段定下的读者问题收尾，缺了就定向修复。
        String ending = ArticleQualityGate.normalize(plan.path("ending_question").asString("")).replace('?', '？');
        String last = ArticleQualityGate.normalize(paragraphs.get(paragraphs.size() - 1).path("text").asString("")).replace('?', '？');
        if (ending.length() >= 6 && !ArticleQualityGate.containsQuote(last, ending)) {
            throw denied("article_auto_contract", "成稿结构闸：最后一段必须以编辑简报的 ending_question 原句收尾");
        }
    }

    /** 修订时只补登逐字沿用的原文分句，不能凭同一个数字在原文出现过就通过。 */
    static void registerExactQuotes(JsonNode draft, JsonNode plan, String source) {
        String[] clauses = source.split("[，。！？；\\n]");
        for (JsonNode part : draft.path("paragraphs")) {
            if (!(part instanceof ObjectNode paragraph)) continue;
            String text = part.path("text").asString("");
            String quote = ArticleRepairer.cardQuote(plan, part.path("card").asInt(0));
            var unsupported = NumericTokens.unsupported(text, quote);
            if (unsupported.isEmpty()) continue;
            Set<String> extra = new java.util.LinkedHashSet<>();
            part.path("evidence_quotes").forEach(item -> extra.add(item.asString("")));
            for (String clause : clauses) {
                String literal = clause.strip();
                if (literal.length() >= 12 && text.contains(literal)
                    && unsupported.stream().anyMatch(token -> NumericTokens.supports(literal, token))) {
                    extra.add(literal);
                }
            }
            if (!extra.isEmpty()) extra.forEach(paragraph.putArray("evidence_quotes")::add);
        }
    }

    /**
     * 段落补登的原文引文（{@code evidence_quotes}）并入本段卡，作为强度与数字闸的依据。
     *
     * <p>每条都必须能在冻结原文中逐字找到，否则按证据闸拒绝。</p>
     */
    static JsonNode supplementedCard(JsonNode card, JsonNode paragraph, String source, int index) {
        JsonNode quotes = paragraph == null ? null : paragraph.path("evidence_quotes");
        if (quotes == null || !quotes.isArray() || quotes.isEmpty() || !card.isObject()) return card;
        var extra = new ArrayList<String>();
        for (JsonNode quote : quotes) {
            String value = quote.isString() ? quote.asString().strip() : "";
            if (value.isEmpty() || !ArticleQualityGate.containsQuote(source, value)) {
                throw denied("article_auto_contract", "成稿证据闸：第 " + index + " 段补登的引文无法在原文定位");
            }
            extra.add(value);
        }
        String joined = String.join("\n", extra);
        ObjectNode merged = ((ObjectNode) card).deepCopy();
        merged.put("claim", card.path("claim").asString("") + "\n" + joined);
        merged.put("quote", card.path("quote").asString("") + "\n" + joined);
        return merged;
    }

    /** 段内确定性闸：写稿、局部修订使用相同的长度、证据强度和数字边界。 */
    static List<String> paragraphTextIssues(int paragraph, String text, JsonNode card, String source) {
        List<String> issues = new ArrayList<>();
        int length = ArticleQualityGate.codePoints(text);
        // 段落硬下限与 {@link ArticleQualityGate#MIN_PARAGRAPH} 同源：短段结构里一句话成段（尤其结尾问句）是常态。
        int max = paragraph == 1 ? LEAD_MAX : MAX_PARAGRAPH;
        if (length < MIN_PARAGRAPH || length > max) {
            issues.add("成稿结构闸：第 " + paragraph + " 段长度 " + length + " 字，应为 " + MIN_PARAGRAPH + "-" + max + " 字");
        }
        if (!card.isMissingNode()) {
            String quote = card.path("quote").asString("");
            String stronger = strengthViolation(text, card.path("claim").asString("") + " " + quote);
            if (stronger != null) {
                issues.add("成稿事实强度闸：第 " + paragraph + " 段使用「" + stronger + "」，超出本段证据卡的表述强度");
            }
            var unsupported = NumericTokens.unsupported(text, quote);
            if (!unsupported.isEmpty()) {
                issues.add("成稿数字闸：第 " + paragraph + " 段的数字「" + String.join("、", unsupported)
                    + "」在本段证据卡引文中找不到依据");
            }
        }
        if (source != null && !source.isBlank()) {
            var matcher = QUOTED.matcher(text);
            while (matcher.find()) {
                String phrase = matcher.group(1).strip();
                if (!ArticleQualityGate.containsQuote(source, phrase)) {
                    issues.add("成稿引语闸：第 " + paragraph + " 段的「" + phrase
                        + "」不是原文逐字原句；引号里只能放原文原话，转述要去掉引号");
                    break;
                }
            }
        }
        return issues;
    }

    static final class DraftParagraphException extends HeronBusinessException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;
        private final Map<Integer, List<String>> issues;

        DraftParagraphException(Map<Integer, List<String>> issues) {
            super(409, "article_auto_contract", String.join("；", issues.values().stream().flatMap(List::stream).toList()));
            this.issues = issues;
        }

        Map<Integer, List<String>> issues() {
            return issues;
        }
    }
}

