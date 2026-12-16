package org.dromara.heron.article.pipeline;

import cn.hutool.crypto.digest.DigestUtil;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.article.claim.NumericTokens;
import org.dromara.heron.article.pipeline.ArticleAuditFinding.RepairStrategy;
import org.dromara.heron.article.pipeline.ArticleAuditFinding.ViolationType;
import org.dromara.heron.article.pipeline.ArticleAutoContent.PlanStage;
import org.dromara.heron.article.pipeline.ArticleAutoContent.RepairTarget;
import org.dromara.heron.article.pipeline.ArticleModelCall.ModelBudget;
import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import static org.dromara.heron.article.pipeline.ArticleModelCall.JSON;

/**
 * 事实审核判负后的修复闭环：结构化诊断 → 证据定位 → 修复规划 → 定点修复 → 程序校验 → 交回全文复审。
 *
 * <p>模型负责理解、规划和改写；本类只管状态机、轮次上限、证据定位和确定性校验。校验通过也不等于通过审核，
 * 候选稿必须回到 {@link ArticleAuditor} 重新走完整审核。一个实例对应一次 quality.audit，跨复审轮次记住
 * 每段用过的修复粒度：同一段复审后仍被判负就升一级，L3 之后仍不过即终止。</p>
 *
 * <p>每轮 = 一次规划 + 一次修订 + 一次校验，校验未过也计一轮，最多 {@value #MAX_ROUNDS} 轮。修订与原文一致、
 * 模型输出无效、证据不足都直接进入终态，不用同样的提示词再试。</p>
 */
@Slf4j(topic = "org.dromara.heron.article.pipeline.ArticleAutoContent")
final class ArticleFactRepairLoop {

    static final int MAX_ROUNDS = 3;
    static final String TRACE_SCHEMA = "heron-article-fact-repair/1";

    /** 无依据比较、排名和程度副词；只在证据里也出现时才允许保留。 */
    static final Pattern COMPARATIVE = Pattern.compile(
        "最(?:为)?(?:突出|重要|关键|主要|强|大|高|有效|明显|显著|快|多|核心)"
            + "|更(?:强|高|大|有效|明显|显著|突出|重要|快|多|具针对性|有针对性)"
            + "|比[^。！？；，、]{1,12}(?:更|还要)|远(?:超|高于|强于|大于)|首要|之最|无可替代");

    /** 把明确事实写虚的表达；原文本身这样写时才允许出现。 */
    static final Pattern UNCERTAIN = Pattern.compile(
        "无法(?:判断|确定|确认|得知)|难以(?:判断|确定|确认)|尚(?:不|未)(?:清楚|明确|确定)|不清楚|不确定"
            + "|未必|不一定|尚无定论|有待(?:确认|证实)|是否[^。！？；]{0,16}(?:不明|未知|无从)");

    private static final Pattern LATIN = Pattern.compile("[A-Za-z][A-Za-z0-9\\-]*");

    enum State {
        AUDIT_RUNNING, AUDIT_REJECTED, REPAIR_PLANNING, REPAIR_RUNNING, REPAIR_VALIDATING,
        REAUDIT_RUNNING, QUALITY_PASSED, REPAIR_EXHAUSTED, QUALITY_REJECTED
    }

    /** 进入终态的失败：错误码沿用审核闸，附带完整修复记录供落盘。 */
    static final class Terminal extends HeronBusinessException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;
        /** 取用时再生成：终态在轮次收尾（耗时、调用数）之前抛出，记录要包含收尾后的字段。 */
        private final transient java.util.function.Supplier<ObjectNode> trace;

        Terminal(String code, String message, java.util.function.Supplier<ObjectNode> trace) {
            super(409, code, message);
            this.trace = trace;
        }

        ObjectNode trace() {
            return trace.get();
        }
    }

    /** 一次修订提案：段号到新正文，以及模型自报的证据映射与未解决项。 */
    record Proposal(Map<Integer, String> patches, JsonNode mapping, JsonNode unresolved) { }

    private final ArticleModelCall model;
    private final String planSystem;
    private final String repairSystem;
    private final ArrayNode rounds = JSON.createArrayNode();
    /** 段落签名 → 下一次至少要用的粒度；复审仍判负或校验未过时抬高。 */
    private final Map<String, RepairStrategy> floors = new HashMap<>();
    /** 上一次被接受的修订用过的粒度；复审后同一段再出现就据此升级。 */
    private Map<String, RepairStrategy> lastApplied = Map.of();
    private Set<RepairTarget> lastTargets = Set.of();
    private int used;
    private State state = State.AUDIT_RUNNING;
    private String stopReason = "";

    ArticleFactRepairLoop(ArticleModelCall model, String planSystem, String repairSystem) {
        this.model = model;
        this.planSystem = planSystem;
        this.repairSystem = repairSystem;
    }

    State state() {
        return state;
    }

    /** 是否已经处理过事实判负；没处理过的审核不写修复记录。 */
    boolean started() {
        return state != State.AUDIT_RUNNING;
    }

    Set<RepairTarget> lastTargets() {
        return lastTargets;
    }

    /** 复审通过：终态 QUALITY_PASSED，记录随质量报告落库。 */
    void passed() {
        state = State.QUALITY_PASSED;
        stopReason = "content_gates_passed";
    }

    /** 修复之后在别的闸停下：保留原错误码与原因，只补上修复记录。 */
    Terminal closeWith(HeronBusinessException failure) {
        if (failure instanceof Terminal terminal) return terminal;
        state = State.QUALITY_REJECTED;
        stopReason = failure.getMessage();
        return new Terminal(failure.getCode(), failure.getMessage(), this::trace);
    }

    ObjectNode trace() {
        ObjectNode node = JSON.createObjectNode().put("schema", TRACE_SCHEMA).put("state", state.name())
            .put("rounds_used", used).put("max_rounds", MAX_ROUNDS).put("stop_reason", stopReason);
        node.set("rounds", rounds.deepCopy());
        return node;
    }

    /**
     * 处理一次事实判负，返回交给全文复审的候选稿；无法继续时抛 {@link Terminal}。
     */
    ObjectNode repair(JsonNode review, JsonNode draft, PlanStage planned, List<String> frozenSources,
                      ModelBudget budget) {
        state = State.AUDIT_REJECTED;
        List<ArticleAuditFinding> findings = ArticleAuditFinding.parse(review);
        if (!(draft instanceof ObjectNode original) || !draft.path("paragraphs").isArray()) {
            throw terminal(State.QUALITY_REJECTED, "初稿不可修订", findings);
        }
        if (findings.isEmpty()) {
            throw terminal(State.QUALITY_REJECTED, "审核判负但没有结构化事实阻断项", findings);
        }
        int size = draft.path("paragraphs").size();
        for (ArticleAuditFinding finding : findings) {
            if (finding.paragraph() < 1 || finding.paragraph() > size) {
                throw terminal(State.QUALITY_REJECTED, finding.issueId() + " 的段号 " + finding.paragraph()
                    + " 超出正文 1-" + size + " 段", findings);
            }
            if (finding.evidenceInsufficient()) {
                throw terminal(State.QUALITY_REJECTED, finding.label()
                    + "：审核标记原文证据不足，需要补充研究，不凭空改写", findings);
            }
        }
        escalateRecurring(findings);
        Map<String, String> located = new LinkedHashMap<>();
        for (ArticleAuditFinding finding : findings) {
            String quote = locate(frozenSources, finding.evidenceQuote());
            if (quote == null && finding.type().restoresFromEvidence()) {
                throw terminal(State.QUALITY_REJECTED, finding.label()
                    + "：需要按原文恢复，但审核引文无法在冻结语料中逐字定位，需要补充研究", findings);
            }
            if (quote != null) located.put(finding.issueId(), quote);
        }
        while (used < MAX_ROUNDS) {
            used++;
            ObjectNode round = rounds.addObject().put("round", used);
            long started = System.nanoTime();
            ArrayNode calls = round.putArray("model_calls");
            try {
                ObjectNode candidate = attempt(round, calls, findings, located, original, planned, frozenSources, budget);
                if (candidate != null) return candidate;
            } finally {
                round.put("elapsed_ms", (System.nanoTime() - started) / 1_000_000L);
                round.put("model_call_count", calls.size());
            }
        }
        throw terminal(State.REPAIR_EXHAUSTED, "已用满 " + MAX_ROUNDS + " 轮修复仍未通过程序校验", findings);
    }

    /** 一轮规划 + 修订 + 校验；校验通过返回候选稿，未通过返回 null 并抬高粒度。 */
    private ObjectNode attempt(ObjectNode round, ArrayNode calls, List<ArticleAuditFinding> findings,
                               Map<String, String> located, ObjectNode original, PlanStage planned,
                               List<String> frozenSources, ModelBudget budget) {
        ArrayNode states = round.putArray("states");
        var audit = round.putArray("audit_findings");
        findings.forEach(finding -> audit.add(finding.toJson()));
        round.set("before", texts(original));
        round.put("before_sha256", sha(original));
        JsonNode plan = planned.plan();
        var paragraphs = original.path("paragraphs");

        enter(State.REPAIR_PLANNING, states);
        ObjectNode planInput = planInput(findings, located, original, planned, frozenSources);
        JsonNode planOutput = call("repair_plan", planSystem, planInput, calls, budget);
        round.set("plan_output", planOutput);
        JsonNode research = planOutput.path("needs_research");
        if (research.isArray() && !research.isEmpty()) {
            throw terminal(State.QUALITY_REJECTED, "修复规划判定证据不足，需要补充研究："
                + truncate(research.toString(), 240), findings);
        }
        Map<String, RepairStrategy> strategies = new LinkedHashMap<>();
        Map<Integer, Set<String>> supplemental = new LinkedHashMap<>();
        Set<Integer> authorized = new TreeSet<>();
        ArrayNode normalized = round.putArray("plan");
        for (ArticleAuditFinding finding : findings) {
            JsonNode item = planItem(planOutput, finding);
            if (item == null) {
                throw terminal(State.QUALITY_REJECTED, "修复规划没有覆盖 " + finding.label(), findings);
            }
            if (item.path("needs_research").asBoolean(false)) {
                throw terminal(State.QUALITY_REJECTED, finding.label() + "：修复规划判定证据不足，需要补充研究（"
                    + truncate(item.path("diagnosis").asString(""), 120) + "）", findings);
            }
            RepairStrategy floor = floors.getOrDefault(finding.signature(), RepairStrategy.L1);
            RepairStrategy strategy = RepairStrategy.max(
                RepairStrategy.parse(item.path("strategy").asString(""), RepairStrategy.L1), floor);
            strategies.put(finding.issueId(), strategy);
            Set<Integer> scope = strategy == RepairStrategy.L3 ? section(paragraphs, finding.paragraph())
                : Set.of(finding.paragraph());
            authorized.addAll(scope);
            var quotes = new LinkedHashSet<String>();
            if (located.containsKey(finding.issueId())) quotes.add(located.get(finding.issueId()));
            var dropped = JSON.createArrayNode();
            for (JsonNode quote : item.path("evidence_quotes")) {
                String hit = locate(frozenSources, quote.asString(""));
                if (hit != null) quotes.add(hit);
                else dropped.add(quote.asString(""));
            }
            for (int paragraph : scope) supplemental.computeIfAbsent(paragraph, key -> new LinkedHashSet<>()).addAll(quotes);
            ObjectNode entry = normalized.addObject().put("issue_id", finding.issueId())
                .put("paragraph_id", finding.paragraph()).put("strategy", strategy.name())
                .put("minimum_strategy", floor.name())
                .put("diagnosis", item.path("diagnosis").asString(""))
                .put("action", item.path("action").asString(""));
            var scopeIds = entry.putArray("authorized_paragraph_ids");
            scope.forEach(scopeIds::add);
            var evidence = entry.putArray("evidence_quotes");
            quotes.forEach(evidence::add);
            if (!dropped.isEmpty()) entry.set("dropped_unlocatable_quotes", dropped);
        }
        var strategyNode = round.putObject("strategy");
        strategies.forEach((issue, strategy) -> strategyNode.put(issue, strategy.name()));

        enter(State.REPAIR_RUNNING, states);
        ObjectNode repairInput = repairInput(normalized, findings, authorized, supplemental, original, planned);
        JsonNode output = call("evidence_repair", repairSystem, repairInput, calls, budget);
        round.set("repair_output", output);

        enter(State.REPAIR_VALIDATING, states);
        Proposal proposal = proposal(output, findings);
        Map<Integer, String> changed = new LinkedHashMap<>();
        proposal.patches().forEach((paragraph, text) -> {
            String before = paragraph >= 1 && paragraph <= paragraphs.size()
                ? paragraphs.get(paragraph - 1).path("text").asString("") : "";
            if (!ArticleQualityGate.normalize(before).equals(ArticleQualityGate.normalize(text))) {
                changed.put(paragraph, text);
            }
        });
        if (changed.isEmpty()) {
            round.put("result", "NO_EFFECTIVE_CHANGE");
            throw terminal(State.QUALITY_REJECTED, "NO_EFFECTIVE_CHANGE：修复候选与原文一致，不再用同样的提示词重试", findings);
        }
        List<String> violations = validate(original, plan, planned.source(), frozenSources, findings, strategies,
            authorized, supplemental, new Proposal(changed, proposal.mapping(), proposal.unresolved()));
        var validation = round.putObject("validation").put("passed", violations.isEmpty());
        var violationNodes = validation.putArray("violations");
        violations.forEach(violationNodes::add);
        if (!violations.isEmpty()) {
            round.put("result", "REJECTED");
            log.info("图文事实修复候选未过程序校验 round={} strategies={} violations={}", used, strategies, violations);
            for (ArticleAuditFinding finding : findings) {
                RepairStrategy next = strategies.get(finding.issueId()).next();
                if (next == null) {
                    throw terminal(State.REPAIR_EXHAUSTED, finding.label() + " 已用到 L3 章节重写仍未通过校验："
                        + String.join("；", violations.stream().limit(3).toList()), findings);
                }
                floors.merge(finding.signature(), next, RepairStrategy::max);
            }
            return null;
        }

        ObjectNode candidate = original.deepCopy();
        var targets = new LinkedHashSet<RepairTarget>();
        changed.forEach((paragraph, text) -> {
            ObjectNode node = (ObjectNode) candidate.path("paragraphs").get(paragraph - 1);
            node.put("text", text.strip());
            String evidence = evidenceText(plan, paragraphs, paragraph, Set.of());
            // 只把卡外的新引文补登到本段，复审和成稿闸据此认定这段的证据范围。
            var registered = new LinkedHashSet<String>();
            node.path("evidence_quotes").forEach(quote -> registered.add(quote.asString("")));
            for (String quote : supplemental.getOrDefault(paragraph, Set.of())) {
                if (!ArticleQualityGate.containsQuote(evidence, quote)) registered.add(quote);
            }
            registered.removeIf(String::isBlank);
            if (!registered.isEmpty()) {
                var quotes = node.putArray("evidence_quotes");
                registered.forEach(quotes::add);
            }
            targets.add(new RepairTarget(paragraph, ArticleQualityGate.normalize(text), null));
        });
        round.put("result", "ACCEPTED");
        round.set("after", texts(candidate));
        round.put("after_sha256", sha(candidate));
        var ids = round.putArray("changed_paragraph_ids");
        changed.keySet().forEach(ids::add);
        round.put("changes_summary", output.path("changes_summary").asString(""));
        var applied = new HashMap<String, RepairStrategy>();
        for (ArticleAuditFinding finding : findings) {
            applied.merge(finding.signature(), strategies.get(finding.issueId()), RepairStrategy::max);
        }
        lastApplied = Map.copyOf(applied);
        lastTargets = Set.copyOf(targets);
        enter(State.REAUDIT_RUNNING, states);
        log.info("图文事实修复待复审 round={} strategies={} paragraphs={} beforeSha={} afterSha={}",
            used, strategies, changed.keySet(), sha(original), sha(candidate));
        return candidate;
    }

    /** 复审后同一段仍被判负：上次用过的粒度升一级；L3 之后仍不过就终止。 */
    private void escalateRecurring(List<ArticleAuditFinding> findings) {
        for (ArticleAuditFinding finding : findings) {
            RepairStrategy previous = lastApplied.get(finding.signature());
            if (previous == null) continue;
            RepairStrategy next = previous.next();
            if (next == null) {
                throw terminal(State.REPAIR_EXHAUSTED, finding.label() + " 经 L3 章节重写后复审仍未解除", findings);
            }
            floors.merge(finding.signature(), next, RepairStrategy::max);
            log.info("图文事实修复升级 issue={} previous={} next={}", finding.label(), previous, next);
        }
    }

    private ObjectNode planInput(List<ArticleAuditFinding> findings, Map<String, String> located, ObjectNode draft,
                                 PlanStage planned, List<String> frozenSources) {
        JsonNode plan = planned.plan();
        var paragraphs = draft.path("paragraphs");
        ObjectNode input = JSON.createObjectNode().put("round", used).put("max_rounds", MAX_ROUNDS)
            .put("title", draft.path("title").asString(""))
            .put("promise", plan.path("promise").asString(""));
        input.set("paragraphs", outline(paragraphs));
        var issues = input.putArray("issues");
        for (ArticleAuditFinding finding : findings) {
            ObjectNode issue = finding.toJson();
            issues.add(issue);
            int paragraph = finding.paragraph();
            issue.put("minimum_strategy", floors.getOrDefault(finding.signature(), RepairStrategy.L1).name());
            issue.put("text", paragraphs.get(paragraph - 1).path("text").asString(""));
            issue.put("previous", paragraph > 1 ? paragraphs.get(paragraph - 2).path("text").asString("") : "");
            issue.put("next", paragraph < paragraphs.size() ? paragraphs.get(paragraph).path("text").asString("") : "");
            issue.set("evidence_card", card(plan, paragraphs, paragraph));
            issue.set("registered_evidence", arrayOrEmpty(paragraphs.get(paragraph - 1).path("evidence_quotes")));
            String quote = located.get(finding.issueId());
            issue.put("located_evidence", quote == null ? "" : quote);
            issue.put("source_context", quote == null ? "" : sourceContext(frozenSources, quote));
            var section = issue.putArray("section_paragraph_ids");
            section(paragraphs, paragraph).forEach(section::add);
        }
        input.set("previous_attempts", previousAttempts());
        return input;
    }

    private ObjectNode repairInput(ArrayNode plan, List<ArticleAuditFinding> findings, Set<Integer> authorized,
                                   Map<Integer, Set<String>> supplemental, ObjectNode draft, PlanStage planned) {
        var paragraphs = draft.path("paragraphs");
        JsonNode brief = planned.plan();
        ObjectNode input = JSON.createObjectNode().put("round", used)
            .put("title", draft.path("title").asString(""))
            .put("ending_question", brief.path("ending_question").asString(""))
            .put("last_paragraph_id", paragraphs.size());
        input.set("plan", plan);
        var issues = input.putArray("issues");
        findings.forEach(finding -> issues.add(finding.toJson()));
        var allowed = input.putArray("authorized_paragraphs");
        for (int paragraph : authorized) {
            ObjectNode node = allowed.addObject().put("paragraph_id", paragraph)
                .put("card", ArticleRepairer.cardIndex(paragraphs, paragraph))
                .put("text", paragraphs.get(paragraph - 1).path("text").asString(""))
                .put("previous", paragraph > 1 ? paragraphs.get(paragraph - 2).path("text").asString("") : "")
                .put("next", paragraph < paragraphs.size() ? paragraphs.get(paragraph).path("text").asString("") : "");
            node.set("evidence_card", card(brief, paragraphs, paragraph));
            var extra = node.putArray("supplementary_evidence");
            paragraphs.get(paragraph - 1).path("evidence_quotes").forEach(quote -> extra.add(quote.asString("")));
            supplemental.getOrDefault(paragraph, Set.of()).forEach(extra::add);
        }
        var constraints = input.putArray("constraints");
        constraints.add("只修改 authorized_paragraphs 中的段落，其余段落只读");
        constraints.add("事实只能来自本段 evidence_card 与 supplementary_evidence 的原文，不得引入其中没有的人物、数字、比较或因果");
        constraints.add("原文明确陈述的事实不得改写成无法判断、不清楚、未必或删掉主体");
        constraints.add("无依据的比较、排名和程度副词必须删除，不能换成同义比较");
        constraints.add("不得为了通过审核删除本段证据已经支持的数字和知识点");
        constraints.add("每段 30-200 字，第 1 段不超过 120 字；不改段序、card、image_query，最后一段保留 ending_question 原句");
        return input;
    }

    /** 同一问题已经试过什么、为什么没过：升级时给模型看，避免交回同样的改法。 */
    private ArrayNode previousAttempts() {
        var attempts = JSON.createArrayNode();
        for (JsonNode round : rounds) {
            if (!round.has("result")) continue;
            ObjectNode summary = attempts.addObject().put("round", round.path("round").asInt())
                .put("result", round.path("result").asString(""));
            summary.set("strategy", round.path("strategy").isObject()
                ? round.path("strategy").deepCopy() : JSON.createObjectNode());
            summary.set("violations", arrayOrEmpty(round.path("validation").path("violations")));
            summary.put("changes_summary", round.path("changes_summary").asString(""));
        }
        return attempts;
    }

    private Proposal proposal(JsonNode output, List<ArticleAuditFinding> findings) {
        if (!output.isObject()) {
            throw terminal(State.QUALITY_REJECTED, "修复模型输出不是 JSON 对象", findings);
        }
        if (output.path("no_effective_change").asBoolean(false)) {
            throw terminal(State.QUALITY_REJECTED, "NO_EFFECTIVE_CHANGE：修复模型自报没有有效修改（"
                + truncate(output.path("changes_summary").asString(""), 120) + "）", findings);
        }
        for (JsonNode item : output.path("unresolved_issues")) {
            if (item.path("needs_research").asBoolean(false)) {
                throw terminal(State.QUALITY_REJECTED, "修复模型判定证据不足，需要补充研究："
                    + item.path("issue_id").asString("") + " " + truncate(item.path("reason").asString(""), 120), findings);
            }
        }
        JsonNode patches = output.path("paragraph_patches");
        if (!patches.isArray()) {
            throw terminal(State.QUALITY_REJECTED, "修复模型输出无效：缺少 paragraph_patches", findings);
        }
        Map<Integer, String> result = new LinkedHashMap<>();
        for (JsonNode patch : patches) {
            JsonNode id = patch.path("paragraph_id");
            JsonNode text = patch.path("text");
            if (!id.isIntegralNumber() || !text.isString() || result.containsKey(id.asInt())) {
                throw terminal(State.QUALITY_REJECTED, "修复模型输出无效：paragraph_patches 需要不重复的 paragraph_id 与 text", findings);
            }
            result.put(id.asInt(), text.asString());
        }
        return new Proposal(result, output.path("source_evidence_mapping"), output.path("unresolved_issues"));
    }

    /**
     * 重新审核前的确定性校验：不替代独立审核，只拦住明显无效或越界的修订。
     *
     * @param proposal 只含正文确有变化的段落
     * @return 违规说明；为空表示可以交给全文复审
     */
    static List<String> validate(ObjectNode draft, JsonNode plan, String source, List<String> frozenSources,
                                 List<ArticleAuditFinding> findings, Map<String, RepairStrategy> strategies,
                                 Set<Integer> authorized, Map<Integer, Set<String>> supplemental, Proposal proposal) {
        var violations = new ArrayList<String>();
        var paragraphs = draft.path("paragraphs");
        for (var entry : proposal.patches().entrySet()) {
            int paragraph = entry.getKey();
            String text = entry.getValue().strip();
            if (!authorized.contains(paragraph)) {
                violations.add("UNAUTHORIZED_PARAGRAPH：第 " + paragraph + " 段不在本轮授权范围 " + authorized);
                continue;
            }
            if (text.isBlank()) {
                violations.add("EMPTY_PATCH：第 " + paragraph + " 段修订结果为空");
                continue;
            }
            String before = paragraphs.get(paragraph - 1).path("text").asString("");
            Set<String> extra = supplemental.getOrDefault(paragraph, Set.of());
            String evidence = evidenceText(plan, paragraphs, paragraph, extra);
            ObjectNode node = ((ObjectNode) paragraphs.get(paragraph - 1)).deepCopy();
            var quotes = node.putArray("evidence_quotes");
            paragraphs.get(paragraph - 1).path("evidence_quotes").forEach(quotes::add);
            extra.forEach(quotes::add);
            JsonNode card = ArticleDrafter.supplementedCard(card(plan, paragraphs, paragraph), node, source, paragraph);
            ArticleDrafter.paragraphTextIssues(paragraph, text, card, source)
                .forEach(issue -> violations.add("GATE：" + issue));
            for (String token : newLatin(text, before)) {
                if (!evidence.toLowerCase(Locale.ROOT).contains(token.toLowerCase(Locale.ROOT))) {
                    violations.add("UNMAPPED_FACT：第 " + paragraph + " 段新增「" + token + "」在本段证据中找不到");
                }
            }
            boolean comparisonIssue = has(findings, paragraph, ViolationType.UNSUPPORTED_COMPARISON)
                || has(findings, paragraph, ViolationType.FACT_STRENGTH_EXAGGERATION);
            Matcher comparative = COMPARATIVE.matcher(text);
            while (comparative.find()) {
                String phrase = comparative.group();
                if (evidence.contains(phrase)) continue;
                if (comparisonIssue || !before.contains(phrase)) {
                    violations.add("UNSUPPORTED_COMPARISON：第 " + paragraph + " 段「" + phrase + "」在本段证据中没有依据");
                }
            }
            if (findings.stream().anyMatch(f -> f.paragraph() == paragraph && f.type().restoresFromEvidence())) {
                Matcher uncertain = UNCERTAIN.matcher(text);
                while (uncertain.find()) {
                    if (!evidence.contains(uncertain.group())) {
                        violations.add("FALSE_UNCERTAINTY：第 " + paragraph + " 段仍写「" + uncertain.group()
                            + "」，原文对此有明确表述");
                    }
                }
            }
            for (String token : NumericTokens.extract(before)) {
                if (NumericTokens.supports(evidence, token) && !NumericTokens.supports(text, token)) {
                    violations.add("KNOWLEDGE_DROPPED：第 " + paragraph + " 段删掉了有据数字「" + token + "」");
                }
            }
            if (!mapped(proposal.mapping(), paragraph, evidence)) {
                violations.add("MISSING_EVIDENCE_MAPPING：第 " + paragraph
                    + " 段没有给出能在本段证据中逐字找到的 source_evidence_mapping");
            }
        }
        for (ArticleAuditFinding finding : findings) {
            int paragraph = finding.paragraph();
            String after = proposal.patches().get(paragraph);
            if (after == null) {
                violations.add("UNRESOLVED_ISSUE：" + finding.label() + " 所在段未修改");
                continue;
            }
            String claim = ArticleQualityGate.normalize(finding.actualClaim());
            if (finding.type().removesClaim() && claim.length() >= 6
                && ArticleQualityGate.normalize(after).contains(claim)) {
                violations.add("UNRESOLVED_ISSUE：" + finding.label() + " 的原句仍在正文中");
            }
            if (strategies.get(finding.issueId()) == RepairStrategy.L1) {
                String before = paragraphs.get(paragraph - 1).path("text").asString("");
                long problems = findings.stream().filter(f -> f.paragraph() == paragraph).count();
                long rewritten = ArticleRepairer.sentences(after).stream()
                    .filter(sentence -> !ArticleQualityGate.normalize(before).contains(ArticleQualityGate.normalize(sentence)))
                    .count();
                if (rewritten > problems + 1) {
                    violations.add("SCOPE_EXCEEDED：" + finding.label() + " 按 L1 只能改问题句，实际改写了 " + rewritten + " 句");
                }
            }
        }
        for (JsonNode item : proposal.unresolved()) {
            violations.add("UNRESOLVED_ISSUE：修复模型自报 " + item.path("issue_id").asString("?") + " 未解决："
                + truncate(item.path("reason").asString(""), 80));
        }
        return violations.stream().distinct().toList();
    }

    private static boolean has(List<ArticleAuditFinding> findings, int paragraph, ViolationType type) {
        return findings.stream().anyMatch(f -> f.paragraph() == paragraph && f.type() == type);
    }

    private static boolean mapped(JsonNode mapping, int paragraph, String evidence) {
        if (!mapping.isArray()) return false;
        for (JsonNode item : mapping) {
            if (item.path("paragraph_id").asInt(0) != paragraph) continue;
            String quote = item.path("evidence_quote").asString("").strip();
            if (ArticleQualityGate.codePoints(quote) >= 6 && ArticleQualityGate.containsQuote(evidence, quote)) return true;
        }
        return false;
    }

    /** 新正文里出现、旧正文里没有的拉丁词（型号、缩写、人名拼写）。 */
    private static Set<String> newLatin(String text, String before) {
        var tokens = new LinkedHashSet<String>();
        Matcher matcher = LATIN.matcher(text);
        String lower = before.toLowerCase(Locale.ROOT);
        while (matcher.find()) {
            String token = matcher.group().replaceAll("-+$", "");
            if (!token.isEmpty() && !lower.contains(token.toLowerCase(Locale.ROOT))) tokens.add(token);
        }
        return tokens;
    }

    /** 本段可用证据：卡的 claim 与 quote、已补登的引文和本轮新定位的引文。 */
    static String evidenceText(JsonNode plan, JsonNode paragraphs, int paragraph, Set<String> extra) {
        JsonNode card = card(plan, paragraphs, paragraph);
        var parts = new ArrayList<String>();
        // claim 只表示允许的最强断言，不算证据原文；未知缩写只能出现在逐字引文里。
        parts.add(card.path("quote").asString(""));
        paragraphs.get(paragraph - 1).path("evidence_quotes").forEach(quote -> parts.add(quote.asString("")));
        parts.addAll(extra);
        return String.join("\n", parts);
    }

    private static JsonNode card(JsonNode plan, JsonNode paragraphs, int paragraph) {
        return plan.path("evidence_cards").path(ArticleRepairer.cardIndex(paragraphs, paragraph) - 1);
    }

    /** L3 的授权范围：与问题段绑定同一张卡的连续段落。 */
    static Set<Integer> section(JsonNode paragraphs, int paragraph) {
        int card = ArticleRepairer.cardIndex(paragraphs, paragraph);
        int from = paragraph;
        int to = paragraph;
        while (from > 1 && ArticleRepairer.cardIndex(paragraphs, from - 1) == card) from--;
        while (to < paragraphs.size() && ArticleRepairer.cardIndex(paragraphs, to + 1) == card) to++;
        var range = new TreeSet<Integer>();
        for (int i = from; i <= to; i++) range.add(i);
        return range;
    }

    /** 引文在冻结语料中逐字出现才算证据；返回去掉首尾空白的引文，找不到返回 null。 */
    static String locate(List<String> frozenSources, String quote) {
        if (quote == null || frozenSources == null) return null;
        String value = quote.strip();
        int length = ArticleQualityGate.codePoints(value);
        if (length < 8 || length > 240) return null;
        for (String source : frozenSources) {
            if (source != null && ArticleQualityGate.containsQuote(source, value)) return value;
        }
        return null;
    }

    private static String sourceContext(List<String> frozenSources, String quote) {
        for (String source : frozenSources) {
            int at = source.indexOf(quote);
            if (at < 0) continue;
            return source.substring(Math.max(0, at - 160), Math.min(source.length(), at + quote.length() + 160));
        }
        return quote;
    }

    private static JsonNode planItem(JsonNode plan, ArticleAuditFinding finding) {
        JsonNode items = plan.path("items");
        if (!items.isArray()) return null;
        JsonNode byParagraph = null;
        int matches = 0;
        for (JsonNode item : items) {
            if (finding.issueId().equals(item.path("issue_id").asString(""))) return item;
            if (item.path("paragraph_id").asInt(0) == finding.paragraph()) {
                byParagraph = item;
                matches++;
            }
        }
        return matches == 1 ? byParagraph : null;
    }

    private JsonNode call(String purpose, String system, ObjectNode input, ArrayNode calls, ModelBudget budget) {
        String payload = input.toString();
        ObjectNode record = calls.addObject().put("purpose", purpose)
            .put("input_sha256", DigestUtil.sha256Hex(payload));
        long started = System.nanoTime();
        try {
            return model.call(system, payload, budget);
        } finally {
            record.put("elapsed_ms", (System.nanoTime() - started) / 1_000_000L);
        }
    }

    private void enter(State next, ArrayNode states) {
        state = next;
        states.add(next.name());
    }

    private Terminal terminal(State end, String reason, List<ArticleAuditFinding> findings) {
        state = end;
        stopReason = reason;
        if (!rounds.isEmpty()) {
            ObjectNode last = (ObjectNode) rounds.get(rounds.size() - 1);
            if (!last.has("result")) last.put("result", end.name());
            last.put("stop_reason", reason);
        }
        log.info("图文事实修复终态 state={} rounds={} reason={}", end, used, reason);
        String issues = String.join("；", findings.stream().limit(4)
            .map(f -> f.label() + "「" + truncate(f.actualClaim(), 60) + "」").toList());
        return new Terminal("article_auto_review_rejected", "事实修复终态 " + end + "：" + reason
            + (issues.isEmpty() ? "" : "；阻断项：" + issues), this::trace);
    }

    private static ArrayNode outline(JsonNode paragraphs) {
        var outline = JSON.createArrayNode();
        for (int i = 0; i < paragraphs.size(); i++) {
            outline.addObject().put("paragraph_id", i + 1)
                .put("card", ArticleRepairer.cardIndex(paragraphs, i + 1))
                .put("text", paragraphs.get(i).path("text").asString(""));
        }
        return outline;
    }

    private static ArrayNode arrayOrEmpty(JsonNode value) {
        return value.isArray() ? (ArrayNode) value.deepCopy() : JSON.createArrayNode();
    }

    private static ArrayNode texts(JsonNode draft) {
        var texts = JSON.createArrayNode();
        draft.path("paragraphs").forEach(paragraph -> texts.add(paragraph.path("text").asString("")));
        return texts;
    }

    private static String sha(JsonNode draft) {
        return DigestUtil.sha256Hex(draft.toString());
    }

    private static String truncate(String value, int max) {
        if (value == null) return "";
        return value.length() > max ? value.substring(0, max) + "…" : value;
    }
}
