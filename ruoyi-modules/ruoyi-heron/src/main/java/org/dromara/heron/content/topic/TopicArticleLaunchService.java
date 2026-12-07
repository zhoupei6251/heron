package org.dromara.heron.content.topic;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.content.article.ArticleV3RunService;
import org.dromara.heron.content.article.application.ArticleProjectService;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Topic → ArticleProject → 共享 Run 的唯一启动应用服务。
 *
 * <p>认领、项目创建与 Run 入队在同一事务：任何一步失败都不会留下半消费的认领或空项目。
 * 这里不调用模型、不抓网页，外部副作用全部留在执行节点内。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TopicArticleLaunchService {

    private final TopicDecisionService decisions;
    private final TopicReservationService reservations;
    private final HeronTopicMapper topics;
    private final ArticleProjectService projects;
    private final ArticleV3RunService runs;

    @Transactional(rollbackFor = Exception.class)
    public Launch launch(long decisionId, Command command, long actor) {
        HeronTopicDecision decision = decisions.requireEligible(decisionId, command.accountId());
        HeronTopic topic = topics.selectById(decision.getTopicId());
        if (topic == null) throw new HeronBusinessException(404, "topic_not_available", "主题不存在");
        var reservation = reservations.claimDecision(decisionId, actor);
        HeronArticleProject project = projects.create(topic.getTitle(), decision.getAccountId(),
            topic.getId(), decision.getAngle(), null, reservation.getId(), actor);
        var receipt = runs.create(project.getId(), new ArticleV3RunService.Command(
            command.title() == null || command.title().isBlank() ? topic.getTitle() : command.title(),
            command.url(), command.selector(), command.sourceId(),
            decision.getAccountId(), command.provider()), actor);
        log.info("Topic 图文已启动 decisionId={} reservationId={} projectId={} runId={}",
            decisionId, reservation.getId(), project.getId(), receipt.runId());
        return new Launch(project.getId(), receipt.runId(), reservation.getId());
    }

    /**
     * @param title    覆盖标题；空时用主题标题
     * @param url      HTTPS 正文
     * @param selector 正文选择器
     * @param sourceId 来源 ID；可空
     * @param accountId 账号；必须与 Decision 一致
     * @param provider 模型提供方；可空
     */
    public record Command(String title, String url, String selector, Long sourceId,
                          String accountId, String provider) {
    }

    public record Launch(long projectId, long runId, long reservationId) {
    }
}
