package org.dromara.heron.article.pipeline;

import cn.hutool.crypto.digest.DigestUtil;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.article.claim.ArticleClaim;
import org.dromara.heron.article.claim.ArticleClaimCompiler;
import org.dromara.heron.article.claim.ArticleClaimGate;
import org.dromara.heron.article.claim.NumericTokens;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.article.workbench.ArticleVoiceService;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.dromara.heron.article.pipeline.ArticleAutoContent.DraftResult;
import org.dromara.heron.article.pipeline.ArticleAutoContent.EvidenceSpan;
import org.dromara.heron.article.pipeline.ArticleAutoContent.LocalRepair;
import org.dromara.heron.article.pipeline.ArticleAutoContent.NumberGateException;
import org.dromara.heron.article.pipeline.ArticleAutoContent.PlanStage;
import org.dromara.heron.article.pipeline.ArticleAutoContent.RepairTarget;
import org.dromara.heron.article.pipeline.ArticleAutoContent.ReviewTarget;
import org.dromara.heron.article.pipeline.ArticleAutoContent.SentencePatch;
import org.dromara.heron.article.pipeline.ArticleModelCall.ModelBudget;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.BLOCK_PARAGRAPH;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.MUST_FIX_PARAGRAPH;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.KEEP_PARAGRAPH;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.MUST_FIX_RANGE;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.TITLE_FORMULAS;
import static org.dromara.heron.article.pipeline.ArticleDrafter.paragraphTextIssues;
import static org.dromara.heron.article.pipeline.ArticleDrafter.cardsOf;
import static org.dromara.heron.article.pipeline.ArticleDrafter.rejectDraftShape;
import static org.dromara.heron.article.pipeline.ArticleModelCall.JSON;
import static org.dromara.heron.article.pipeline.ArticleModelCall.denied;
import static org.dromara.heron.article.pipeline.ArticlePlanner.v2Options;
import static org.dromara.heron.article.pipeline.ArticlePrompts.LOCAL_EDITORIAL_REPAIR_SYSTEM;
import static org.dromara.heron.article.pipeline.ArticlePrompts.LOCAL_NUMBER_REPAIR_SYSTEM;
import static org.dromara.heron.article.pipeline.ArticlePrompts.localReviewSystem;
import static org.dromara.heron.article.pipeline.ArticlePrompts.profileAware;
import static org.dromara.heron.article.pipeline.ArticlePrompts.voiceAware;
import static org.dromara.heron.article.pipeline.ArticleVisuals.offersPayload;
import lombok.extern.slf4j.Slf4j;

/**
 * 修稿阶段：事实账本驱动的单段/整稿定向修订与过线后润色。
 *
 * <p>能整句替换的直接打补丁；审稿给的是改写或无法定位时按证据卡整段重写。
 * 每条修订都要有可定位目标与进度指纹，回到已审候选稿即停止。</p>
 */
@Slf4j(topic = "org.dromara.heron.article.pipeline.ArticleAutoContent")
final class ArticleRepairer {

    private final ArticleModelCall model;
    private final ArticleVisuals visuals;
    private final ArticleQualityGate quality;
    private final ArticleClaimCompiler compiler;
    private final int repairRounds;
    private final ArticleVoiceService voiceProfiles;
    private final ArticleClaimProperties v2Policy;

    ArticleRepairer(ArticleModelCall model, ArticleVisuals visuals, ArticleQualityGate quality,
                    ArticleClaimCompiler compiler, int repairRounds,
                    ArticleVoiceService voiceProfiles, ArticleClaimProperties v2Policy) {
        this.model = model;
        this.visuals = visuals;
        this.quality = quality;
        this.compiler = compiler;
        this.repairRounds = repairRounds;
        this.voiceProfiles = voiceProfiles;
        this.v2Policy = v2Policy;
    }

    private String voiceAware(String system, String account) {
        return ArticlePrompts.voiceAware(system, account, voiceProfiles);
    }

    private ArticleClaimGate.Options v2Options(ArticleFormatProfile format, JsonNode plan) {
        return ArticlePlanner.v2Options(format, v2Policy, plan.path("body_target").asInt(0),
            ArticleDrafter.cardsOf(plan));
    }

    /**
     * 事实修订：能整句替换的直接打补丁；审稿给的是改写、句子碎片或引证不可定位时，
     * 按该段证据卡整段重写，避免因补丁形状不合规而整轮停机。
     */
    LocalRepair repairFacts(JsonNode review, JsonNode draft, PlanStage planned,
                                    List<String> frozenSources, Set<RepairTarget> previousTargets, ModelBudget budget) {
        JsonNode findings = review == null ? JSON.nullNode() : review.path("fact_findings");
        if (!(draft instanceof ObjectNode original) || review == null || !review.path("pass").isBoolean()
            || review.path("pass").asBoolean() || Set.of("title", "image").contains(review.path("part").asString(""))
            || !findings.isArray() || findings.isEmpty() || findings.size() > 6) {
            throw localRepairStopped("没有可定位到正文单句的事实阻断项");
        }
        var byParagraph = new LinkedHashMap<Integer, List<JsonNode>>();
        for (JsonNode finding : findings) {
            int paragraph = repairParagraph(draft, finding.path("paragraph"));
            byParagraph.computeIfAbsent(paragraph, key -> new ArrayList<>()).add(finding);
        }
        var patches = new ArrayList<SentencePatch>();
        var rewritten = new LinkedHashMap<Integer, List<JsonNode>>();
        var rejectedTargets = new LinkedHashSet<RepairTarget>();
        var revisedTargets = new LinkedHashSet<RepairTarget>();
        for (var entry : byParagraph.entrySet()) {
            int paragraph = entry.getKey();
            String text = draft.path("paragraphs").get(paragraph - 1).path("text").asString("");
            var local = new ArrayList<SentencePatch>();
            var localRejected = new ArrayList<RepairTarget>();
            var localRevised = new ArrayList<RepairTarget>();
            boolean direct = true;
            for (JsonNode finding : entry.getValue()) {
                String before = repairText(finding.path("draft"));
                String after = repairText(finding.path("fix")).strip();
                int start = uniqueOffset(text, before);
                if (start < 0 || !wholeSentenceAt(text, start, before) || !wholeSentenceAt(after, 0, after)
                    || ArticleQualityGate.normalize(before).equals(ArticleQualityGate.normalize(after))
                    || !NumericTokens.unsupported(after, cardQuote(planned.plan(),
                        cardIndex(draft.path("paragraphs"), paragraph))).isEmpty()) {
                    direct = false;
                    break;
                }
                EvidenceSpan evidence;
                try {
                    evidence = locateRepairEvidence(frozenSources, repairText(finding.path("source")), paragraph);
                } catch (HeronBusinessException e) {
                    direct = false;
                    break;
                }
                int end = start + before.length();
                if (local.stream().anyMatch(p -> p.start() < end && start < p.end())) {
                    direct = false;
                    break;
                }
                local.add(new SentencePatch(paragraph, start, end, after));
                localRejected.add(new RepairTarget(paragraph, before, evidence));
                localRevised.add(new RepairTarget(paragraph, after, evidence));
            }
            if (direct) {
                patches.addAll(local);
                rejectedTargets.addAll(localRejected);
                revisedTargets.addAll(localRevised);
                continue;
            }
            boolean anchored = entry.getValue().stream()
                .anyMatch(finding -> text.contains(repairText(finding.path("draft"))));
            if (!anchored) {
                throw localRepairStopped("第 " + paragraph + " 段找不到审稿标注的原句");
            }
            rewritten.put(paragraph, entry.getValue());
            var target = new RepairTarget(paragraph, findingsSignature(entry.getValue()), null);
            rejectedTargets.add(target);
            revisedTargets.add(target);
        }

        requireRepairProgress(rejectedTargets, previousTargets);
        ObjectNode candidate = original.deepCopy();
        for (var entry : rewritten.entrySet()) {
            int paragraph = entry.getKey();
            String after = rewriteParagraphForFacts(draft, planned, paragraph, entry.getValue(), budget);
            ((ObjectNode) candidate.path("paragraphs").get(paragraph - 1)).put("text", after);
        }
        ObjectNode result = applySentencePatches(candidate, patches);
        // 单段修订合法不等于整篇合法：一段能被砍到段长下限，几段下来正文就跌破结构闸，
        // 随后整篇因「篇幅不足」退稿。宁可放弃这次修订保持原稿，也不把稿子改到先天不合格。
        if (breachesFloor(planned, original, result, "事实")) return new LocalRepair(original, "FACT", rejectedTargets);
        return new LocalRepair(result, "FACT", revisedTargets);
    }

    /** 整段重写用这次审稿的改法做进度指纹；下一轮同样的改法还在，就说明没有进展。 */
    static String findingsSignature(List<JsonNode> findings) {
        var parts = new ArrayList<String>();
        for (JsonNode finding : findings) {
            String fix = repairText(finding.path("fix")).strip();
            parts.add(fix.isBlank() ? repairText(finding.path("draft")).strip() : fix);
        }
        return ArticleQualityGate.normalize(String.join("；", parts));
    }

    /** 把事实反馈作为编辑资料；真正的事实边界仍是冻结卡。 */
    String rewriteParagraphForFacts(JsonNode draft, PlanStage planned, int paragraph, List<JsonNode> findings,
                                            ModelBudget budget) {
        ObjectNode input = paragraphRepairInput(draft, planned, paragraph, findingsSignature(findings));
        var details = input.putArray("findings");
        for (JsonNode finding : findings) {
            details.addObject().put("draft", repairText(finding.path("draft")))
                .put("source", repairText(finding.path("source")))
                .put("fix", repairText(finding.path("fix")));
        }
        return rewriteParagraph(planned, input, budget);
    }

    ObjectNode paragraphRepairInput(JsonNode draft, PlanStage planned, int paragraph, String issue) {
        JsonNode card = planned.plan().path("evidence_cards").path(cardIndex(draft.path("paragraphs"), paragraph) - 1);
        if (!card.isObject() || repairText(card.path("quote")).isBlank()) {
            throw localRepairStopped("第 " + paragraph + " 段没有可用的证据卡");
        }
        var parts = draft.path("paragraphs");
        var input = JSON.createObjectNode().put("paragraph", paragraph)
            .put("text", parts.path(paragraph - 1).path("text").asString(""))
            .put("previous", paragraph > 1 ? parts.path(paragraph - 2).path("text").asString("") : "")
            .put("next", parts.path(paragraph).path("text").asString(""))
            .put("issue", issue).put("title", draft.path("title").asString(""))
            .put("promise", planned.plan().path("promise").asString(""))
            .put("ending_question", planned.plan().path("ending_question").asString(""));
        input.set("evidence_card", card);
        return input;
    }

    /** 不把不合规段落写回候选；只对明确的段内闸失败，带上原因从同一基稿补试一次。 */
    String rewriteParagraph(PlanStage planned, ObjectNode input, ModelBudget budget) {
        int paragraph = input.path("paragraph").asInt();
        String before = input.path("text").asString();
        String issue = input.path("issue").asString();
        JsonNode card = input.path("evidence_card");
        String system = planned.profile() == null ? voiceAware(LOCAL_EDITORIAL_REPAIR_SYSTEM, planned.account())
            : profileAware(LOCAL_EDITORIAL_REPAIR_SYSTEM, planned.profile());
        for (int attempt = 1; ; attempt++) {
            JsonNode output = model.call(system, input.toString(), budget);
            String after = repairText(output.path("text")).strip();
            if (!output.isObject() || output.size() != 1 || after.isBlank()
                || ArticleQualityGate.normalize(before).equals(ArticleQualityGate.normalize(after))) {
                throw localRepairStopped("第 " + paragraph + " 段未返回有变化的单段正文");
            }
            var violations = paragraphTextIssues(paragraph, after, card, planned.source());
            if (violations.isEmpty()) return after;
            String reason = String.join("；", violations);
            log.info("图文修订候选丢弃 paragraph={} attempt={} beforeSha={} candidateSha={} reason={}",
                paragraph, attempt, DigestUtil.sha256Hex(before), DigestUtil.sha256Hex(after), reason);
            if (attempt == 2) throw localRepairStopped(reason);
            input.put("issue", issue + "；上次候选未过闸：" + reason + "。从最初段落重新修订。");
            // 回退时不给模型再次抄入被拒的审稿改法。
            input.remove("findings");
        }
    }

    /** 数字闸的局部修订只替换含无依据数字的整句。先定位，再调用；修完仍用原证据卡校验。 */
    LocalRepair repairNumbers(JsonNode draft, PlanStage planned, NumberGateException gate,
                                      Set<RepairTarget> previousTargets, ModelBudget budget) {
        if (!(draft instanceof ObjectNode original)) {
            throw localRepairStopped("初稿不可用于数字修订");
        }
        int paragraph = repairParagraph(draft, gate.paragraph());
        String text = draft.path("paragraphs").get(paragraph - 1).path("text").asString("");
        String quote = gate.quote();
        var patches = new ArrayList<SentencePatch>();
        var rejectedTargets = new LinkedHashSet<RepairTarget>();
        var revisedTargets = new LinkedHashSet<RepairTarget>();
        BreakIterator boundary = BreakIterator.getSentenceInstance(Locale.CHINESE);
        boundary.setText(text);
        for (int start = boundary.first(), end = boundary.next(); end != BreakIterator.DONE;
             start = end, end = boundary.next()) {
            int from = start;
            int to = end;
            while (from < to && Character.isWhitespace(text.charAt(from))) from++;
            while (to > from && Character.isWhitespace(text.charAt(to - 1))) to--;
            String sentence = text.substring(from, to);
            if (NumericTokens.unsupported(sentence, quote).isEmpty()) continue;
            if (patches.size() >= 3) {
                throw localRepairStopped("第 " + paragraph + " 段无依据数字涉及过多句子");
            }
            patches.add(new SentencePatch(paragraph, from, to, sentence));
            rejectedTargets.add(new RepairTarget(paragraph, sentence, null));
        }
        if (patches.isEmpty()) {
            throw localRepairStopped("第 " + paragraph + " 段没有可定位的无依据数字");
        }
        requireRepairProgress(rejectedTargets, previousTargets);
        for (int i = 0; i < patches.size(); i++) {
            var patch = patches.get(i);
            String after = rewriteNumberSentence(paragraph, patch.replacement(), quote, budget);
            patches.set(i, new SentencePatch(paragraph, patch.start(), patch.end(), after));
            revisedTargets.add(new RepairTarget(paragraph, after, null));
        }
        ObjectNode numbered = applySentencePatches(original.deepCopy(), patches);
        if (breachesFloor(planned, original, numbered, "数字")) return new LocalRepair(original, "NUMBER", rejectedTargets);
        return new LocalRepair(numbered, "NUMBER", revisedTargets);
    }

    /**
     * 审核判负但没有 fact_findings 时，把能定位到单个正文段的阻断项转成修订目标。
     *
     * <p>优先读审稿给出的结构化 repair_targets；没有时退回 must_fix 里以“第 N 段”开头的条目。
     * 标题、段序、图位或全篇性问题没有段号，保持阻塞，不在这里硬拗。</p>
     */
    static List<ReviewTarget> localReviewTargets(JsonNode review) {
        if (review == null || !review.path("fact_findings").isEmpty()
            || Set.of("title", "image").contains(review.path("part").asString(""))) {
            return List.of();
        }
        var targets = new ArrayList<ReviewTarget>();
        var structured = review.path("quality").path("repair_targets");
        if (structured.isArray() && !structured.isEmpty()) {
            for (JsonNode item : structured) {
                if (targets.size() >= 4) break;
                addTarget(targets, item);
            }
            return targets;
        }
        JsonNode single = review.path("quality").path("repair_target");
        if (single.isObject()) {
            addTarget(targets, single);
            return targets;
        }
        var fixes = review.path("quality").path("must_fix");
        if (fixes.isArray()) {
            for (JsonNode fix : fixes) {
                if (targets.size() >= 4) break;
                String value = fix.isString() ? fix.asString().strip() : "";
                var matcher = MUST_FIX_PARAGRAPH.matcher(value);
                if (!matcher.find()) continue;
                int paragraph = Integer.parseInt(matcher.group(1));
                if (hasTarget(targets, paragraph)) continue;
                targets.add(new ReviewTarget(paragraph, truncatedReason(value)));
            }
        }
        return targets;
    }

    static void addTarget(List<ReviewTarget> targets, JsonNode item) {
        int paragraph = item.path("paragraph").isIntegralNumber() ? item.path("paragraph").asInt() : 0;
        String reason = repairText(item.path("reason")).strip();
        if (paragraph < 1 || reason.isBlank() || hasTarget(targets, paragraph)) return;
        targets.add(new ReviewTarget(paragraph, truncatedReason(reason)));
    }

    /**
     * 审稿要求「删并段」：must_fix 里的「第 A-B 段：保留第 A 段，删并复述」这类意见。
     * 只覆盖明确的区间 + 保留段，其余含糊意见仍交给单段修订，不猜。
     *
     * @param from  区间起点（含）
     * @param to    区间终点（含）
     * @param keep  保留段；为 0 表示取区间首段
     */
    record MergeTarget(int from, int to, int keep, String reason) { }

    /** 从审稿结果里取第一条明确的删并要求；没有返回 null。事实阻断优先按单段改，不在这里删段。 */
    static MergeTarget mergeTarget(JsonNode review) {
        if (review == null || !review.path("fact_findings").isEmpty()) return null;
        var fixes = review.path("quality").path("must_fix");
        if (!fixes.isArray()) return null;
        for (JsonNode fix : fixes) {
            MergeTarget target = mergeTarget(fix.isString() ? fix.asString() : "");
            if (target != null) return target;
        }
        return null;
    }

    /** 从 must_fix 散文里解析删并区间；认不出返回 null。 */
    static MergeTarget mergeTarget(String text) {
        var range = MUST_FIX_RANGE.matcher(text);
        if (!range.find()) return null;
        int from = Integer.parseInt(range.group(1));
        int to = Integer.parseInt(range.group(2));
        if (to <= from) return null;
        var keep = KEEP_PARAGRAPH.matcher(text);
        int kept = keep.find() ? Integer.parseInt(keep.group(1)) : 0;
        // 保留段必须落在区间内，否则按区间首段处理，不把区间外的事实并进来。
        if (kept < from || kept > to) kept = 0;
        return new MergeTarget(from, to, kept, truncatedReason(text));
    }

    /**
     * 按审稿意见删并段落：保留段吞掉区间内其余段，只追加保留段尚未出现的新句子，
     * {@code card} 沿用保留段的卡。纯确定性操作，不调模型，不新增事实。
     */
    static ObjectNode mergeParagraphs(ObjectNode draft, MergeTarget target) {
        if (!(draft.path("paragraphs") instanceof ArrayNode paragraphs)) {
            throw localRepairStopped("删并段失败：初稿没有段落数组");
        }
        int from = Math.max(1, target.from());
        int to = Math.min(paragraphs.size(), target.to());
        if (to - from < 1) throw localRepairStopped("删并段失败：区间 " + target.from() + "-" + target.to() + " 不足两段");
        int keep = target.keep() == 0 ? from : target.keep();
        var kept = (ObjectNode) paragraphs.get(keep - 1);
        int card = kept.path("card").asInt(0);
        for (int i = from; i <= to; i++) {
            if (i == keep) continue;
            if (paragraphs.get(i - 1).path("card").asInt(0) != card) {
                throw localRepairStopped("删并段失败：第 " + from + "-" + to + " 段跨证据卡，不能合并");
            }
        }
        StringBuilder text = new StringBuilder(kept.path("text").asString(""));
        for (int i = from; i <= to; i++) {
            if (i == keep) continue;
            for (String sentence : sentences(paragraphs.get(i - 1).path("text").asString(""))) {
                // 只加保留段里还没有的句子；复述句正是审稿要求删掉的部分。
                if (text.indexOf(sentence) < 0) text.append(sentence);
            }
        }
        kept.put("text", text.toString().strip());
        // 倒序删除，段号不会漂移。
        for (int i = to; i >= from; i--) {
            if (i != keep) paragraphs.remove(i - 1);
        }
        return draft;
    }

    /** 按中文句末标点切句，保留标点；空串返回空列表。 */
    static List<String> sentences(String text) {
        var result = new ArrayList<String>();
        for (String sentence : text.split("(?<=[。！？])")) {
            String trimmed = sentence.strip();
            if (!trimmed.isEmpty()) result.add(trimmed);
        }
        return result;
    }

    /**
     * 修订是否把正文压破篇幅下限。单段修订合法不等于整篇合法：一段能被砍到段长下限，
     * 几段下来正文就跌破结构闸，随后整篇因「篇幅不足」退稿。压破时放弃本轮修订、保持原稿，
     * 让循环按原问题重判，而不是把「这一轮改短了」变成整篇终止。
     *
     * @param kind 修订类别，只用于日志定位
     */
    private boolean breachesFloor(PlanStage planned, JsonNode before, JsonNode after, String kind) {
        int floor = floorOf(planned);
        int from = bodyChars(before);
        int to = bodyChars(after);
        if (to >= floor || to >= from) return false;
        log.info("图文{}修订会压破篇幅下限，放弃本轮修订 before={} after={} min={}", kind, from, to, floor);
        return true;
    }

    /**
     * 整稿优化的篇幅守卫：改短了但没到下限，就保留原稿并放弃本轮。
     *
     * <p>与三条定向修订共用同一条下限；整稿路径不覆盖原稿以外的东西，所以这里只判「是否压破」，
     * 不重试——再审一轮读的还是同一份问题清单，交给调用方的去重逻辑判断即可。
     *
     * @param candidate 模型交回的整稿
     * @param planned   本轮冻结的策划与格式
     * @param original  修订前的稿件；压破下限时原样返回它
     * @param beforeSha 修订前的稿件指纹，只用于日志定位
     * @return 合规的候选稿；压破篇幅下限时返回原稿
     */
    static JsonNode guardWholeDraftFloor(JsonNode candidate, PlanStage planned, JsonNode original, String beforeSha) {
        if (!(candidate instanceof ObjectNode) || !candidate.path("paragraphs").isArray()) return original;
        int floor = floorOf(planned);
        int from = bodyChars(original);
        int to = bodyChars(candidate);
        if (to >= floor || to >= from) return candidate;
        log.info("图文整稿优化会压破篇幅下限，放弃本轮 before={} after={} min={} draftSha={}",
            from, to, floor, beforeSha);
        return original;
    }

    /** 本轮允许的最小正文长度；格式不明时退回默认档案。 */
    private static int floorOf(PlanStage planned) {
        ArticleFormatProfile format = planned.format() == null ? ArticleFormatProfile.standard() : planned.format();
        // 与结构闸同源：段数按卡数收窄，字数仍取 body_target 浮动带。
        return format.limitsFor(planned.plan().path("body_target").asInt(0),
            cardsOf(planned.plan())).minBody();
    }

    /** 正文总字数（去掉段首尾空白），用于判断修订是否把整篇压到结构闸以下。 */
    static int bodyChars(JsonNode draft) {
        int total = 0;
        for (JsonNode part : draft.path("paragraphs")) {
            total += ArticleQualityGate.codePoints(part.path("text").asString("").strip());
        }
        return total;
    }

    static boolean hasTarget(List<ReviewTarget> targets, int paragraph) {
        return targets.stream().anyMatch(target -> target.paragraph() == paragraph);
    }

    /** 把 V2 无据 Claim 按块号映射成单段修复目标；块级覆盖 Claim 属于覆盖指标，不驱动改写。 */
    static List<ReviewTarget> v2RepairTargets(ArticleClaimCompiler.Compiled compiled) {
        if (compiled == null || compiled.pass() || compiled.ledger() == null) return List.of();
        var targets = new ArrayList<ReviewTarget>();
        for (ArticleClaim claim : compiled.ledger().claims()) {
            if (claim.supported() || ArticleClaim.TYPE_BLOCK_COVERAGE.equals(claim.type())) continue;
            var matcher = BLOCK_PARAGRAPH.matcher(claim.blockId());
            if (!matcher.matches()) continue;
            int paragraph = Integer.parseInt(matcher.group(1));
            if (hasTarget(targets, paragraph)) continue;
            String reason = "V2 无据 Claim「" + claim.text() + "」"
                + (claim.issue().isBlank() ? "" : "（" + claim.issue() + "）")
                + "；删除该主张，或改成本段证据卡能支持的说法，不要新增事实";
            targets.add(new ReviewTarget(paragraph, truncatedReason(reason)));
            if (targets.size() >= 4) break;
        }
        return targets;
    }

    static String truncatedReason(String value) {
        return value.length() > 240 ? value.substring(0, 240) : value;
    }

    LocalRepair repairReviewTargets(JsonNode draft, PlanStage planned,
                                            List<ReviewTarget> reviewTargets, Set<RepairTarget> previousTargets,
                                            ModelBudget budget) {
        if (!(draft instanceof ObjectNode original)) {
            throw localRepairStopped("初稿不可用于单段修订");
        }
        List<ObjectNode> inputs = new ArrayList<>();
        Set<RepairTarget> targets = new LinkedHashSet<>();
        for (ReviewTarget target : reviewTargets) {
            int paragraph = repairParagraph(draft, target.paragraph());
            inputs.add(paragraphRepairInput(draft, planned, paragraph, target.reason()));
            targets.add(new RepairTarget(paragraph, ArticleQualityGate.normalize(target.reason()), null));
        }
        requireRepairProgress(targets, previousTargets);
        ObjectNode candidate = original.deepCopy();
        for (ObjectNode input : inputs) {
            int paragraph = input.path("paragraph").asInt();
            String after = rewriteParagraph(planned, input, budget);
            ((ObjectNode) candidate.path("paragraphs").get(paragraph - 1)).put("text", after);
        }
        if (breachesFloor(planned, original, candidate, "审稿")) return new LocalRepair(original, "EDITORIAL", targets);
        return new LocalRepair(candidate, "EDITORIAL", targets);
    }

    String rewriteNumberSentence(int paragraph, String sentence, String quote, ModelBudget budget) {
        var input = JSON.createObjectNode().put("paragraph", paragraph).put("sentence", sentence).put("evidence_quote", quote);
        NumericTokens.unsupported(sentence, quote).forEach(input.putArray("unsupported_numbers")::add);
        JsonNode output = model.call(LOCAL_NUMBER_REPAIR_SYSTEM, input.toString(), budget);
        String after = repairText(output.path("text")).strip();
        if (!output.isObject() || output.size() != 1 || after.isBlank()
            || !wholeSentenceAt(after, 0, after)
            || ArticleQualityGate.normalize(sentence).equals(ArticleQualityGate.normalize(after))) {
            throw localRepairStopped("第 " + paragraph + " 段未返回有变化的完整单句");
        }
        var unsupported = NumericTokens.unsupported(after, quote);
        if (!unsupported.isEmpty()) {
            throw localRepairStopped("第 " + paragraph + " 段修订后仍有无依据数字「" + String.join("、", unsupported) + "」");
        }
        return after;
    }

    static ObjectNode applySentencePatches(ObjectNode candidate, List<SentencePatch> patches) {
        patches.sort(Comparator.comparingInt(SentencePatch::start).reversed());
        for (SentencePatch patch : patches) {
            var part = (ObjectNode) candidate.path("paragraphs").get(patch.paragraph() - 1);
            String text = part.path("text").asString();
            String revised = text.substring(0, patch.start()) + patch.replacement() + text.substring(patch.end());
            if (!wholeSentenceAt(revised, patch.start(), patch.replacement())) {
                throw localRepairStopped("第 " + patch.paragraph() + " 段替换句破坏了相邻句边界");
            }
            part.put("text", revised);
        }
        return candidate;
    }

    static String draftFingerprint(JsonNode draft) {
        return DigestUtil.sha256Hex(ArticleQualityGate.normalize(draft.toString()));
    }

    /** 段落绑定的证据卡序号；短段结构下一张卡可展开多段，卡号来自段落自身，缺失时退到段号。 */
    static int cardIndex(JsonNode paragraphs, int paragraph) {
        if (paragraphs == null || !paragraphs.isArray() || paragraph < 1 || paragraph > paragraphs.size()) return paragraph;
        int card = paragraphs.get(paragraph - 1).path("card").asInt(0);
        return card > 0 ? card : paragraph;
    }

    static String cardQuote(JsonNode plan, int card) {
        return plan.path("evidence_cards").path(card - 1).path("quote").asString("");
    }

    static EvidenceSpan locateRepairEvidence(List<String> frozenSources, String quote, int paragraph) {
        int length = ArticleQualityGate.codePoints(quote);
        EvidenceSpan match = null;
        if (!quote.isBlank() && length >= 12 && length <= 80) {
            for (int i = 0; i < frozenSources.size(); i++) {
                String source = frozenSources.get(i);
                int start = source.indexOf(quote);
                if (start < 0) continue;
                if (match != null || source.lastIndexOf(quote) != start) {
                    throw localRepairStopped("第 " + paragraph + " 段原文引证定位不唯一");
                }
                match = new EvidenceSpan(i, start, start + quote.length());
            }
        }
        if (match == null) {
            throw localRepairStopped("第 " + paragraph + " 段原文引证缺失、过短或过长");
        }
        return match;
    }

    static LocalRepair repairTitle(JsonNode draft, PlanStage planned, Set<String> seenTitles) {
        if (!(draft instanceof ObjectNode original)) {
            throw localRepairStopped("初稿不是可修订对象");
        }
        var titles = planned.plan().path("title_candidates");
        if (!titles.isArray() || titles.isEmpty()) {
            throw localRepairStopped("策划没有可替换的标题候选");
        }
        JsonNode pick = null;
        for (JsonNode item : titles) {
            String text = item.path("text").asString("").strip();
            int length = ArticleQualityGate.codePoints(text);
            // 标题数字必须逐字出现在原文：结构闸会拒，而它不在单段修订的重试范围内，
            // 选中一个取整/换算的候选就直接终止整轮。这里先筛掉，继续找下一个合规候选。
            if (text.isBlank() || seenTitles.contains(ArticleQualityGate.normalize(text)) || length < 18 || length > 30
                || !TITLE_FORMULAS.contains(item.path("formula").asString(""))
                || !ArticleQualityGate.supportsQuote(planned.source(), item.path("evidence_quote").asString(""))
                || !NumericTokens.unsupported(text, planned.source()).isEmpty()) {
                continue;
            }
            pick = item;
            break;
        }
        if (pick == null) throw localRepairStopped("没有可替代且引文可定位的标题候选");
        String next = pick.path("text").asString("").strip();
        Set<RepairTarget> targets = Set.of(new RepairTarget(0, ArticleQualityGate.normalize(next), null));
        ObjectNode candidate = original.deepCopy();
        candidate.put("title", next);
        if (candidate.has("title_formula")) candidate.put("title_formula", pick.path("formula").asString(""));
        return new LocalRepair(candidate, "TITLE", targets);
    }

    static boolean hasHardBlock(ArticleQualityGate.Report report) {
        return report != null && !report.pass() && !report.hardViolations().isEmpty();
    }

    /** 整稿编辑兜底只处理句长/可读性类扣分；hook 太差需要重策划开头，不在这里猜。 */
    static boolean editorialWholeDraftEligible(JsonNode review) {
        int hook = review.path("quality").path("hook").asInt(-1);
        return hook >= 0 && Math.min(10, hook) >= 6;
    }

    static void requireRepairProgress(Set<RepairTarget> targets, Set<RepairTarget> previousTargets) {
        if (!previousTargets.isEmpty() && previousTargets.stream().allMatch(previous ->
            targets.stream().anyMatch(previous::sameBlocker))) {
            throw localRepairStopped("上轮修订的阻断项仍未解除");
        }
    }

    static int repairParagraph(JsonNode draft, JsonNode number) {
        return repairParagraph(draft, number.isIntegralNumber() && number.canConvertToInt() ? number.asInt() : 0);
    }

    static int repairParagraph(JsonNode draft, int paragraph) {
        JsonNode parts = draft.path("paragraphs");
        if (!parts.isArray() || paragraph < 1 || paragraph > parts.size()) {
            throw localRepairStopped("缺少合法的正文段号");
        }
        JsonNode part = parts.get(paragraph - 1);
        // 卡号只要求落在冻结卡范围内：短段结构下多段共用一张卡，不再要求段号等于卡号。
        if (!part.isObject() || part.path("card").asInt(0) < 1 || repairText(part.path("text")).isBlank()) {
            throw localRepairStopped("第 " + paragraph + " 段未绑定证据卡或正文");
        }
        return paragraph;
    }

    static String repairText(JsonNode node) {
        return node.isString() ? node.asString() : "";
    }

    static int uniqueOffset(String text, String match) {
        int start = match.isBlank() ? -1 : text.indexOf(match);
        return start >= 0 && start == text.lastIndexOf(match) ? start : -1;
    }

    static boolean wholeSentenceAt(String text, int offset, String sentence) {
        if (offset < 0 || sentence.isBlank() || sentence.indexOf('\n') >= 0 || sentence.indexOf('\r') >= 0) return false;
        BreakIterator boundary = BreakIterator.getSentenceInstance(Locale.CHINESE);
        boundary.setText(text);
        for (int start = boundary.first(), end = boundary.next(); end != BreakIterator.DONE;
             start = end, end = boundary.next()) {
            if (offset >= start && offset < end) return sentence.equals(text.substring(start, end).strip());
        }
        return false;
    }

    static HeronBusinessException localRepairStopped(String reason) {
        return denied("article_auto_local_repair", reason);
    }

    static final int MAX_SENTENCE_CHARS = 65;
    static final int MAX_PARAGRAPH_AVERAGE = 34;
    static final int POLISH_TARGETS = 4;

    /**
     * 成稿已过闸后的一次润色：句长过长的段落与审稿 polish 里定位到段落的建议，转成单段修订。
     * 润色稿必须重新通过事实审核、质量闸和 V2 门禁才采用，否则保留原过线稿。
     */
    Refined refinePassingDraft(JsonNode draft, JsonNode review, ArticleQualityGate.Report report,
                                       PlanStage planned, String source,
                                       String modelSource, Map<Integer, List<ArticleImageSources.Candidate>> offers,
                                       String provider, String title, NewsArticleBody evidence,
                                       ArticleFormatProfile format, ModelBudget budget, ArrayNode localRepairs) {
        return refinePassingDraft(draft, review, report, planned, source, modelSource, offers, provider, null,
            title, evidence, format, budget, localRepairs);
    }

    /** 带知识链的整稿润色：段落按用途选图，润色后重新装配时仍走同两条链。 */
    Refined refinePassingDraft(JsonNode draft, JsonNode review, ArticleQualityGate.Report report,
                                       PlanStage planned, String source,
                                       String modelSource, Map<Integer, List<ArticleImageSources.Candidate>> offers,
                                       String provider, String knowledgeProvider, String title, NewsArticleBody evidence,
                                       ArticleFormatProfile format, ModelBudget budget, ArrayNode localRepairs) {
        return refinePassingDraft(draft, review, report, planned, source, modelSource, offers, provider,
            knowledgeProvider, false, title, evidence, format, budget, localRepairs);
    }

    /** 带知识链与整篇默认的整稿润色：润色后重新装配时沿用同一套段落分流规则。 */
    Refined refinePassingDraft(JsonNode draft, JsonNode review, ArticleQualityGate.Report report,
                                       PlanStage planned, String source,
                                       String modelSource, Map<Integer, List<ArticleImageSources.Candidate>> offers,
                                       String provider, String knowledgeProvider, boolean knowledgeDefault,
                                       String title, NewsArticleBody evidence,
                                       ArticleFormatProfile format, ModelBudget budget, ArrayNode localRepairs) {
        JsonNode plan = planned.plan();
        // 只有整篇句长落在最差档时才值得逐段拆句；0.6 档已经可读，不为它多花一次模型往返。
        boolean rhythm = report.checks().stream()
            .anyMatch(check -> "sentence_length".equals(check.id()) && check.value() == 0);
        List<ReviewTarget> targets = new ArrayList<>(rhythm ? rhythmTargets(draft) : List.of());
        for (ReviewTarget target : polishTargets(review)) {
            if (targets.size() >= POLISH_TARGETS) break;
            if (!hasTarget(targets, target.paragraph())) targets.add(target);
        }
        if (targets.isEmpty()) return null;
        String beforeSha = DigestUtil.sha256Hex(draft.toString());
        try {
            LocalRepair repair = repairReviewTargets(draft, planned, targets, Set.of(), budget);
            rejectDraftShape(repair.draft(), plan, source, format);
            if (draftFingerprint(repair.draft()).equals(draftFingerprint(draft))) return null;
            JsonNode nextReview = model.call(localReviewSystem(format), JSON.writeValueAsString(Map.of(
                "body", modelSource, "brief", plan, "draft", repair.draft(), "offers", offersPayload(offers))), budget);
            if (!nextReview.path("pass").isBoolean() || !nextReview.path("pass").asBoolean()
                || !nextReview.path("fact_findings").isEmpty()) {
                log.info("成稿润色未采用：复审未通过 draftSha={}", beforeSha);
                return null;
            }
            DraftResult nextResult = visuals.materialize(repair.draft(), plan, nextReview, source, offers, provider,
                knowledgeProvider, knowledgeDefault, format);
            var nextReport = quality.evaluate(nextResult.article(), plan, source, nextReview, title,
                format.limitsFor(plan.path("body_target").asInt(0), cardsOf(plan)), format.gate());
            var nextCompiled = compiler.compile(evidence.url(), source, nextResult.article(), plan,
                v2Options(format, plan));
            if (!nextReport.pass() || !nextCompiled.pass()) {
                log.info("成稿润色未采用：复审后未过闸 report={} v2={}",
                    nextReport.summary(), nextCompiled.gate().summary());
                return null;
            }
            recordLocalRepair(localRepairs, repairRounds + 1, beforeSha,
                new LocalRepair(repair.draft(), "POLISH", repair.targets()));
            return new Refined(repair.draft(), nextReview, nextResult, nextReport, nextCompiled);
        } catch (HeronBusinessException e) {
            log.info("成稿润色未采用 reason={}", e.getMessage());
            return null;
        }
    }

    /**
     * 最长句超过最差档边界的段落，转成“只拆句、不改事实”的单段修订目标；先修最长的那几段。
     *
     * <p>只按最长句判定：平均句长偏高在短段结构里很常见，逐段返工既贵又会把正常段落改乱。</p>
     */
    static List<ReviewTarget> rhythmTargets(JsonNode draft) {
        var candidates = new ArrayList<Map.Entry<ReviewTarget, Integer>>();
        var paragraphs = draft.path("paragraphs");
        for (int i = 0; i < paragraphs.size(); i++) {
            List<Integer> lengths = ArticleQualityGate.sentenceLengths(paragraphs.get(i).path("text").asString(""));
            if (lengths.isEmpty()) continue;
            int max = lengths.stream().mapToInt(Integer::intValue).max().orElse(0);
            if (max <= MAX_SENTENCE_CHARS) continue;
            int average = (int) Math.round(lengths.stream().mapToInt(Integer::intValue).average().orElse(0));
            String reason = "第 " + (i + 1) + " 段句长过长（平均 " + average + " 字，最长 " + max + " 字）："
                + "把长句拆成短句，一句只说一件事；不新增、不删除事实、数字和引语，不改变结论强度";
            candidates.add(Map.entry(new ReviewTarget(i + 1, truncatedReason(reason)), max));
        }
        candidates.sort(Map.Entry.<ReviewTarget, Integer>comparingByValue().reversed());
        return candidates.stream().limit(POLISH_TARGETS).map(Map.Entry::getKey).toList();
    }

    /** 审稿 polish 里以「第 N 段」开头的建议可以单独修一段；其余建议不猜位置。 */
    static List<ReviewTarget> polishTargets(JsonNode review) {
        var targets = new ArrayList<ReviewTarget>();
        if (review == null) return targets;
        for (JsonNode item : review.path("quality").path("polish")) {
            if (targets.size() >= POLISH_TARGETS) break;
            String value = item.isString() ? item.asString().strip() : "";
            var matcher = MUST_FIX_PARAGRAPH.matcher(value);
            if (!matcher.find()) continue;
            int paragraph = Integer.parseInt(matcher.group(1));
            if (hasTarget(targets, paragraph)) continue;
            targets.add(new ReviewTarget(paragraph, truncatedReason(
                "润色：" + value + "；只调整措辞、断句和节奏，不改事实、数字与结论")));
        }
        return targets;
    }

    record Refined(JsonNode draft, JsonNode review, DraftResult result,
                           ArticleQualityGate.Report report, ArticleClaimCompiler.Compiled compiled) { }

    static void recordLocalRepair(ArrayNode trace, int round, String beforeSha, LocalRepair repair) {
        String afterSha = DigestUtil.sha256Hex(repair.draft().toString());
        List<Integer> paragraphs = repair.targets().stream().map(RepairTarget::paragraph).distinct().sorted().toList();
        ObjectNode step = trace.addObject().put("round", round).put("kind", repair.kind())
            .put("beforeSha256", beforeSha).put("afterSha256", afterSha).put("visualResearched", false);
        var nodes = step.putArray("paragraphs");
        paragraphs.forEach(nodes::add);
        log.info("图文局部修订待复审 round={} kind={} paragraphs={} beforeSha={} afterSha={} visualResearched=false",
            round, repair.kind(), paragraphs, beforeSha, afterSha);
    }

    static Map<String, Object> repairPayload(String source, JsonNode plan, JsonNode draft, List<String> issues) {
        return repairPayload(source, plan, draft, issues, null);
    }

    static Map<String, Object> repairPayload(String source, JsonNode plan, JsonNode draft, List<String> issues,
                                                     JsonNode review) {
        var array = JSON.createArrayNode();
        issues.stream().filter(item -> item != null && !item.isBlank()).distinct().limit(12).forEach(array::add);
        var payload = new LinkedHashMap<String, Object>();
        payload.put("body", source);
        payload.put("brief", plan);
        payload.put("draft", draft);
        payload.put("issues", array);
        if (plan.path("evidence_cards").isArray()) {
            payload.put("evidence_cards", plan.path("evidence_cards"));
        }
        if (review != null) {
            if (review.path("paragraph_quotes").isArray()) {
                payload.put("paragraph_quotes", review.path("paragraph_quotes"));
            }
            if (review.path("fact_findings").isArray()) {
                payload.put("fact_findings", review.path("fact_findings"));
            }
        }
        return payload;
    }
}

