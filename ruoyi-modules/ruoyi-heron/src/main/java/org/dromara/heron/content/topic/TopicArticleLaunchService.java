package org.dromara.heron.content.topic;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticleAutoProperties;
import org.dromara.heron.content.article.ArticleV3RunService;
import org.dromara.heron.content.article.application.ArticleProjectService;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronTopicReservation;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Topic → ArticleProject → 共享 Run 的唯一启动应用服务。
 *
 * <p>认领、项目创建与 Run 入队在同一事务：任何一步失败都不会留下半消费的认领或空项目。
 * 标题、来源与证据引用一律取自冻结快照/决策；请求里带的旧字段只做一致性校验，
 * 不一致直接拒绝，不能覆盖冻结证据。这里不调用模型、不抓网页，外部副作用全部留在执行节点内。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(ArticleAutoProperties.class)
public class TopicArticleLaunchService {

    private final TopicDecisionService decisions;
    private final TopicReservationService reservations;
    private final HeronTopicMapper topics;
    private final ArticleProjectService projects;
    private final ArticleV3RunService runs;
    private final HeronArticleProjectMapper articleProjects;
    private final HeronProductionTaskMapper productions;
    private final TopicFrozenSourceResolver frozenSources;
    private final ArticleAutoProperties policy;

    @Transactional(rollbackFor = Exception.class)
    public Launch launch(long decisionId, Command command, long actor) {
        String requestAccount = command == null ? null : command.accountId();
        HeronTopicDecision decision = decisions.requireEligible(decisionId, requestAccount);
        TopicLaunchGuards.requireLine(decision, "ARTICLE");
        TopicLaunchGuards.requireRouteConsistent(decision);

        HeronTopic topic = topics.selectById(decision.getTopicId());
        if (topic == null) throw new HeronBusinessException(404, "topic_not_available", "主题不存在");

        // 幂等：同一决策已启动过，返回原项目与 Run，不消费第二份认领、不建第二个项目。
        HeronArticleProject existing = articleProjects.selectOne(QueryBuilder.lambda(HeronArticleProject.class)
            .eq(HeronArticleProject::getTopicDecisionId, decisionId).build());
        if (existing != null) {
            return idempotent(existing);
        }

        // URL 一律取冻结来源；请求只做一致性校验，不一致拒绝，不能覆盖冻结证据。
        TopicSourceRef source = frozenSources.firstHttps(decision.getTopicId(), decision.getSnapshotItemId());
        TopicLaunchGuards.requireConsistent("title", command == null ? null : command.title(), topic.getTitle());
        TopicLaunchGuards.requireConsistent("url", command == null ? null : command.url(),
            source == null ? null : source.url());
        Long requestedSourceId = command == null ? null : command.sourceId();
        TopicLaunchGuards.requireConsistent("sourceId",
            requestedSourceId == null ? null : String.valueOf(requestedSourceId),
            source == null || source.sourceId() == null ? null : String.valueOf(source.sourceId()));

        if (source == null || !TopicFrozenSourceResolver.isHttps(source.url())) {
            throw new HeronBusinessException(400, "topic_source_url_missing",
                "冻结快照里没有可追溯的 HTTPS 正文来源：请先在选题来源补齐 HTTPS 链接后再启动图文");
        }

        // 选择器是执行参数、不是冻结证据：请求缺省时用图文槽位按来源号配置的默认值补齐；
        // 两边都没有就给具名错误码，不能把 null 带到执行期才炸。
        String selector = resolveSelector(command, source);
        if (selector == null || selector.isBlank()) {
            throw new HeronBusinessException(400, "topic_source_selector_missing",
                "未配置该来源的正文选择器：请在图文自动线来源槽位 heron.news.auto.sources 按来源号补齐选择器后再启动图文");
        }

        HeronTopicReservation reservation = reservations.claimDecision(decisionId, actor);

        HeronArticleProject project = projects.create(topic.getTitle(), decision.getAccountId(),
            topic.getId(), decision.getAngle(), null, reservation.getId(), actor);

        var receipt = runs.create(project.getId(), new ArticleV3RunService.Command(
            topic.getTitle(), source.url(), selector, source.sourceId(),
            decision.getAccountId(), command == null ? null : command.provider(),
            command == null ? null : command.expectedSourceSha256()), actor);

        log.info("Topic 图文已启动 decisionId={} reservationId={} projectId={} runId={}",
            decisionId, reservation.getId(), project.getId(), receipt.runId());
        return new Launch(project.getId(), receipt.runId(), reservation.getId(), false);
    }

    /** 请求显式选择器优先；缺省回落到图文槽位按来源号配置的默认选择器。 */
    private String resolveSelector(Command command, TopicSourceRef source) {
        String requested = command == null ? null : command.selector();
        if (requested != null && !requested.isBlank()) {
            return requested.strip();
        }
        if (source.sourceId() == null || policy.getSources() == null) {
            return null;
        }
        return policy.getSources().get(source.sourceId());
    }

    private Launch idempotent(HeronArticleProject project) {
        HeronProductionTask run = productions.selectByProject(project.getId()).stream()
            .findFirst()
            .orElse(null);
        return new Launch(project.getId(), run == null ? null : run.getId(), project.getTopicReservationId(), true);
    }

    /**
     * @param title     可选标题一致性校验；留空采用冻结主题标题，不一致拒绝
     * @param url       可选正文地址一致性校验；留空采用冻结来源地址，不一致拒绝
     * @param selector  正文选择器；由自动槽位配置提供，不作为冻结证据覆盖项
     * @param sourceId  可选来源 ID 一致性校验；不一致拒绝
     * @param accountId 账号；必须与 Decision 一致
     * @param provider  模型提供方；可空
     * @param expectedSourceSha256 SHADOW 对照要冻结的正文响应哈希；普通启动为空
     */
    public record Command(String title, String url, String selector, Long sourceId,
                          String accountId, String provider, String expectedSourceSha256) {
    }

    /**
     * @param reused true=复用已有项目/Run（同一决策重复启动，200 幂等）；false=本次新建
     */
    public record Launch(long projectId, long runId, long reservationId, boolean reused) {
    }
}
