package org.dromara.heron.article.pipeline;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.article.claim.ArticleClaimAuditService;
import org.dromara.heron.article.workbench.ArticleArtifactService;
import org.dromara.heron.article.workbench.ArticleEvidenceService;
import org.dromara.heron.article.workbench.ArticleProjectService;
import org.dromara.heron.article.workbench.ArticleQualityReviewService;
import org.dromara.heron.article.workbench.ArticleReviewService;
import org.dromara.heron.article.workbench.ArticleStageCacheService;
import org.dromara.heron.article.workbench.ArticleVisualService;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.config.properties.ArticlePipelineProperties;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.intake.profile.AccountProfileService;
import org.dromara.heron.intake.research.ResearchFetchService;
import org.dromara.heron.intake.source.ArticleResearchBodyFetcher;
import org.dromara.heron.intake.topic.TopicFrozenSourceResolver;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronArticleWorkMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTopicReservationMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import java.util.Objects;

/**
 * 图文 阶段执行器。
 *
 * <p>节点只通过直接上游的 output_snapshot 传递身份和产物引用，不传大对象；正文、计划、初稿、
 * 视觉候选、文档、证据和冻结包都按 SHA 内容寻址。进程退出后可从任务产物恢复，不重新生成副本。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleStageService {

    public static final String NODE_RESEARCH = "research.fetch";
    public static final String NODE_GENERATE = "content.generate";
    public static final String NODE_ASSEMBLE = "bundle.assemble";
    public static final String NODE_PLAN = "editorial.plan";
    public static final String NODE_DRAFT = "draft.compose";
    public static final String NODE_VISUAL = "visual.acquire";
    public static final String NODE_AUDIT = "quality.audit";
    static final String AUDIT_CHECKPOINT = "quality.audit.content";
    public static final String NODE_FREEZE = "bundle.freeze";

    private final ResearchFetchService researchFetch;
    private final ArticleResearchBodyFetcher sourceFetcher;
    private final ArticleAutoContent content;
    private final ArticleBundleService bundles;
    private final ArticleArtifactService artifacts;
    private final ArticleEvidenceService evidence;
    private final ArticleVisualService visuals;
    private final ArticleReviewService reviews;
    private final ArticleQualityReviewService qualityReview;
    private final ArticleProjectService projects;
    private final ArticleClaimAuditService audits;
    private final HeronArticleWorkMapper works;
    private final HeronArticleVersionMapper versions;
    private final HeronArticleProjectMapper projectMapper;
    private final HeronProductionTaskMapper productions;
    private final PlatformTransactionManager transactionManager;
    private final AccountProfileService accountProfiles;
    private final ArticleStageCacheService stageCache;
    private final ArticlePipelineProperties pipelinePolicy;
    private final ArticleQualityProperties qualityPolicy;
    private final ArticleClaimProperties claimPolicy;
    private final HeronTopicReservationMapper reservations;
    private final TopicFrozenSourceResolver frozenSources;

    public ProductionResultVo executeStage(ProductionRunVo run, String nodeKey, String inputJson) {
        ArticleStageNodes nodes = nodes();
        JsonNode input = ArticleStageSupport.unwrap(ArticleStageSupport.readObject(inputJson, "阶段输入不是 JSON 对象"));
        return ArticleModelCall.inStage(run, nodeKey, () -> switch (nodeKey) {
            case NODE_RESEARCH -> nodes.research(run, input);
            case NODE_GENERATE -> nodes.generate(run, input);
            case NODE_ASSEMBLE -> inTransaction(() -> freeze().assemble(run, input));
            case NODE_PLAN -> nodes.plan(run, input);
            case NODE_DRAFT -> nodes.draft(run, input);
            case NODE_VISUAL -> nodes.visual(run, input);
            case NODE_AUDIT -> nodes.audit(run, input);
            case NODE_FREEZE -> inTransaction(() -> freeze().freeze(run, input));
            default -> throw new HeronBusinessException(400, "article_stage_unknown", "未知图文阶段：" + nodeKey);
        });
    }

    private ProductionResultVo inTransaction(StageCall call) {
        // 组装/冻结是同一 Bean 内部调用，@Transactional 不会经过代理；这里显式开事务。
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> call.run()));
    }

    private ArticleStageNodes nodes() {
        return new ArticleStageNodes(researchFetch, sourceFetcher, content, artifacts,
            stageCache, accountProfiles, pipelinePolicy, claimPolicy, qualityReview, qualityPolicy);
    }

    private ArticleStageFreeze freeze() {
        return new ArticleStageFreeze(content, bundles, artifacts, evidence, visuals, reviews,
            projects, audits, works, versions, projectMapper, productions, accountProfiles,
            pipelinePolicy, claimPolicy, reservations, frozenSources);
    }

    @FunctionalInterface
    private interface StageCall {
        ProductionResultVo run();
    }
}
