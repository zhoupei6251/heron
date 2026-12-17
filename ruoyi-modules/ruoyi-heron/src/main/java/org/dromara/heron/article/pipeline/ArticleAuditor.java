package org.dromara.heron.article.pipeline;

import cn.hutool.crypto.digest.DigestUtil;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.article.pipeline.ArticleRepairer.MergeTarget;
import org.dromara.heron.article.claim.ArticleClaimCompiler;
import org.dromara.heron.article.claim.ArticleClaimGate;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.image.IllustrationSource;
import org.dromara.heron.article.image.VisualImageSource;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.article.quality.ArticleVisualAudit;
import org.dromara.heron.article.workbench.ArticleVoiceService;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.dromara.heron.article.pipeline.ArticleAutoContent.DraftResult;
import org.dromara.heron.article.pipeline.ArticleAutoContent.LocalRepair;
import org.dromara.heron.article.pipeline.ArticleAutoContent.NumberGateException;
import org.dromara.heron.article.pipeline.ArticleAutoContent.PlanStage;
import org.dromara.heron.article.pipeline.ArticleAutoContent.RepairTarget;
import org.dromara.heron.article.pipeline.ArticleAutoContent.Result;
import org.dromara.heron.article.pipeline.ArticleAutoContent.ReviewTarget;
import org.dromara.heron.article.pipeline.ArticleAutoContent.VisualPlanner;
import org.dromara.heron.article.pipeline.ArticleDrafter.DraftParagraphException;
import org.dromara.heron.article.pipeline.ArticleModelCall.ModelBudget;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.MODEL;
import static org.dromara.heron.article.pipeline.ArticleDrafter.bodyGap;
import static org.dromara.heron.article.pipeline.ArticleDrafter.cardsOf;
import static org.dromara.heron.article.pipeline.ArticleDrafter.rejectDraftShape;
import static org.dromara.heron.article.pipeline.ArticleModelCall.JSON;
import static org.dromara.heron.article.pipeline.ArticleModelCall.denied;
import static org.dromara.heron.article.pipeline.ArticleModelCall.dump;
import static org.dromara.heron.article.pipeline.ArticlePlanner.titleScore;
import static org.dromara.heron.article.pipeline.ArticlePlanner.claimOptions;
import static org.dromara.heron.article.pipeline.ArticlePrompts.REPAIR_SYSTEM;
import static org.dromara.heron.article.pipeline.ArticlePrompts.formatAware;
import static org.dromara.heron.article.pipeline.ArticlePrompts.localReviewSystem;
import static org.dromara.heron.article.pipeline.ArticlePrompts.profileAware;
import static org.dromara.heron.article.pipeline.ArticlePrompts.reviewSystem;
import static org.dromara.heron.article.pipeline.ArticlePrompts.voiceAware;
import static org.dromara.heron.article.pipeline.ArticleRepairer.draftFingerprint;
import static org.dromara.heron.article.pipeline.ArticleRepairer.editorialWholeDraftEligible;
import static org.dromara.heron.article.pipeline.ArticleRepairer.hasHardBlock;
import static org.dromara.heron.article.pipeline.ArticleRepairer.localRepairStopped;
import static org.dromara.heron.article.pipeline.ArticleRepairer.localReviewTargets;
import static org.dromara.heron.article.pipeline.ArticleRepairer.deletionTargets;
import static org.dromara.heron.article.pipeline.ArticleRepairer.mergeParagraphs;
import static org.dromara.heron.article.pipeline.ArticleRepairer.polishTargets;
import static org.dromara.heron.article.pipeline.ArticleRepairer.mergeTarget;
import static org.dromara.heron.article.pipeline.ArticleRepairer.deleteParagraphs;
import static org.dromara.heron.article.pipeline.ArticleRepairer.recordLocalRepair;
import static org.dromara.heron.article.pipeline.ArticleRepairer.repairPayload;
import static org.dromara.heron.article.pipeline.ArticleRepairer.structuredReviewTargets;
import static org.dromara.heron.article.pipeline.ArticleRepairer.claimRepairTargets;
import static org.dromara.heron.article.pipeline.ArticleVisuals.offersPayload;
import lombok.extern.slf4j.Slf4j;

/**
 * 审稿阶段：事实/编辑审核、质量闸、Claim 编译与定向修复。
 *
 * <p>事实闸只认原文引文；编辑闸把“能发”和“有人愿意看”分开度量。
 * 修复轮次内搜图失败按配图闸回收，不当成模型故障。</p>
 */
@Slf4j(topic = "org.dromara.heron.article.pipeline.ArticleAutoContent")
final class ArticleAuditor {

    private final ArticleModelCall model;
    private final ArticleDrafter drafter;
    private final ArticleRepairer repairer;
    private final ArticleVisuals visuals;
    private final ArticleQualityGate quality;
    private final ArticleClaimCompiler compiler;
    private final int repairRounds;
    private final ArticleVoiceService voiceProfiles;
    private final ArticleClaimProperties claimPolicy;

    ArticleAuditor(ArticleModelCall model, ArticleImageSources images, IllustrationSource illustrations,
                   ArticleQualityGate quality, ArticleClaimCompiler compiler, int repairRounds,
                   ArticleVoiceService voiceProfiles, ArticleClaimProperties claimPolicy) {
        this(model, images, illustrations, null, quality, compiler, repairRounds, voiceProfiles, claimPolicy);
    }

    ArticleAuditor(ArticleModelCall model, ArticleImageSources images, IllustrationSource illustrations,
                   VisualImageSource visualImages, ArticleQualityGate quality, ArticleClaimCompiler compiler,
                   int repairRounds, ArticleVoiceService voiceProfiles, ArticleClaimProperties claimPolicy) {
        this.model = model;
        this.visuals = new ArticleVisuals(images, illustrations, visualImages);
        this.drafter = new ArticleDrafter(model, repairRounds, voiceProfiles);
        this.repairer = new ArticleRepairer(model, voiceProfiles);
        this.quality = quality;
        this.compiler = compiler;
        this.repairRounds = repairRounds;
        this.voiceProfiles = voiceProfiles;
        this.claimPolicy = claimPolicy;
    }

    private String voiceAware(String system, String account) {
        return ArticlePrompts.voiceAware(system, account, voiceProfiles);
    }

    private ArticleClaimGate.Options claimOptions(ArticleFormatProfile format, JsonNode plan) {
        return ArticlePlanner.claimOptions(format, claimPolicy, plan.path("body_target").asInt(0),
            ArticleDrafter.cardsOf(plan));
    }

    /**
     * 质量审核：事实/编辑审核、质量闸、Claim 编译与定向修复。
     *
     * <p>{@code visualPlanner} 由调用方提供：同一初稿复用已冻结候选，修复改动 image_query 时才重新搜图，
     * 避免审核阶段无条件重复图库调用。
     */
    /** 旧写稿入口保留原有整稿修复方式。 */
    Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                              VisualPlanner visualPlanner, String provider) {
        return auditStage(title, evidence, planned, draft, visualPlanner, provider, null, null);
    }

    Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                              VisualPlanner visualPlanner, String provider, List<String> frozenSources) {
        return auditStage(title, evidence, planned, draft, visualPlanner, provider, null, frozenSources);
    }

    /**
     * 带知识链的审核：历史、科学类段落按段落的 {@code image_role} 走知识链，其余段落走通用链。
     *
     * @param knowledgeProvider 知识链；空时全部段落都用通用链
     */
    Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                              VisualPlanner visualPlanner, String provider, String knowledgeProvider,
                              List<String> frozenSources) {
        return auditStage(title, evidence, planned, draft, visualPlanner, provider, knowledgeProvider, false,
            frozenSources);
    }

    /**
     * 带知识链与整篇默认的审核：知识类整篇默认走知识链，段落显式 {@code image_role} 仍可覆盖。
     *
     * @param knowledgeDefault 整篇默认走知识链（知识包/知识解释类文章）
     */
    Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                              VisualPlanner visualPlanner, String provider, String knowledgeProvider,
                              boolean knowledgeDefault, List<String> frozenSources) {
        // 六阶段才有冻结语料可做证据定位；旧整稿入口保持原修复方式。
        ArticleFactRepairLoop factLoop = frozenSources == null ? null : factRepairLoop(planned);
        try {
            return audit(title, evidence, planned, draft, visualPlanner, provider, knowledgeProvider,
                knowledgeDefault, frozenSources, factLoop);
        } catch (HeronBusinessException e) {
            // 修过事实再在别的闸停下，也要带出修复记录；错误码与原因保持原样。
            if (factLoop == null || !factLoop.started()) throw e;
            throw factLoop.closeWith(e);
        }
    }

    /** 修复规划与证据修订沿用冻结账号的表达要求，格式约束与整稿修复一致。 */
    private ArticleFactRepairLoop factRepairLoop(PlanStage planned) {
        ArticleFormatProfile format = planned.format() == null ? ArticleFormatProfile.standard() : planned.format();
        return new ArticleFactRepairLoop(model, styled(ArticlePrompts.FACT_REPAIR_PLAN_SYSTEM, planned, format),
            styled(ArticlePrompts.FACT_EVIDENCE_REPAIR_SYSTEM, planned, format));
    }

    private String styled(String system, PlanStage planned, ArticleFormatProfile format) {
        return formatAware(planned.profile() != null ? profileAware(system, planned.profile())
            : voiceAware(system, planned.account()), format);
    }

    private Result audit(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                         VisualPlanner visualPlanner, String provider, String knowledgeProvider,
                         boolean knowledgeDefault, List<String> frozenSources, ArticleFactRepairLoop factLoop) {
        JsonNode plan = planned.plan();
        String source = planned.source();
        String modelSource = planned.modelSource();
        ArticleFormatProfile format = planned.format() == null
            ? ArticleFormatProfile.standard() : planned.format();
        String repairSystem = formatAware(planned.profile() != null
            ? profileAware(REPAIR_SYSTEM, planned.profile()) : voiceAware(REPAIR_SYSTEM, planned.account()), format);
        Map<Integer, List<ArticleImageSources.Candidate>> offers = Map.of();
        DraftResult result = null;
        JsonNode review = null;
        ArticleQualityGate.Report report = null;
        ArticleVisualAudit.Report visualAudit = null;
        ArticleClaimCompiler.Compiled compiled = null;
        String failureCode = "article_auto_quality";
        ArrayNode localRepairs = frozenSources == null ? null : JSON.createArrayNode();
        // 一轮「审核 → 局部修订 → 复审」约 3-4 分钟；事实修复每轮另有规划与修订两次调用，
        // 3 轮事实修复加初审与润色约 13 次，留 3 次给数字、编辑类修订。
        ModelBudget budget = localRepairs == null ? null : new ModelBudget("quality.audit", 16, Duration.ofMinutes(40));
        Set<RepairTarget> previousTargets = Set.of();
        Set<String> seenCandidates = new HashSet<>();
        Set<String> seenTitles = new HashSet<>();
        // 无可定位段落的整体编辑问题按轮次整稿修订，受 repairRounds 与预算限流；同稿由 seenCandidates 拦截。

        for (int round = 0; round <= repairRounds; round++) {
            if (localRepairs != null) {
                seenCandidates.add(draftFingerprint(draft));
                seenTitles.add(ArticleQualityGate.normalize(draft.path("title").asString("")));
            }
            List<String> issues = new ArrayList<>();
            // 数字闸失败时由异常带回段号与无依据的数字；其他失败保持为空，不走数字修订。
            NumberGateException numberGate = null;
            // 审核判负但没有 fact_findings 时，可定位到单个正文段的 must_fix 转成修订目标。
            List<ReviewTarget> reviewTargets = null;
            boolean titleRejected = false;
            // 搜图放在修复循环内：检索词在图库没有候选时退回让写稿模型换词，而不是整篇报废。
            try {
                offers = visualPlanner.acquire(draft, provider, knowledgeProvider, knowledgeDefault);
            } catch (HeronBusinessException e) {
                if (!e.getCode().startsWith("article_auto_")) throw e;
                failureCode = e.getCode();
                issues.add(e.getMessage());
            }
            if (issues.isEmpty()) {
                review = model.call(localRepairs == null ? reviewSystem(format) : localReviewSystem(format),
                    JSON.writeValueAsString(Map.of(
                        "body", modelSource, "brief", plan, "draft", draft, "offers", offersPayload(offers))), budget);
                dump("review-" + round, review);

                if (!review.path("pass").isBoolean()) {
                    failureCode = "article_auto_review_rejected";
                    issues.add("内容审核：模型返回缺少 pass 字段，无法解析");
                } else if (localRepairs != null && review.path("pass").asBoolean()
                    && !review.path("fact_findings").isEmpty()) {
                    failureCode = "article_auto_review_rejected";
                    issues.add("事实审核结论与阻断项不一致");
                } else if (!review.path("pass").asBoolean()) {
                    failureCode = "article_auto_review_rejected";
                    issues.addAll(reviewIssues(review));
                    reviewTargets = localReviewTargets(review);
                    titleRejected = "title".equals(review.path("part").asString(""))
                        && review.path("fact_findings").isEmpty();
                } else {
                    try {
                        result = visuals.materialize(draft, plan, review, source, offers, provider, knowledgeProvider,
                            knowledgeDefault, format);
                        visualAudit = ArticleVisualAudit.inspect(result.imageMetrics());
                        if (!visualAudit.pass()) {
                            var first = visualAudit.findings().getFirst();
                            throw new HeronBusinessException(409, first.code(),
                                "配图体检闸：" + visualAudit.findings().stream()
                                    .map(ArticleVisualAudit.Finding::message).toList());
                        }
                        report = quality.evaluate(result.article(), plan, source, review, title,
                            format.limitsFor(plan.path("body_target").asInt(0), cardsOf(plan)), format.gate());
                        compiled = compiler.compile(evidence.url(), source, result.article(), plan,
                            claimOptions(format, plan));
                        if (report.pass() && compiled.pass()) break;
                        if (!report.pass()) {
                            failureCode = "article_auto_quality";
                            issues.add(report.summary());
                            issues.addAll(report.hardViolations());
                            issues.addAll(report.mustFix());
                            issues.addAll(report.repairHints());
                            // 编辑分未达线时把审稿的润色建议一并交给整稿修复，避免复述、元叙述和笔误拉高分。
                            JsonNode polish = review.path("quality").path("polish");
                            if (polish.isArray()) {
                                for (JsonNode item : polish) {
                                    if (item.isString() && !item.asString().isBlank()) issues.add(item.asString().strip());
                                }
                            }
                        }
                        if (!compiled.pass()) {
                            // 质量分过线但事实链断裂时，用独立错误码把“写得好”与“有依据”分开。
                            if (report.pass()) failureCode = "article_auto_claim_gate";
                            log.info("图文证据门禁未过 issues={}", compiled.gate().issues());
                            issues.add(compiled.gate().summary());
                            issues.addAll(compiled.gate().issues());
                            // 事实审核通过但 证据门禁报无据 Claim 时，review 不会给 fact_findings；
                            // 这里把无据 Claim 按 pN 块号映射回段落，交给单段修订，避免整节点停在“无阻断项”。
                            if (reviewTargets == null || reviewTargets.isEmpty()) {
                                reviewTargets = claimRepairTargets(compiled);
                            }
                        }
                    } catch (HeronBusinessException e) {
                        if (!e.getCode().startsWith("article_auto_")) throw e;
                        failureCode = e.getCode();
                        issues.add(e.getMessage());
                        issues.addAll(reviewIssues(review));
                        if (e instanceof NumberGateException number) {
                            numberGate = number;
                        }
                    }
                    if (reviewTargets == null) reviewTargets = localReviewTargets(review);
                }
            }

            if (issues.isEmpty()) issues.add("未通过发布前审核，但模型没有给出具体原因");
            String failure = "发布前闸：" + String.join("；", issues.stream().limit(6).toList());
            if (round == repairRounds) {
                if (localRepairs != null) {
                    log.info("图文局部修订停止 reason=budget_exhausted rounds={} gate={} draftSha={}",
                        round, failureCode, DigestUtil.sha256Hex(draft.toString()));
                }
                throw denied(failureCode, failure);
            }
            if (localRepairs != null) {
                String beforeSha = DigestUtil.sha256Hex(draft.toString());
                // 事实通过、只是编辑分或句长没过，且没有可单段定位的阻断：允许一次整稿定向修复。
                // hook 过低说明开头结构问题，不能靠一次整稿润色推断， weakest_paragraph 也不转成单段修订。
                // 审稿明确要求删并（「第 4-6 段：保留第 4 段」）而单段修订做不了：先按区间合并，再继续判定。
                MergeTarget merge = review == null ? null : mergeTarget(review);
                // 审稿点名「删去第 N 段」的复述段：整段删除，不让模型改写。
                List<Integer> deletions = review == null ? List.of() : deletionTargets(review);
                if (!deletions.isEmpty() && numberGate == null && !hasHardBlock(report)) {
                    JsonNode beforeDelete = draft;
                    JsonNode deleted = deleteParagraphs((ObjectNode) draft, deletions);
                    JsonNode deletedDraft = drafter.ensureDraftShape(deleted, planned, 2, repairSystem, budget);
                    rejectDraftShape(deletedDraft, plan, source, format);
                    if (seenCandidates.contains(draftFingerprint(deletedDraft))) {
                        throw localRepairStopped("删段后回到了已经审核过的候选稿");
                    }
                    log.info("图文按审稿删除复述段 round={} paragraphs={} draftSha={}",
                        round + 1, deletions, beforeSha);
                    draft = deletedDraft;
                    recordLocalRepair(localRepairs, round + 1, beforeSha,
                        new LocalRepair((ObjectNode) deletedDraft, "EDITORIAL",
                            deletions.stream().map(n -> new RepairTarget(n, "delete-paragraph", null))
                                .collect(java.util.stream.Collectors.toSet())));
                    dump("draft-review-" + round, draft);
                    result = null;
                    report = null;
                    compiled = null;
                    continue;
                }
                if (merge != null && numberGate == null && !hasHardBlock(report)) {
                    JsonNode merged = mergeParagraphs((ObjectNode) draft, merge);
                    JsonNode mergedDraft = drafter.ensureDraftShape(merged, planned, 2, repairSystem, budget);
                    rejectDraftShape(mergedDraft, plan, source, format);
                    if (seenCandidates.contains(draftFingerprint(mergedDraft))) {
                        throw localRepairStopped("删并后回到了已经审核过的候选稿");
                    }
                    log.info("图文按审稿删并段落 round={} range={}-{} keep={} draftSha={}",
                        round + 1, merge.from(), merge.to(), merge.keep(), beforeSha);
                    draft = mergedDraft;
                    recordLocalRepair(localRepairs, round + 1, beforeSha,
                        new LocalRepair((ObjectNode) mergedDraft, "EDITORIAL", Set.of(new RepairTarget(merge.keep() == 0 ? merge.from() : merge.keep(),
                            ArticleQualityGate.normalize(merge.reason()), null))));
                    dump("draft-review-" + round, draft);
                    result = null;
                    report = null;
                    compiled = null;
                    continue;
                }
                // 必须阻断项（must_fix / repair_targets）优先走自己的局部修复；润色只在没有阻断项时兜底。
                boolean hasBlocker = review != null && !review.path("quality").path("must_fix").isEmpty();
                List<ReviewTarget> polishEdits = review == null || report == null || report.pass()
                    || report.editorialScore() >= report.deterministicScore() || hasHardBlock(report)
                    || hasBlocker || (reviewTargets != null && !reviewTargets.isEmpty())
                    ? List.of() : polishTargets(review);
                if (!polishEdits.isEmpty() && numberGate == null) {
                    log.info("图文编辑分未过，按审稿建议单段修订 round={} targets={} draftSha={}",
                        round + 1, polishEdits.size(), beforeSha);
                    LocalRepair polished = repairer.repairReviewTargets(draft, planned, polishEdits,
                        previousTargets, budget);
                    rejectDraftShape(polished.draft(), plan, source, format);
                    if (seenCandidates.contains(draftFingerprint(polished.draft()))) {
                        throw localRepairStopped("润色修订回到了已经审核过的候选稿");
                    }
                    previousTargets = polished.targets();
                    draft = polished.draft();
                    recordLocalRepair(localRepairs, round + 1, beforeSha, polished);
                    dump("draft-review-" + round, draft);
                    result = null;
                    report = null;
                    compiled = null;
                    continue;
                }
                boolean hasFix = hasBlocker;
                // 编辑分差一点且审稿建议能定位到段：优先单段修订，不整稿重写（整稿容易压破篇幅下限）。
                if (review != null && (editorialWholeDraftEligible(review) || hasFix)
                    && numberGate == null && (reviewTargets == null || reviewTargets.isEmpty())
                    && polishEdits.isEmpty()
                    && !titleRejected && !hasHardBlock(report) && report != null && !report.pass()
                    && review.path("pass").asBoolean() && review.path("fact_findings").isEmpty()) {
                    log.info("图文编辑分未过，整稿定向修复 round={} combined={} draftSha={}",
                        round + 1, report.combinedScore(), beforeSha);
                    JsonNode beforeDraft = draft;
                    JsonNode rewritten = model.call(repairSystem,
                        JSON.writeValueAsString(repairPayload(modelSource, plan, draft, issues, review)), budget);
                    // 整稿优化最容易把段落改短：先按篇幅下限守住，再交给结构闸。
                    // 不守的话，模型交回一份合规但短了的稿子，结构闸只能拿修复轮次去补字数，补不上就整篇退稿。
                    draft = ArticleRepairer.guardWholeDraftFloor(rewritten, planned, beforeDraft, beforeSha);
                    if (seenCandidates.contains(draftFingerprint(draft))) {
                        throw denied(failureCode, "整稿修订没有有效修改，停止复审；" + failure);
                    }
                    draft = drafter.ensureDraftShape(draft, planned, 2, repairSystem, budget);
                    if (seenCandidates.contains(draftFingerprint(draft))) {
                        throw denied(failureCode, "结构修订没有有效修改，停止复审；" + failure);
                    }
                    recordLocalRepair(localRepairs, round + 1, beforeSha,
                        new LocalRepair((ObjectNode) draft, "EDITORIAL", Set.of()));
                    dump("draft-review-" + round, draft);
                    result = null;
                    report = null;
                    compiled = null;
                    continue;
                }
                LocalRepair repair;
                JsonNode repairCandidate = draft;
                try {
                    if (numberGate != null) {
                        repair = repairer.repairNumbers(draft, planned, numberGate, previousTargets, budget);
                    } else if (reviewTargets != null && !reviewTargets.isEmpty() && !hasHardBlock(report)) {
                        repair = repairer.repairReviewTargets(draft, planned, reviewTargets, previousTargets, budget);
                    } else if (titleRejected) {
                        repair = repairer.repairTitle(draft, planned, seenTitles);
                    } else if (factRejection(review)) {
                        // 事实判负走规划 → 证据修订 → 程序校验；但审稿标了证据不足又给了可定位到段的
                        // 局部修订目标时，优先按它删改无据句，避免本可删掉一句就被迫整篇终止。
                        List<ArticleAuditFinding> factFindings = ArticleAuditFinding.parse(review);
                        List<ReviewTarget> factTargets = structuredReviewTargets(review);
                        boolean repairableInsufficient = factFindings.stream().anyMatch(ArticleAuditFinding::evidenceInsufficient)
                            && factFindings.stream().filter(ArticleAuditFinding::evidenceInsufficient)
                                .allMatch(f -> factTargets.stream().anyMatch(t -> t.paragraph() == f.paragraph()));
                        if (repairableInsufficient) {
                            log.info("图文事实阻断标记证据不足，但审稿已给单段目标，转局部修订 round={} targets={}",
                                round + 1, factTargets.size());
                            repair = repairer.repairReviewTargets(draft, planned, factTargets, previousTargets, budget);
                        } else {
                            ObjectNode repaired = factLoop.repair(review, draft, planned, frozenSources, budget);
                            repair = new LocalRepair(repaired, "FACT", factLoop.lastTargets());
                        }
                    } else {
                        throw localRepairStopped("没有可定位到正文单句的事实阻断项");
                    }
                    repairCandidate = repair.draft();
                    rejectDraftShape(repairCandidate, plan, source, format);
                    if (seenCandidates.contains(draftFingerprint(repairCandidate))) {
                        throw localRepairStopped("修订回到了已经审核过的候选稿");
                    }
                } catch (HeronBusinessException e) {
                    if (e instanceof DraftParagraphException || "article_auto_contract".equals(e.getCode())) {
                        log.info("图文局部修订后成稿契约未过，再走进度修订 round={} code={} reason={}",
                            round + 1, e.getCode(), e.getMessage());
                        draft = drafter.ensureDraftShape(repairCandidate, planned, 2, repairSystem, budget);
                        continue;
                    }
                    log.info("图文局部修订停止 round={} gate={} reason={} detail={} draftSha={}",
                        round + 1, failureCode, e.getCode(), e.getMessage(), beforeSha);
                    if (!"article_auto_local_repair".equals(e.getCode())) throw e;
                    throw denied(failureCode, "局部修订停止：" + e.getMessage() + "；" + failure);
                }
                previousTargets = repair.targets();
                draft = repair.draft();
                recordLocalRepair(localRepairs, round + 1, beforeSha, repair);
                dump("draft-review-" + round, draft);
                result = null;
                report = null;
                compiled = null;
                continue;
            }
            log.info("图文第 {} 轮审核未过，进入定向修复 issues={} detail={}", round + 1, issues.size(), issues);
            List<String> repairIssues = new ArrayList<>(issues);
            if (issues.stream().anyMatch(item -> item.contains("正文") && item.contains("字"))) {
                repairIssues.add(bodyGap(draft, format, plan));
            }
            draft = model.call(repairSystem, JSON.writeValueAsString(repairPayload(modelSource, plan, draft, repairIssues, review)));
            draft = drafter.ensureDraftShape(draft, planned, 1, repairSystem, null);
            dump("draft-review-" + round, draft);
            result = null;
            report = null;
            compiled = null;
        }

        boolean claimBlocked = compiled == null || !compiled.pass();
        if (result == null || report == null || !report.pass() || claimBlocked) {
            String reason;
            if (report == null) {
                reason = "未生成可发布稿件";
            } else if (compiled == null) {
                reason = report.summary() + "；" + String.join("；", report.repairHints());
            } else {
                reason = report.summary() + "；" + compiled.gate().summary()
                    + "；" + String.join("；", report.repairHints());
            }
            throw denied("article_auto_quality", "爆款质量闸：" + reason);
        }
        if (budget != null) budget.remaining();
        // 达到准入后只保留编辑建议，冻结前仍由独立审稿模型全量核验。
        ObjectNode qualityReport = qualityReport(result.article(), plan, review, report, evidence, title, compiled,
            visualAudit);
        qualityReport.put("title_score", titleScore(draft.path("title").asString(""),
            draft.path("title_formula").asString(""), review.path("title_quote").asString(""), source));
        qualityReport.put("format_profile_id", format.id());
        qualityReport.put("format_profile_version", format.version());
        qualityReport.put("format_profile_hash", format.contentHash());
        if (localRepairs != null) {
            qualityReport.set("local_repairs", localRepairs);
            qualityReport.put("local_repair_stop", "content_gates_passed");
            qualityReport.put("polish_applied", false);
        }
        if (factLoop != null && factLoop.started()) {
            factLoop.passed();
            qualityReport.set("fact_repair", factLoop.trace());
        }
        if (planned.profile() != null) {
            qualityReport.put("account_profile_version", planned.profile().version());
            qualityReport.put("account_profile_hash", planned.profile().contentHash());
        }
        return new Result(result.article(), result.picks(), result.reviewQuote(), qualityReport, compiled, draft, offers);
    }

    /** 只有审稿判负且给出正文事实阻断时才进修复闭环；标题、配图类拒因另有处理。 */
    static boolean factRejection(JsonNode review) {
        return review != null && review.path("pass").isBoolean() && !review.path("pass").asBoolean()
            && !Set.of("title", "image").contains(review.path("part").asString(""))
            && review.path("fact_findings").isArray() && !review.path("fact_findings").isEmpty();
    }

    static List<String> reviewIssues(JsonNode review) {
        List<String> issues = new ArrayList<>();
        String part = label(review.path("part").asString("content"));
        String reason = review.path("reason").asString("");
        if (!reason.isBlank()) issues.add("事实审核未通过（" + part + "）：" + reason);
        var findings = review.path("fact_findings");
        if (findings.isArray()) {
            for (var finding : findings) {
                int paragraph = finding.path("paragraph").asInt(0);
                String draft = finding.path("draft").asString("").strip();
                String source = finding.path("source").asString("").strip();
                String fix = finding.path("fix").asString("").strip();
                if (paragraph > 0 && !draft.isBlank()) {
                    String item = "第 " + paragraph + " 段事实强度问题：草稿「" + draft + "」";
                    if (!source.isBlank()) item += "；原文「" + source + "」";
                    if (!fix.isBlank()) item += "；改为「" + fix + "」";
                    issues.add(item.length() > 300 ? item.substring(0, 300) : item);
                }
                if (issues.size() >= 8) break;
            }
        }
        var fixes = review.path("quality").path("must_fix");
        if (fixes.isArray()) {
            for (var fix : fixes) {
                String value = fix.isString() ? fix.asString() : fix.toString();
                if (!value.isBlank()) issues.add(value.length() > 220 ? value.substring(0, 220) : value);
                if (issues.size() >= 8) break;
            }
        }
        String comment = review.path("quality").path("comment").asString("");
        if (!comment.isBlank()) issues.add("编辑总评：" + comment);
        return issues;
    }

    static ObjectNode qualityReport(ObjectNode article, JsonNode plan, JsonNode review,
                                            ArticleQualityGate.Report report, NewsArticleBody evidence,
                                            String candidateTitle, ArticleClaimCompiler.Compiled compiled,
                                            ArticleVisualAudit.Report visualAudit) {
        var node = JSON.createObjectNode();
        node.put("schema", "heron-article-quality/1");
        node.put("generated_at", Instant.now().toString());
        node.put("model", MODEL);
        node.put("source_url", evidence.url());
        node.put("candidate_title", candidateTitle);
        node.put("title", article.path("title").asString(""));
        node.set("brief", plan);
        node.set("review", review);
        if (visualAudit != null) node.set("visual_audit", visualAudit.toJson());
        var scores = node.putObject("scores");
        scores.put("deterministic", report.deterministicScore());
        scores.put("editorial", report.editorialScore());
        scores.put("combined", report.combinedScore());
        scores.put("grade", report.grade());
        scores.put("excellent", report.pass() && "A".equals(report.grade()));
        scores.put("pass", report.pass());
        var dimensions = node.putObject("dimensions");
        report.dimensions().forEach(dimensions::put);
        var checks = node.putArray("checks");
        for (var check : report.checks()) {
            checks.addObject().put("id", check.id()).put("weight", check.weight())
                .put("value", check.value()).put("passed", check.value() >= 0.99)
                .put("hard", check.hard()).put("detail", check.detail());
        }
        var issues = node.putArray("issues");
        for (ArticleQualityGate.Issue issue : report.issues()) {
            issues.addObject().put("issueId", issue.issueId()).put("severity", issue.severity().name())
                .put("type", issue.type().name()).put("location", issue.location()).put("detail", issue.detail())
                .put("repairGoal", issue.repairGoal()).put("needsResearch", issue.needsResearch())
                .put("blocksPublish", issue.blocksPublish());
        }
        var hard = node.putArray("hard_violations");
        report.hardViolations().forEach(hard::add);
        var mustFix = node.putArray("must_fix");
        report.mustFix().forEach(mustFix::add);
        var hints = node.putArray("repair_hints");
        report.repairHints().forEach(hints::add);
        node.put("summary", report.summary());
        node.put("contract", "article-claim");
        if (compiled != null) {
            node.set("claim", compiled.qualitySummary());
            node.set("claim_audit", compiled.auditJson());
            node.set("evidence_snapshot", compiled.snapshotJson());
        }
        node.put("ai_generated", true);
        node.put("original", false);
        node.put("image_usage", "illustration");
        return node;
    }

    static String label(String part) {
        return switch (part) {
            case "title" -> "标题";
            case "paragraph" -> "正文";
            case "image" -> "配图";
            default -> "内容";
        };
    }
}

