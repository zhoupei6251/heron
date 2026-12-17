package org.dromara.heron.article.workbench;

import org.dromara.heron.intake.topic.TopicLaunchGuards;
import org.dromara.heron.intake.topic.TopicSourceRef;
import org.dromara.heron.intake.topic.TopicReservationService;
import org.dromara.heron.intake.topic.TopicFrozenSourceResolver;
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.intake.topic.TopicDecisionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticleAutoProperties;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.quality.ArticleFormatSelector;
import org.dromara.heron.article.strategy.ArticleTopicStrategy;
import org.dromara.heron.article.workbench.ArticleProjectService;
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

import java.util.List;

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
    private final ArticleLaunchService runs;
    private final HeronArticleProjectMapper articleProjects;
    private final HeronProductionTaskMapper productions;
    private final TopicFrozenSourceResolver frozenSources;
    private final ArticleAutoProperties policy;

    @Transactional(rollbackFor = Exception.class)
    public Launch launch(long decisionId, Command command, long actor) {
        return launch(decisionId, command, actor, false);
    }

    /**
     * SHADOW 启动：来源、账号、选择器仍按冻结决策校验，但编辑标题采用 LEGACY 本次输入的标题，
     * 让两边拿到同一份编辑输入。项目身份仍是 Topic，不因此改写选题标题。
     */
    @Transactional(rollbackFor = Exception.class)
    public Launch launchShadow(long decisionId, Command command, long actor) {
        if (command == null || command.title() == null || command.title().isBlank()) {
            throw new HeronBusinessException(400, "topic_shadow_title_missing",
                "SHADOW 对照必须提供 LEGACY 编辑标题");
        }
        return launch(decisionId, command, actor, true);
    }

    private Launch launch(long decisionId, Command command, long actor, boolean shadow) {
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

        // 来源一律取冻结证据；请求只做一致性校验，不一致拒绝，不能覆盖冻结输入。
        // 新闻要 HTTPS 正文 + 选择器；数据集/趋势/知识包的定位在来源条目上，不要求 URL。
        String sourceType = SourceType.fromTopicSource(decision.getSourceType());
        boolean news = SourceType.isNews(sourceType);
        TopicSourceRef source = news
            ? frozenSources.firstHttps(decision.getTopicId(), decision.getSnapshotItemId())
            : frozenSources.firstOfType(decision.getTopicId(), decision.getSnapshotItemId(), sourceType);
        if (!shadow) {
            TopicLaunchGuards.requireConsistent("title", command == null ? null : command.title(), topic.getTitle());
        }
        TopicLaunchGuards.requireConsistent("url", command == null ? null : command.url(),
            source == null ? null : source.url());
        Long requestedSourceId = command == null ? null : command.sourceId();
        TopicLaunchGuards.requireConsistent("sourceId",
            requestedSourceId == null ? null : String.valueOf(requestedSourceId),
            source == null || source.sourceId() == null ? null : String.valueOf(source.sourceId()));

        if (source == null || (news && !TopicFrozenSourceResolver.isHttps(source.url()))) {
            throw new HeronBusinessException(400,
                news ? "topic_source_url_missing" : "topic_source_evidence_missing",
                news
                    ? "冻结快照里没有可追溯的 HTTPS 正文来源：请先在选题来源补齐 HTTPS 链接后再启动图文"
                    : "冻结快照里没有 " + sourceType + " 来源条目：请先为选题补齐可追溯的证据来源后再启动图文");
        }
        if (source.sourceItemId() == null || source.sourceItemId().isBlank()) {
            throw new HeronBusinessException(400, "topic_source_evidence_key_missing",
                sourceType + " 来源条目缺少证据定位（数据集键 / 知识包 id）：" + source.sourceId());
        }
        // 知识包必须按选定条目取证：条目与锁定提交在来源解析时已冻结进 KNOWLEDGE 信号，读不到就拒启动。
        TopicFrozenSourceResolver.KnowledgeSelection knowledge = SourceType.KNOWLEDGE_PACK.equals(sourceType)
            ? frozenSources.knowledgeSelection(decision.getTopicId(), decision.getSnapshotItemId(), source.sourceItemId())
            : new TopicFrozenSourceResolver.KnowledgeSelection(List.of(), null);
        List<String> entryIds = knowledge.entryIds();
        if (SourceType.KNOWLEDGE_PACK.equals(sourceType) && entryIds.isEmpty()) {
            throw new HeronBusinessException(400, "topic_source_entries_missing",
                "知识包选题没有条目选择记录：" + source.sourceItemId()
                    + "；请先解析知识包来源选定条目，不把整包当证据");
        }

        // 选择器是执行参数、不是冻结证据：请求缺省时用图文槽位按来源号配置的默认值补齐；
        // 两边都没有就给具名错误码，不能把 null 带到执行期才炸。非新闻来源不抓 HTML，不需要选择器。
        String selector = news ? resolveSelector(command, source) : null;
        if (news && (selector == null || selector.isBlank())) {
            throw new HeronBusinessException(400, "topic_source_selector_missing",
                "未配置该来源的正文选择器：请在图文自动线来源槽位 heron.news.auto.sources 按来源号补齐选择器后再启动图文");
        }

        HeronTopicReservation reservation = reservations.claimDecision(decisionId, actor);

        HeronArticleProject project = projects.create(topic.getTitle(), decision.getAccountId(),
            topic.getId(), decision.getAngle(), null, reservation.getId(), actor);

        String editorialTitle = shadow ? command.title().strip() : topic.getTitle();
        String requestedFormat = command == null ? null : command.formatProfile();
        // 题材策略与格式都在 Run 创建时冻结：人工指定题材优先，否则按标题/角度/来源自动分类并记录置信度。
        String requestedTopic = command == null ? null : command.topic();
        ArticleTopicStrategy.Selection topicSelection = ArticleTopicStrategy.resolve(
            requestedTopic, shadow ? command.title() : editorialTitle, decision.getAngle(), sourceType);
        boolean explicitFormat = requestedFormat != null && !requestedFormat.isBlank();
        String format = explicitFormat ? requestedFormat
            : shadow ? ArticleFormatProfile.DEFAULT_ID
            : ArticleTopicStrategy.preferredFormat(topicSelection.topicId(),
                ArticleFormatSelector.select(editorialTitle, topic.getCategory(), decision.getAngle(), sourceType));
        String formatSource = explicitFormat ? "explicit" : shadow ? "shadow" : "selector";
        var receipt = runs.create(project.getId(), new ArticleLaunchService.Command(
            editorialTitle, source.url(), selector, source.sourceId(),
            decision.getAccountId(), command == null ? null : command.provider(),
            command == null ? null : command.expectedSourceSha256(),
            format, formatSource,
            command == null ? List.of() : command.supplementarySources())
            .withEvidence(sourceType, source.sourceItemId())
            .withEntryIds(entryIds, knowledge.pinnedCommit())
            .withIntent(decision.getAngle())
            .withTopicSelection(topicSelection)
            .withKnowledgeProvider(policy.imageProviderKnowledgeChain()), actor);

        log.info("Topic 图文已启动 decisionId={} reservationId={} projectId={} runId={} shadow={} format={} formatSource={} topic={} topicSource={} confidence={}",
            decisionId, reservation.getId(), project.getId(), receipt.runId(), shadow, format, formatSource,
            topicSelection.topicId(), topicSelection.topicSource(), topicSelection.confidence());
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
                          String accountId, String provider, String expectedSourceSha256,
                          String formatProfile, List<ArticleLaunchService.SourceSpec> supplementarySources,
                          String topic) {
        public Command {
            supplementarySources = supplementarySources == null ? List.of() : List.copyOf(supplementarySources);
        }

        /** 保持 9 参签名兼容旧调用方；未指定题材时自动分类。 */
        public Command(String title, String url, String selector, Long sourceId,
                       String accountId, String provider, String expectedSourceSha256,
                       String formatProfile, List<ArticleLaunchService.SourceSpec> supplementarySources) {
            this(title, url, selector, sourceId, accountId, provider, expectedSourceSha256,
                formatProfile, supplementarySources, null);
        }

        /** 未指定格式与补充来源的调用方沿用默认档案、单来源。 */
        public Command(String title, String url, String selector, Long sourceId,
                       String accountId, String provider, String expectedSourceSha256) {
            this(title, url, selector, sourceId, accountId, provider, expectedSourceSha256, null, List.of(), null);
        }

        public Command(String title, String url, String selector, Long sourceId,
                       String accountId, String provider, String expectedSourceSha256, String formatProfile) {
            this(title, url, selector, sourceId, accountId, provider, expectedSourceSha256, formatProfile,
                List.of(), null);
        }
    }

    /**
     * @param reused true=复用已有项目/Run（同一决策重复启动，200 幂等）；false=本次新建
     */
    public record Launch(long projectId, long runId, long reservationId, boolean reused) {
    }
}
