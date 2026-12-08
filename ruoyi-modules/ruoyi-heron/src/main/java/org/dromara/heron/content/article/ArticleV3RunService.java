package org.dromara.heron.content.article;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.content.article.application.ArticleProjectService;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.enums.ProductionStatus;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 图文 V3 启动入口：直接创建共享 Run 与三节点任务，不再经过 Video 的 7 段占位链。
 *
 * <p>输入在这里冻结：标题、正文地址、选择器、来源与归属账号。执行器只认这份输入，
 * 后续修改项目配置不会改变已排队 Run 的行为。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleV3RunService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_TITLE = 300;
    private static final int MAX_SELECTOR = 300;

    private final HeronProductionTaskMapper tasks;
    private final HeronArticleProjectMapper projects;
    private final ArticleProjectService projectService;
    private final IRunTaskService runTasks;

    @Transactional(rollbackFor = Exception.class)
    public Receipt create(long projectId, Command command, long actor) {
        HeronArticleProject project = projectService.get(projectId, actor, LoginHelper.isSuperAdmin(actor));
        if ("RUNNING".equals(project.getStatus())) {
            throw new HeronBusinessException(409, "article_v3_project_busy", "图文项目已有 V3 执行在途");
        }
        Command effective = command == null ? null : new Command(
            command.title() == null || command.title().isBlank() ? project.getTitle() : command.title(),
            command.url(), command.selector(), command.sourceId(), command.accountId(), command.provider(),
            command.expectedSourceSha256());
        validate(effective);
        String inputJson = inputJson(projectId, project, effective, actor);
        String hash = DigestUtil.sha256Hex(inputJson);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        HeronProductionTask task = new HeronProductionTask();
        task.setId(IdUtil.getSnowflakeNextId());
        task.setBizType(ProductionBizType.article_v3.name());
        task.setProjectType("ARTICLE");
        task.setBizId(projectId);
        task.setProjectId(projectId);
        // uk_task_version 按 (biz_type, version_id) 全局唯一；V3 还没有独立版本表，
        // 用任务雪花 ID 占位，避免第二条 article_v3 Run 因固定 0 撞唯一键。
        task.setVersionId(task.getId());
        task.setOwnerId(project.getCreateBy());
        task.setActorId(actor);
        task.setRequestKey("article-v3-" + task.getId());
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
            throw new HeronBusinessException(500, "article_v3_run_insert", "图文 V3 Run 写入失败");
        }
        runTasks.planPipelineTask(task);

        project.setStatus("RUNNING");
        project.setRevision(project.getRevision() == null ? 1 : project.getRevision() + 1);
        project.setUpdateBy(actor);
        project.setUpdateTime(now);
        projects.updateById(project);

        log.info("图文 V3 已入队 projectId={} runId={} actor={} sourceUrl={}",
            projectId, task.getId(), actor, effective.url());
        return new Receipt(task.getId(), ProductionBizType.article_v3, projectId, task.getStatus());
    }

    private String inputJson(long projectId, HeronArticleProject project, Command command, long actor) {
        ObjectNode node = JSON.createObjectNode();
        node.put("kind", "article");
        node.put("projectId", projectId);
        node.put("title", command.title().strip());
        node.put("url", command.url().strip());
        node.put("selector", command.selector().strip());
        node.put("sourceId", command.sourceId() == null ? 0 : command.sourceId());
        node.put("accountId", command.accountId() == null || command.accountId().isBlank()
            ? project.getAccountId() : command.accountId().strip());
        node.put("provider", command.provider());
        node.put("expectedSourceSha256", command.expectedSourceSha256() == null
            ? "" : command.expectedSourceSha256().strip());
        node.put("ownerId", project.getCreateBy() == null ? actor : project.getCreateBy());
        node.put("actorId", actor);
        return node.toString();
    }

    private static void validate(Command command) {
        if (command == null || command.title() == null || command.title().isBlank()
            || command.title().strip().length() > MAX_TITLE) {
            throw new HeronBusinessException(400, "article_v3_title", "标题不能为空且不超过 " + MAX_TITLE + " 字");
        }
        if (command.url() == null || !command.url().strip().matches("https://\\S+")) {
            throw new HeronBusinessException(400, "article_v3_url", "正文地址必须是 HTTPS");
        }
        if (command.selector() == null || command.selector().isBlank()
            || command.selector().strip().length() > MAX_SELECTOR) {
            throw new HeronBusinessException(400, "article_v3_selector", "正文选择器不能为空且不超过 " + MAX_SELECTOR + " 字符");
        }
        String expected = command.expectedSourceSha256();
        if (expected != null && !expected.isBlank() && !expected.strip().matches("[0-9a-f]{64}")) {
            throw new HeronBusinessException(400, "article_v3_expected_source_sha",
                "对照来源哈希必须是 64 位小写 SHA-256");
        }
    }

    /**
     * @param title     标题
     * @param url       HTTPS 正文地址
     * @param selector  正文 CSS 选择器
     * @param sourceId  来源 ID；可空
     * @param accountId 归属账号；空时用项目账号
     * @param provider  指定模型提供方；可空
     * @param expectedSourceSha256 SHADOW 对照要求同一份正文响应哈希；普通 Run 为空
     */
    public record Command(String title, String url, String selector, Long sourceId, String accountId, String provider,
                          String expectedSourceSha256) {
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
