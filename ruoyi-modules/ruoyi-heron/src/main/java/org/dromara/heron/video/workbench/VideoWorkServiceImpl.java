package org.dromara.heron.video.workbench;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronPublishProperties;
import org.dromara.heron.domain.*;
import org.dromara.heron.domain.bo.*;
import org.dromara.heron.domain.vo.*;
import org.dromara.heron.video.pipeline.VideoProductionDomain;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.persistence.mapper.*;
import org.dromara.heron.api.IVideoWorkService;
import org.dromara.heron.api.IPublishAdapter;
import org.dromara.heron.api.IProductionService;
import org.dromara.heron.video.evidence.dataset.DatasetFetchService;
import org.dromara.heron.distribution.publish.NewsPublishAttempts;
import org.dromara.heron.distribution.publish.PublishInventorySync;
import org.dromara.heron.video.quality.QualityFrameService;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;

/** 新闻短事务：lane → candidate → work → task → version。清理标记分事务持久化。 */
@Slf4j
@Service
public class VideoWorkServiceImpl implements IVideoWorkService {
    private final HeronNewsCandidateMapper candidateMapper;
    private final HeronNewsWorkMapper workMapper;
    private final HeronVideoVersionMapper versionMapper;
    private final HeronProductionLaneMapper laneMapper;
    private final HeronProductionTaskMapper taskMapper;
    private final HeronAccessService access;
    private final IProductionService production;
    private final VideoProductionDomain domain;
    private final PublishInventorySync inventorySync;
    private final ProductionArtifactService artifacts;
    private final PlatformTransactionManager transactionManager;
    private final ObjectProvider<Clock> clocks;
    private final IPublishAdapter publishAdapter;
    private final HeronNewsProperties news;
    private final HeronPublishProperties publish;
    private final NewsPublishAttempts publishAttempts;
    private final QualityFrameService frameExtractor;
    /** 校验编辑后的策划结论要用生产同一条口径的数据：这里只取数，不落产物。 */
    private final DatasetFetchService datasets;
    private final VideoWorkSupport support;
    private final VideoWorkCandidates candidates;
    private final VideoWorkProduction drafting;
    private final VideoWorkVersions versions;
    private final VideoWorkPublishing publishing;
    private final VideoWorkFiles files;

    /** 子协作者不参与事务接管：它们在门面的 {@code @Transactional} 或 {@code TransactionTemplate} 内部被调用。 */
    public VideoWorkServiceImpl(HeronNewsCandidateMapper candidateMapper, HeronNewsWorkMapper workMapper,
                                HeronVideoVersionMapper versionMapper, HeronProductionLaneMapper laneMapper,
                                HeronProductionTaskMapper taskMapper, HeronAccessService access,
                                IProductionService production, VideoProductionDomain domain, PublishInventorySync inventorySync,
                                ProductionArtifactService artifacts, PlatformTransactionManager transactionManager,
                                ObjectProvider<Clock> clocks, IPublishAdapter publishAdapter, HeronNewsProperties news,
                                HeronPublishProperties publish, NewsPublishAttempts publishAttempts,
                                QualityFrameService frameExtractor, DatasetFetchService datasets) {
        this.candidateMapper = candidateMapper;
        this.workMapper = workMapper;
        this.versionMapper = versionMapper;
        this.laneMapper = laneMapper;
        this.taskMapper = taskMapper;
        this.access = access;
        this.production = production;
        this.domain = domain;
        this.inventorySync = inventorySync;
        this.artifacts = artifacts;
        this.transactionManager = transactionManager;
        this.clocks = clocks;
        this.publishAdapter = publishAdapter;
        this.news = news;
        this.publish = publish;
        this.publishAttempts = publishAttempts;
        this.frameExtractor = frameExtractor;
        this.datasets = datasets;
        this.support = new VideoWorkSupport(candidateMapper, workMapper, versionMapper, laneMapper, taskMapper, access,
            domain, artifacts, publishAttempts, clocks, news);
        this.candidates = new VideoWorkCandidates(candidateMapper, workMapper, access, support);
        this.drafting = new VideoWorkProduction(workMapper, versionMapper, access, production, domain, datasets, support);
        this.versions = new VideoWorkVersions(workMapper, versionMapper, access, domain, support);
        this.publishing = new VideoWorkPublishing(candidateMapper, workMapper, versionMapper, access, domain, inventorySync,
            artifacts, publishAdapter, publish, publishAttempts, support, versions);
        this.files = new VideoWorkFiles(candidateMapper, workMapper, versionMapper, taskMapper, domain, artifacts,
            publishAttempts, frameExtractor, transactionManager, support);
    }

    @Override
    public PageResult<NewsCandidateVo> candidates(NewsCandidateQuery query) {
        return candidates.candidates(query);
    }

    @Override
    public NewsCandidateVo candidate(long candidateId) {
        return candidates.candidate(candidateId);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public NewsCandidateVo addManual(NewsCandidateBo bo) {
        return candidates.addManual(bo);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public NewsWorkVo claim(long candidateId) {
        return candidates.claim(candidateId);
    }

    /** 自动模式认领：后台线程没有会话，用系统账号；标记 auto_publish=0 交给自动发布扫描。 */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public NewsWorkVo claimForAuto(long candidateId, long actor) {
        return candidates.claimForAuto(candidateId, actor);
    }

    /**
     * 自动线认领：候选、模板、数据源、叙事角度来自同一次线内编辑，
     * 认领只是把它们落成一个作品，不再自己挑任何东西。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public NewsWorkVo claimForAuto(EditorialSelection selection, long actor) {
        return candidates.claimForAuto(selection, actor);
    }

    /**
     * 自动线的补偿：认领成功但提交失败时，把作品与候选从「本次尝试占用」里放出来。
     *
     * <p>不释放会怎样：候选的 claimed_by 一直挂着，建池查询过滤 `claimed_by is null`，
     * 这条候选从此再也不会被选中——失败一次就等于永久拉黑，且没有任何报错。
     *
     * <p>只回收「没产出过版本」的作品：已经出过片子的作品不能因为一次重试失败就被清掉认领。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public void abandonAuto(long workId) {
        candidates.abandonAuto(workId);
    }

    /** 总编辑已定线时由调用方给死模板，覆盖配置里的默认模板。 */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public NewsWorkVo claimForAuto(long candidateId, long actor, String templateKey) {
        return candidates.claimForAuto(candidateId, actor, templateKey);
    }

    @Override
    public PageResult<NewsWorkVo> queryPageList(NewsWorkQuery query) {
        return candidates.queryPageList(query);
    }

    @Override
    public NewsWorkVo queryById(long workId) {
        return candidates.queryById(workId);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public NewsWorkVo saveDraft(long workId, NewsDraftBo bo) {
        return drafting.saveDraft(workId, bo);
    }

    @Override
    public ProductionReceiptVo generate(long workId, NewsGenerateBo bo) {
        return drafting.generate(workId, bo);
    }

    /** 自动模式提交：跳过对象级权限校验，决策与选择随提交一起进快照。 */
    public ProductionReceiptVo generateForAuto(long workId, String requestKey,
                                               EditorialDecision decision,
                                               EditorialSelection selection) {
        return drafting.generateForAuto(workId, requestKey, decision, selection);
    }

    /**
     * Topic 自动线提交：除编辑决策与线内选择外，再冻结 Topic 快照/决策/认领身份。
     *
     * @param topic Topic 身份；旧 Vibe 自动线传 null
     */
    public ProductionReceiptVo generateForAuto(long workId, String requestKey,
                                               EditorialDecision decision,
                                               EditorialSelection selection,
                                               ProductionSubmitBo.TopicBinding topic) {
        return drafting.generateForAuto(workId, requestKey, decision, selection, topic);
    }

    /**
     * 当前版本的策划结论：人要在页面上改的就是它。
     *
     * <p>取的是当前版本冻结快照里的 selection.story，不是另存的一份：策划结论随冻结输入落盘，
     * 页面看到的必须与写稿时读的是同一份，否则人改的与片子讲的不是一回事。
     */
    @Override
    public NewsStoryVo story(long workId) {
        return drafting.story(workId);
    }

    /**
     * 按人工编辑后的策划结论重出片。
     *
     * <p>沿用上一版的选材与取数口径，只换 story 一个键：改故事是改「这条片子讲什么事」，
     * 不是改「拿哪份数据」。编辑不产片等于没编辑，所以这个接口直接出片。
     */
    @Override
    public ProductionReceiptVo reproduceWithStory(long workId, NewsStoryBo bo) {
        return drafting.reproduceWithStory(workId, bo);
    }

    /**
     * 自动纠错路径：后台线程没有会话，跳过对象级权限，编辑者记自动演员。
     *
     * <p>与人工路径走同一套校验——自动改故事不是绕过契约闸的口子。
     */
    public ProductionReceiptVo reproduceWithStoryForAuto(long workId, NewsStoryBo bo, long actor) {
        return drafting.reproduceWithStoryForAuto(workId, bo, actor);
    }

    @Override
    public PageResult<NewsVideoVersionVo> versions(long workId, PageQuery pageQuery) {
        return versions.versions(workId, pageQuery);
    }

    @Override
    public NewsVideoVersionVo version(long workId, long versionId) {
        return versions.version(workId, versionId);
    }

    /**
     * 审片队列只按 review_status 过滤，不预先剔除渲染失败的版本：把它藏起来会让
     * 「生成了却没得审」变成看不见的问题。页面按 taskStatus 区分能不能审。
     */
    @Override
    public PageResult<NewsVideoVersionVo> reviewQueue(PageQuery pageQuery) {
        return versions.reviewQueue(pageQuery);
    }

    /** 发布记录包含未决尝试；上传中、结果未知与平台已发布不能混作同一事实。 */
    @Override
    public PageResult<NewsVideoVersionVo> published(PageQuery pageQuery) {
        return versions.published(pageQuery);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public NewsVideoVersionVo review(long workId, long versionId, NewsReviewBo bo) {
        return versions.reviewAs(workId, versionId, bo, access.requireActor(), false);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public NewsVideoVersionVo publish(long workId, long versionId, NewsPublishBo bo) {
        return publishing.publish(workId, versionId, bo);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public NewsVideoVersionVo backfillPublishUrl(long workId, long versionId, NewsPublishUrlBo bo) {
        return publishing.backfillPublishUrl(workId, versionId, bo);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public NewsVideoVersionVo confirm(long workId, long versionId, NewsReviewBo bo) {
        return confirmAs(workId, versionId, bo, access.requireActor(), false);
    }

    /**
     * 自动模式：后台线程没有会话，用系统账号写确认与回执。
     * 走的仍是同一套校验与幂等规则，变的只有操作人来源。
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public NewsVideoVersionVo confirmForAuto(long workId, long versionId, long actor) {
        return confirmAs(workId, versionId, null, actor, true);
    }

    /**
     * 自动发布只认落盘的审稿 PASS。没有这条记录就是没审过：历史版本、审稿异常、
     * 只调过审稿但没写回，一律不允许自动发布。fail closed 而不是 fail open，
     * 因为没有记录就无法证明审稿发生过。
     */
    public static void checkEditorialPass(String raw) {
        org.dromara.heron.kernel.support.PublishGateChecks.checkEditorialPass(raw);
    }

    /**
     * 自动发布前的视觉审稿校验：报告缺失、不可解析、无结论或未通过一律拒绝。
     *
     * @throws HeronBusinessException 409，fail-closed——「审稿没跑成」不能当默认通过
     */
    public static void checkVisualPass(String qualityReport) {
        org.dromara.heron.kernel.support.PublishGateChecks.checkVisualPass(qualityReport);
    }

    public record PreparedPublish(NewsVideoVersionVo reviewed, PublishRequest request, Long attemptId) { }

    private NewsVideoVersionVo confirmAs(long workId, long versionId, NewsReviewBo bo, long actor, boolean system) {
        PreparedPublish prepared = shortTransaction().execute(status -> prepareConfirm(workId, versionId, bo, actor, system));
        if (prepared == null) throw VideoWorkSupport.conflict("publish_attempt_conflict", "发布准备事务没有返回结果");
        if (prepared.request() == null) return support.withPublishAttempt(prepared.reviewed());
        try {
            PublishReceipt receipt = publishAdapter.publish(prepared.request());
            NewsVideoVersionVo result = shortTransaction().execute(status ->
                finishConfirm(workId, versionId, prepared.attemptId(), receipt, actor, system));
            if (result == null) throw VideoWorkSupport.conflict("publish_attempt_conflict", "发布回执事务没有返回结果");
            return support.withPublishAttempt(result);
        } catch (RuntimeException failure) {
            String code = failure instanceof HeronBusinessException business ? business.getCode() : "publish_result_failed";
            try {
                shortTransaction().executeWithoutResult(status -> publishAttempts.unknown(prepared.attemptId(), code, support.now()));
            } catch (RuntimeException unavailable) {
                // 最初的started已提交：即使故障标记也写不进去，下一次仍会被它阻止。
                log.warn("发布结果未落盘，保留原始尝试保护 attemptId={}", prepared.attemptId());
            }
            throw new HeronBusinessException(503, "news_publish_unknown",
                "发布结果尚未确认，请先核对尝试 " + prepared.attemptId() + "，系统不会重复上传");
        }
    }

    public PreparedPublish prepareConfirm(long workId, long versionId, NewsReviewBo bo, long actor, boolean system) {
        return publishing.prepareConfirm(workId, versionId, bo, actor, system);
    }

    public NewsVideoVersionVo finishConfirm(long workId, long versionId, long attemptId, PublishReceipt receipt,
                                     long actor, boolean system) {
        return publishing.finishConfirm(workId, versionId, attemptId, receipt, actor, system);
    }

    private TransactionTemplate shortTransaction() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tx;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public NewsVideoVersionVo resolvePublishAttempt(long workId, long versionId, long attemptId, NewsPublishResolveBo bo) {
        return publishing.resolvePublishAttempt(workId, versionId, attemptId, bo);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public NewsFileVo preview(long workId, long versionId, String artifactId) {
        return files.preview(workId, versionId, artifactId);
    }

    /**
     * 补充评审抽帧：只读，不加锁也不落库。
     *
     * <p>帧是给人的画面证据，不改写质量报告，也不影响任何闸。
     */
    @Override
    public List<QualityFrameVo> qualityFrames(long workId, long versionId) {
        return files.qualityFrames(workId, versionId);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public NewsFileVo download(long workId, long versionId, String artifactId, String videoSha256) {
        return files.download(workId, versionId, artifactId, videoSha256);
    }

    /** 仅内部显式调用；无默认调度、无 HTTP 删除接口。每项失败返回安全原因，审核事实不变。 */
    public List<NewsCleanupVo> cleanupExpired(boolean dryRun) {
        return files.cleanupExpired(dryRun);
    }
}
