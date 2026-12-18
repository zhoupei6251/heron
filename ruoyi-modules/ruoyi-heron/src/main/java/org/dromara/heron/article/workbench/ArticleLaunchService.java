package org.dromara.heron.article.workbench;

import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.quality.ArticleFormatSelector;
import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.article.pipeline.ArticleStageService;
import org.dromara.heron.article.strategy.ArticleTopicStrategy;
import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.article.workbench.ArticleProjectService;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.enums.ProductionStatus;
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 图文 启动入口：直接创建共享 Run 与阶段任务，不再经过 Video 的 7 段占位链。
 *
 * <p>输入在这里冻结：标题、正文地址、选择器、来源与归属账号。执行器只认这份输入，
 * 后续修改项目配置不会改变已排队 Run 的行为。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleLaunchService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_TITLE = 300;
    private static final int MAX_SELECTOR = 300;
    /** 通用图源链：场景、产品、生活类段落用。 */
    static final String DEFAULT_PROVIDER = "pixabay,commons,openverse";
    /** 知识图源链：历史、科学、人物、地图类段落与 knowledge_explainer 整篇用。 */
    static final String DEFAULT_KNOWLEDGE_PROVIDER = "commons,openverse,pixabay";

    private final HeronProductionTaskMapper tasks;
    private final HeronArticleProjectMapper projects;
    private final ArticleProjectService projectService;
    private final IRunTaskService runTasks;
    private final HeronRunTaskMapper stages;
    private final HeronArticleVersionMapper versions;
    private final ArticleArtifactService artifacts;
    /** 图源链校验；单测不注入时跳过。 */
    @Autowired(required = false)
    private ArticleImageSources images;

    @Transactional(rollbackFor = Exception.class)
    public Receipt create(long projectId, Command command, long actor) {
        HeronArticleProject project = requireIdle(projectId, actor);
        Command effective = command == null ? null : command.withTitle(
            command.title() == null || command.title().isBlank() ? project.getTitle() : command.title());
        validate(effective);
        validateImageChains(effective);
        return enqueue(project, inputJson(projectId, project, effective, actor), actor);
    }

    /** 同篇修订只接受段落文本。来源、证据卡、候选图只从已成功的同项目 图文任务恢复。 */
    @Transactional(rollbackFor = Exception.class)
    public Receipt rework(long projectId, long runId, long versionId, List<String> paragraphs, long actor) {
        HeronArticleProject project = requireIdle(projectId, actor);
        var run = tasks.selectById(runId);
        if (run == null || !ProductionBizType.article_line.name().equals(run.getBizType())
            || !ProductionStatus.succeeded.name().equals(run.getStatus())
            || !Objects.equals(run.getProjectId(), projectId) || !Objects.equals(run.getBizId(), projectId)
            || !Objects.equals(run.getVersionId(), versionId) || !Objects.equals(project.getLatestVersionId(), versionId)) {
            throw new HeronBusinessException(409, "article_rework_conflict", "只能修订本项目最新成功冻结的图文");
        }
        var version = versions.selectById(versionId);
        var audit = stages.byRunNode(runId, ArticleStageService.NODE_AUDIT);
        if (version == null || !Objects.equals(version.getProjectId(), projectId)
            || !Objects.equals(version.getProductionTaskId(), runId) || audit == null || audit.getOutputSnapshot() == null) {
            throw new HeronBusinessException(409, "article_rework_missing", "原稿或配图候选缺失，请重新生产");
        }
        var original = JSON.readTree(version.getContentSnapshot()).path("paragraphs");
        if (paragraphs == null || paragraphs.isEmpty() || paragraphs.size() > 64
            || !original.isArray() || original.size() != paragraphs.size()) {
            throw new HeronBusinessException(400, "article_rework_size", "请保留原稿段落数量与顺序");
        }
        ArrayNode edits = JSON.createArrayNode();
        boolean changed = false;
        for (int i = 0; i < paragraphs.size(); i++) {
            String text = Objects.toString(paragraphs.get(i), "").strip();
            int length = ArticleQualityGate.codePoints(text);
            int max = i == 0 ? ArticleQualityGate.LEAD_MAX : ArticleQualityGate.MAX_PARAGRAPH;
            if (length < ArticleQualityGate.MIN_PARAGRAPH || length > max) {
                throw new HeronBusinessException(400, "article_rework_length", "第 " + (i + 1)
                    + " 段应为 " + ArticleQualityGate.MIN_PARAGRAPH + "–" + max + " 字");
            }
            changed |= !text.equals(original.path(i).path("text").asString("").strip());
            edits.add(text);
        }
        if (!changed) throw new HeronBusinessException(400, "article_rework_unchanged", "请先修改需要修订的段落");
        ObjectNode input = (ObjectNode) JSON.readTree(run.getInputSnapshot());
        var output = JSON.readTree(audit.getOutputSnapshot());
        ObjectNode frozen;
        if (output.path("reworkBase") instanceof ObjectNode baseline) {
            frozen = baseline;
        } else {
            // 老稿没有单独冻结最终结构，只有能证明未删并、未换图的逐段修复才可沿用旧槽位。
            var visual = stages.byRunNode(runId, ArticleStageService.NODE_VISUAL);
            if (visual == null || visual.getOutputSnapshot() == null) throw alignmentConflict();
            frozen = (ObjectNode) JSON.readTree(visual.getOutputSnapshot());
            var quality = JSON.readTree(artifacts.read(output.path("qualityArtifactId").asLong()));
            if (!quality.path("local_repairs").isArray()) throw alignmentConflict();
            for (var repair : quality.path("local_repairs")) {
                if (!"FACT".equals(repair.path("kind").asString("")) || repair.path("visualResearched").asBoolean(true)
                    || !repair.path("paragraphs").isArray()) throw alignmentConflict();
            }
        }
        var draft = JSON.readTree(artifacts.read(frozen.path("draftArtifactId").asLong()));
        if (draft.path("paragraphs").size() != original.size()) throw alignmentConflict();
        frozen.put("previousVersionId", versionId).put("reworkActorId", actor).put("ownerId", project.getCreateBy());
        frozen.set("revisedParagraphs", edits);
        input.put("actorId", actor);
        input.set("rework", frozen);
        return enqueue(project, input.toString(), actor);
    }

    private static HeronBusinessException alignmentConflict() {
        return new HeronBusinessException(409, "article_rework_alignment", "原稿证据卡与成稿段落无法对齐，请重新生产");
    }

    /**
     * 从已失败 Run 恢复：逐项核对取证/策划/初稿/视觉候选的产物归属、类型与 SHA-256 后，
     * 把冻结节点输出放进新 Run 输入，跳过已成功的模型阶段。默认只复用初稿并重跑审核；
     * {@code reviseDraft=true} 时在复用策划与语料的基础上生成一次最小修订稿，不重做取证和策划。
     */
    @Transactional(rollbackFor = Exception.class)
    public Receipt resume(long projectId, long sourceRunId, boolean reviseDraft, long actor) {
        HeronArticleProject project = requireIdle(projectId, actor);
        HeronProductionTask source = tasks.selectById(sourceRunId);
        if (source == null || !ProductionBizType.article_line.name().equals(source.getBizType())
            || !Objects.equals(source.getProjectId(), projectId) || !Objects.equals(source.getBizId(), projectId)
            || source.getInputSnapshot() == null || source.getInputSnapshot().isBlank()) {
            throw new HeronBusinessException(409, "article_resume_missing", "只能从本项目已有图文 Run 恢复");
        }
        if (!ProductionStatus.failed.name().equals(source.getStatus())
            && !ProductionStatus.cancelled.name().equals(source.getStatus())) {
            throw new HeronBusinessException(409, "article_resume_conflict",
                "只能从已失败或已取消的图文 Run 恢复：当前状态 " + source.getStatus());
        }
        ObjectNode input;
        try {
            if (!(JSON.readTree(source.getInputSnapshot()) instanceof ObjectNode parsed)) {
                throw new IllegalArgumentException("not object");
            }
            input = parsed;
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "article_resume_invalid", "原 Run 输入快照不是合法 JSON 对象", e);
        }
        if (input.has("rework")) {
            throw new HeronBusinessException(409, "article_resume_conflict", "同篇修订 Run 不适用阶段恢复");
        }
        JsonNode research = succeededOutput(sourceRunId, ArticleStageService.NODE_RESEARCH);
        JsonNode plan = succeededOutput(sourceRunId, ArticleStageService.NODE_PLAN);
        JsonNode draft = succeededOutput(sourceRunId, ArticleStageService.NODE_DRAFT);
        JsonNode visual = succeededOutput(sourceRunId, ArticleStageService.NODE_VISUAL);
        verifyResume(projectId, research, plan, draft, visual);
        ObjectNode resume = JSON.createObjectNode();
        resume.set(ArticleStageService.NODE_RESEARCH, research);
        resume.set(ArticleStageService.NODE_PLAN, plan);
        resume.set(ArticleStageService.NODE_DRAFT, draft);
        resume.set(ArticleStageService.NODE_VISUAL, visual);
        if (reviseDraft) resume.put("reviseDraft", true);
        input.set("resume", resume);
        input.put("actorId", actor);
        log.info("图文 Run 恢复入队 projectId={} sourceRunId={} reviseDraft={} planArtifactId={} draftSha={}",
            projectId, sourceRunId, reviseDraft, plan.path("planArtifactId").asLong(0),
            shortened(draft.path("draftSha256").asString("")));
        return enqueue(project, input.toString(), actor);
    }

    private JsonNode succeededOutput(long runId, String nodeKey) {
        var stage = stages.byRunNode(runId, nodeKey);
        if (stage == null || !ProductionStatus.succeeded.name().equals(stage.getStatus())
            || stage.getOutputSnapshot() == null || stage.getOutputSnapshot().isBlank()) {
            throw new HeronBusinessException(409, "article_resume_missing", "恢复 Run 缺少已成功的阶段：" + nodeKey);
        }
        try {
            JsonNode node = JSON.readTree(stage.getOutputSnapshot());
            if (!node.isObject()) throw new IllegalArgumentException("not object");
            return node;
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "article_resume_invalid", "阶段输出不是合法 JSON：" + nodeKey, e);
        }
    }

    private void verifyResume(long projectId, JsonNode research, JsonNode plan, JsonNode draft, JsonNode visual) {
        String sourceType = SourceType.normalize(research.path("sourceType").asString(SourceType.NEWS));
        verifyResumeArtifact(projectId, research.path("sourceArtifactId").asLong(0),
            SourceType.isNews(sourceType) ? "RAW_SOURCE" : "RESEARCH_PACKAGE", "");
        verifyResumeArtifact(projectId, research.path("corpusArtifactId").asLong(0), "RESEARCH_CORPUS", "");
        verifyResumeArtifact(projectId, research.path("researchBriefArtifactId").asLong(0), "RESEARCH_BRIEF",
            research.path("researchBriefSha256").asString(""));
        long planId = plan.path("planArtifactId").asLong(0);
        String planSha = plan.path("planSha256").asString("");
        verifyResumeArtifact(projectId, planId, "PLAN", planSha);
        verifyResumeArtifact(projectId, draft.path("draftArtifactId").asLong(0), "DRAFT",
            draft.path("draftSha256").asString(""));
        verifyResumeArtifact(projectId, visual.path("draftArtifactId").asLong(0), "DRAFT",
            visual.path("draftSha256").asString(""));
        verifyResumeArtifact(projectId, visual.path("visualArtifactId").asLong(0), "VISUAL",
            visual.path("visualSha256").asString(""));
        if (draft.path("planArtifactId").asLong(0) != planId || !planSha.equals(draft.path("planSha256").asString(""))
            || (visual.path("planArtifactId").asLong(0) > 0 && visual.path("planArtifactId").asLong(0) != planId)
            || (!visual.path("planSha256").asString("").isBlank() && !planSha.equals(visual.path("planSha256").asString("")))
            || visual.path("draftArtifactId").asLong(0) != draft.path("draftArtifactId").asLong(0)
            || !visual.path("draftSha256").asString("").equals(draft.path("draftSha256").asString(""))
            || (plan.path("researchBriefArtifactId").asLong(0) > 0
                && plan.path("researchBriefArtifactId").asLong(0) != research.path("researchBriefArtifactId").asLong(0))
            || (draft.path("sourceArtifactId").asLong(0) > 0
                && draft.path("sourceArtifactId").asLong(0) != research.path("sourceArtifactId").asLong(0))) {
            throw new HeronBusinessException(409, "article_resume_mismatch", "恢复阶段之间的来源、策划或初稿谱系不一致");
        }
    }

    private void verifyResumeArtifact(long projectId, long artifactId, String kind, String expectedSha) {
        if (artifactId <= 0) {
            throw new HeronBusinessException(409, "article_resume_missing", "复用产物缺少 ID：" + kind);
        }
        var artifact = artifacts.get(artifactId);
        if (artifact == null || !Long.valueOf(projectId).equals(artifact.getProjectId()) || !kind.equals(artifact.getKind())
            || !"AVAILABLE".equals(artifact.getStatus())) {
            throw new HeronBusinessException(409, "article_resume_mismatch", "复用产物归属或类型不符：" + kind + "#" + artifactId);
        }
        String actual;
        try {
            actual = DigestUtil.sha256Hex(artifacts.read(artifactId));
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "article_resume_mismatch", "复用产物无法读取：" + kind + "#" + artifactId, e);
        }
        if (!actual.equals(artifact.getSha256())
            || (expectedSha != null && !expectedSha.isBlank() && !actual.equals(expectedSha))) {
            throw new HeronBusinessException(409, "article_resume_mismatch", "复用产物 SHA-256 不匹配：" + kind + "#" + artifactId);
        }
    }

    private static String shortened(String sha) {
        return sha == null || sha.length() <= 12 ? (sha == null ? "" : sha) : sha.substring(0, 12);
    }

    private HeronArticleProject requireIdle(long projectId, long actor) {
        // 行锁 + 锁后复核：两个请求同时启动同一项目时，后到者会等第一个提交后读到 RUNNING，
        // 而不是各自读到 DRAFT 后都创建 Run。权限在锁内重新判断，不绕过原有访问控制。
        HeronArticleProject project = projectService.lockForRun(projectId, actor, LoginHelper.isSuperAdmin(actor));
        if ("RUNNING".equals(project.getStatus())) {
            throw new HeronBusinessException(409, "article_project_busy", "图文项目已有 执行在途");
        }
        return project;
    }

    private Receipt enqueue(HeronArticleProject project, String inputJson, long actor) {
        long projectId = project.getId();
        String hash = DigestUtil.sha256Hex(inputJson);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        HeronProductionTask task = new HeronProductionTask();
        task.setId(IdUtil.getSnowflakeNextId());
        task.setBizType(ProductionBizType.article_line.name());
        task.setProjectType("ARTICLE");
        task.setBizId(projectId);
        task.setProjectId(projectId);
        // uk_task_version 按 (biz_type, version_id) 全局唯一；当前还没有独立版本表，
        // 用任务雪花 ID 占位，避免第二条 article_line Run 因固定 0 撞唯一键。
        task.setVersionId(task.getId());
        task.setOwnerId(project.getCreateBy());
        task.setActorId(actor);
        task.setRequestKey("article-line-" + task.getId());
        task.setRequestHash(hash);
        task.setInputHash(hash);
        task.setInputSnapshot(inputJson);
        task.setStatus(ProductionStatus.queued.name());
        task.setProgress(0);
        task.setAttemptNo(0);
        task.setCreateBy(actor);
        task.setUpdateBy(actor);
        task.setCreateTime(now);
        task.setUpdateTime(now);
        if (tasks.insert(task) != 1) {
            throw new HeronBusinessException(500, "article_run_insert", "图文 Run 写入失败");
        }
        runTasks.planPipelineTask(task);

        project.setStatus("RUNNING");
        project.setRevision(project.getRevision() == null ? 1 : project.getRevision() + 1);
        project.setUpdateBy(actor);
        project.setUpdateTime(now);
        projects.updateById(project);

        log.info("图文已入队 projectId={} runId={} actor={}", projectId, task.getId(), actor);
        return new Receipt(task.getId(), ProductionBizType.article_line, projectId, task.getStatus());
    }

    private String inputJson(long projectId, HeronArticleProject project, Command command, long actor) {
        ArticleTopicStrategy.Selection topic = command.topicSelection() != null ? command.topicSelection()
            : ArticleTopicStrategy.resolve(command.topic(), command.title(), command.intent(),
                command.normalizedSourceType());
        boolean automatic = command.formatProfile() == null || command.formatProfile().isBlank();
        String selectedFormat = automatic
            ? ArticleTopicStrategy.preferredFormat(topic.topicId(),
                ArticleFormatSelector.select(command.title(), null, command.intent(), command.normalizedSourceType()))
            : command.formatProfile();
        ArticleFormatProfile format = ArticleFormatProfile.resolve(selectedFormat);
        ObjectNode node = JSON.createObjectNode();
        node.put("kind", "article");
        node.put("projectId", projectId);
        node.put("title", command.title().strip());
        // 取证按来源类型选适配器：新闻抓正文（url + selector），其余三类按证据键读既有快照或本地包。
        node.put("sourceType", command.normalizedSourceType());
        node.put("url", command.url() == null ? "" : command.url().strip());
        node.put("selector", command.selector() == null ? "" : command.selector().strip());
        if (SourceType.KNOWLEDGE_PACK.equals(command.normalizedSourceType())) {
            node.put("packageId", command.evidenceKey().strip());
            // 选定条目在 Run 创建时冻结：写稿只能引用这几条，后续重跑不重新选包内条目。
            ArrayNode entries = node.putArray("entryIds");
            command.entryIds().forEach(entries::add);
            // 锁定提交同样冻结：知识包更新后不许静默换证据。
            if (command.evidenceVersion() != null && !command.evidenceVersion().isBlank()) {
                node.put("version", command.evidenceVersion().strip());
            }
        } else if (!SourceType.isNews(command.normalizedSourceType())) {
            node.put("datasetId", command.evidenceKey().strip());
        }
        node.put("sourceId", command.sourceId() == null ? 0 : command.sourceId());
        // 人工一句话意图在建 Run 时冻结，只随策划下发；没有意图就不写键，历史输入不受影响。
        if (command.intent() != null && !command.intent().isBlank()) {
            node.put("intent", command.intent().strip());
        }
        node.put("accountId", command.accountId() == null || command.accountId().isBlank()
            ? project.getAccountId() : command.accountId().strip());
        // 人工启动没指定图源时走档案的默认链，不把空串带到执行期才炸。
        node.put("provider", providerOf(command));
        node.put("knowledgeProvider", knowledgeProviderOf(command));
        node.put("expectedSourceSha256", command.expectedSourceSha256() == null
            ? "" : command.expectedSourceSha256().strip());
        // 格式在 Run 创建时冻结；后续档案改版不改写已入队的稿子。
        node.put("formatProfile", format.id());
        node.put("formatProfileVersion", format.version());
        node.put("formatProfileHash", format.contentHash());
        node.put("formatSource", formatSource(command));
        node.put("topic", topic.topicId());
        node.put("topicSource", topic.topicSource());
        node.put("topicStrategyVersion", ArticleTopicStrategy.VERSION);
        node.put("topicConfidence", topic.confidence());
        node.put("topicReason", topic.reason() == null ? "" : topic.reason());
        if (automatic) {
            node.put("formatSelectorVersion", ArticleFormatSelector.VERSION);
        }
        ArrayNode supplements = node.putArray("supplementarySources");
        for (SourceSpec source : command.supplementarySources()) {
            supplements.addObject()
                .put("url", source.url())
                .put("selector", source.selector())
                .put("sourceId", source.sourceId() == null ? 0 : source.sourceId())
                .put("publisher", source.publisher() == null ? "" : source.publisher());
        }
        node.put("ownerId", project.getCreateBy() == null ? actor : project.getCreateBy());
        node.put("actorId", actor);
        return node.toString();
    }

    private static String providerOf(Command command) {
        return command.provider() == null || command.provider().isBlank()
            ? DEFAULT_PROVIDER : command.provider().strip();
    }

    private static String knowledgeProviderOf(Command command) {
        return command.knowledgeProvider() == null || command.knowledgeProvider().isBlank()
            ? DEFAULT_KNOWLEDGE_PROVIDER : command.knowledgeProvider().strip();
    }

    /** 两条图源链在建 Run 时校验：未登记或需要 Key 却没配的源直接拒绝，不带到执行期。 */
    private void validateImageChains(Command command) {
        if (images == null) return;
        try {
            images.requireChain(providerOf(command), "Run 输入 provider");
            images.requireChain(knowledgeProviderOf(command), "Run 输入 knowledgeProvider");
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new HeronBusinessException(400, "article_provider", e.getMessage());
        }
    }

    /** 格式来源：显式指定、选择器选档、SHADOW 对照或默认；用于按格式复盘闸门通过率。 */
    private static String formatSource(Command command) {
        if (command.formatSource() != null && !command.formatSource().isBlank()) {
            return command.formatSource().strip();
        }
        return command.formatProfile() == null || command.formatProfile().isBlank() ? "selector" : "explicit";
    }

    private static void validate(Command command) {
        if (command == null || command.title() == null || command.title().isBlank()
            || command.title().strip().length() > MAX_TITLE) {
            throw new HeronBusinessException(400, "article_title", "标题不能为空且不超过 " + MAX_TITLE + " 字");
        }
        String sourceType = command.normalizedSourceType();
        if (SourceType.isNews(sourceType)) {
            if (command.url() == null || !command.url().strip().matches("https://\\S+")) {
                throw new HeronBusinessException(400, "article_url", "正文地址必须是 HTTPS");
            }
            if (command.selector() == null || command.selector().isBlank()
                || command.selector().strip().length() > MAX_SELECTOR) {
                throw new HeronBusinessException(400, "article_selector", "正文选择器不能为空且不超过 " + MAX_SELECTOR + " 字符");
            }
        } else if (command.evidenceKey() == null || command.evidenceKey().isBlank()) {
            // 数据/趋势要数据集键，知识包要包 id；没有证据定位就不建 Run，不让执行期去猜。
            throw new HeronBusinessException(400, "article_evidence_key",
                sourceType + " 取证缺少证据定位（数据集键或知识包 id）");
        } else if (command.url() != null && !command.url().isBlank() && !command.url().strip().matches("https://\\S+")) {
            // 非新闻的 URL 可空，但给了就必须是 HTTPS 引用地址，不把非法地址带进 Run。
            throw new HeronBusinessException(400, "article_url", "引用地址必须是 HTTPS");
        } else if (SourceType.KNOWLEDGE_PACK.equals(sourceType) && command.entryIds().isEmpty()) {
            // 整包不能当证据：没有任何条目就没法逐条核验引用，建 Run 前就拒。
            throw new HeronBusinessException(400, "article_knowledge_entries",
                "知识包取证缺少选定条目：" + command.evidenceKey() + "；先选定条目再启动");
        }
        String expected = command.expectedSourceSha256();
        if (expected != null && !expected.isBlank() && !expected.strip().matches("[0-9a-f]{64}")) {
            throw new HeronBusinessException(400, "article_expected_source_sha",
                "对照来源哈希必须是 64 位小写 SHA-256");
        }
        // 未知格式在建 Run 前就拒绝，不把 400 留到执行期。
        ArticleFormatProfile.resolve(command.formatProfile());
        List<SourceSpec> supplements = command.supplementarySources();
        if (supplements.size() > 2) {
            throw new HeronBusinessException(400, "article_supplementary_limit",
                "补充来源最多 2 个：多来源研究先保证每篇都能被核验，不追求数量");
        }
        // 非新闻来源的 URL 只是引用地址、可以为空；只有非空才进重复校验，否则 url.strip() 会空指针。
        Set<String> urls = new HashSet<>();
        String primaryUrl = command.url() == null ? "" : command.url().strip();
        if (!primaryUrl.isEmpty()) urls.add(primaryUrl);
        for (SourceSpec source : supplements) {
            if (source == null || source.url() == null || !source.url().strip().matches("https://\\S+")) {
                throw new HeronBusinessException(400, "article_supplementary_url", "补充来源必须是 HTTPS");
            }
            if (source.selector() == null || source.selector().isBlank()
                || source.selector().strip().length() > MAX_SELECTOR) {
                throw new HeronBusinessException(400, "article_supplementary_selector",
                    "补充来源必须提供正文选择器");
            }
            if (!urls.add(source.url().strip())) {
                throw new HeronBusinessException(400, "article_supplementary_duplicate",
                    "补充来源与主来源或其他补充来源重复：" + source.url());
            }
        }
    }

    /**
     * @param title     标题
     * @param url       HTTPS 正文地址；新闻必填，非新闻来源是引用地址，可空
     * @param selector  正文 CSS 选择器；只有新闻需要
     * @param sourceId  来源 ID；可空
     * @param accountId 归属账号；空时用项目账号
     * @param provider  指定模型提供方；可空
     * @param expectedSourceSha256 SHADOW 对照要求同一份正文响应哈希；普通 Run 为空
     * @param formatProfile 文章格式档案；空时按来源、标题和意图选档
     * @param supplementarySources 补充来源（最多 2 个）；空表示单来源
     * @param sourceType   取证来源类型；空按 news 兼容，另见 {@link org.dromara.heron.intake.research.SourceType}
     * @param evidenceKey  非新闻来源的证据定位：数据集键（dataset/trend）或知识包 id；新闻为空
     * @param intent       人工一句话意图；只进策划，空表示不干预
     * @param knowledgeProvider 知识图源链；空时用手写默认链，见 {@link #DEFAULT_KNOWLEDGE_PROVIDER}
     */
    public record Command(String title, String url, String selector, Long sourceId, String accountId, String provider,
                          String expectedSourceSha256, String formatProfile, String formatSource,
                          List<SourceSpec> supplementarySources, String sourceType, String evidenceKey,
                          String intent, List<String> entryIds, String evidenceVersion, String knowledgeProvider,
                          String topic, ArticleTopicStrategy.Selection topicSelection) {
        /** 保持 16 参签名兼容旧调用方；未指定题材时自动路由。 */
        public Command(String title, String url, String selector, Long sourceId, String accountId, String provider,
                       String expectedSourceSha256, String formatProfile, String formatSource,
                       List<SourceSpec> supplementarySources, String sourceType, String evidenceKey,
                       String intent, List<String> entryIds, String evidenceVersion, String knowledgeProvider) {
            this(title, url, selector, sourceId, accountId, provider, expectedSourceSha256, formatProfile, formatSource,
                supplementarySources, sourceType, evidenceKey, intent, entryIds, evidenceVersion, knowledgeProvider,
                null, null);
        }

        /** 不带知识链的调用方保持原签名，按默认知识链执行。 */
        public Command(String title, String url, String selector, Long sourceId, String accountId, String provider,
                       String expectedSourceSha256, String formatProfile, String formatSource,
                       List<SourceSpec> supplementarySources, String sourceType, String evidenceKey,
                       String intent, List<String> entryIds, String evidenceVersion) {
            this(title, url, selector, sourceId, accountId, provider, expectedSourceSha256, formatProfile, formatSource,
                supplementarySources, sourceType, evidenceKey, intent, entryIds, evidenceVersion, null, null, null);
        }
        public Command {
            supplementarySources = supplementarySources == null ? List.of() : List.copyOf(supplementarySources);
            entryIds = entryIds == null ? List.of() : List.copyOf(entryIds);
            if (topicSelection != null && topic == null) topic = topicSelection.topicId();
        }

        /** 补上知识包选定条目；只有 {@code knowledge_pack} 需要，其余来源保持空。 */
        public Command withEntryIds(List<String> entryIds, String evidenceVersion) {
            return new Command(title, url, selector, sourceId, accountId, provider, expectedSourceSha256,
                formatProfile, formatSource, supplementarySources, sourceType, evidenceKey, intent, entryIds,
                evidenceVersion, knowledgeProvider, topic, topicSelection);
        }

        /** 归一化来源类型；空值按新闻兼容，未登记取值在这里就以具名错误码拒绝。 */
        public String normalizedSourceType() {
            return SourceType.normalize(sourceType);
        }

        /** 换标题，其余冻结输入原样保留。 */
        public Command withTitle(String title) {
            return new Command(title, url, selector, sourceId, accountId, provider, expectedSourceSha256,
                formatProfile, formatSource, supplementarySources, sourceType, evidenceKey, intent, entryIds,
                evidenceVersion, knowledgeProvider, topic, topicSelection);
        }

        /** 补上证据类型与定位；新闻保持为空。 */
        public Command withEvidence(String sourceType, String evidenceKey) {
            return new Command(title, url, selector, sourceId, accountId, provider, expectedSourceSha256,
                formatProfile, formatSource, supplementarySources, sourceType, evidenceKey, intent, entryIds,
                evidenceVersion, knowledgeProvider, topic, topicSelection);
        }

        /** 补上知识图源链；空时由 Run 输入按默认链冻结。 */
        public Command withKnowledgeProvider(String knowledgeProvider) {
            return new Command(title, url, selector, sourceId, accountId, provider, expectedSourceSha256,
                formatProfile, formatSource, supplementarySources, sourceType, evidenceKey, intent, entryIds,
                evidenceVersion, knowledgeProvider, topic, topicSelection);
        }

        /** 指定题材策略；空表示自动路由，人工指定优先。 */
        public Command withTopic(String topic) {
            return new Command(title, url, selector, sourceId, accountId, provider, expectedSourceSha256,
                formatProfile, formatSource, supplementarySources, sourceType, evidenceKey, intent, entryIds,
                evidenceVersion, knowledgeProvider, topic, null);
        }

        /** 冻结已解析的题材选择（含置信度与分类理由），自动与人工启动都走这一入口。 */
        public Command withTopicSelection(ArticleTopicStrategy.Selection selection) {
            return new Command(title, url, selector, sourceId, accountId, provider, expectedSourceSha256,
                formatProfile, formatSource, supplementarySources, sourceType, evidenceKey, intent, entryIds,
                evidenceVersion, knowledgeProvider, selection == null ? topic : selection.topicId(), selection);
        }

        /** 补上人工「一句话意图」；空表示没有编辑意图，策划按语料自行定角度。 */
        public Command withIntent(String intent) {
            return new Command(title, url, selector, sourceId, accountId, provider, expectedSourceSha256,
                formatProfile, formatSource, supplementarySources, sourceType, evidenceKey, intent, entryIds,
                evidenceVersion, knowledgeProvider, topic, topicSelection);
        }

        /** 未指定格式与补充来源的调用方保持原签名。 */
        public Command(String title, String url, String selector, Long sourceId, String accountId, String provider,
                       String expectedSourceSha256) {
            this(title, url, selector, sourceId, accountId, provider, expectedSourceSha256, null, null, List.of(),
                null, null, null, null, null, null, null, null);
        }

        /** 只指定格式、仍单来源的调用方。 */
        public Command(String title, String url, String selector, Long sourceId, String accountId, String provider,
                       String expectedSourceSha256, String formatProfile) {
            this(title, url, selector, sourceId, accountId, provider, expectedSourceSha256, formatProfile, null,
                List.of(), null, null, null, null, null, null, null, null);
        }

        /** 未记录格式来源的调用方（手动 API）保持原签名。 */
        public Command(String title, String url, String selector, Long sourceId, String accountId, String provider,
                       String expectedSourceSha256, String formatProfile, List<SourceSpec> supplementarySources) {
            this(title, url, selector, sourceId, accountId, provider, expectedSourceSha256, formatProfile, null,
                supplementarySources, null, null, null, null, null, null, null, null);
        }

        /** 带格式来源、仍为新闻取证（url + 选择器）的调用方保持原签名。 */
        public Command(String title, String url, String selector, Long sourceId, String accountId, String provider,
                       String expectedSourceSha256, String formatProfile, String formatSource,
                       List<SourceSpec> supplementarySources) {
            this(title, url, selector, sourceId, accountId, provider, expectedSourceSha256, formatProfile,
                formatSource, supplementarySources, null, null, null, null, null, null, null, null);
        }
    }

    /**
     * 补充来源：与主来源独立抓取、独立哈希；选择器决定抽到的正文范围。
     */
    public record SourceSpec(String url, String selector, Long sourceId, String publisher) {
    }

    /**
     * @param runId    生产任务 / Run ID
     * @param bizType  产线
     * @param projectId 图文项目
     * @param status   初始状态
     */
    public record Receipt(long runId, ProductionBizType bizType, long projectId, String status) {
    }
}
