package org.dromara.heron.service;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.heron.domain.bo.*;
import org.dromara.heron.domain.vo.*;

import java.util.List;

/** 新闻候选、作品和人工审片业务入口。 */
public interface INewsWorkService {

    /** 分页查询候选，支持来源、状态与时间范围过滤。 */
    PageResult<NewsCandidateVo> candidates(NewsCandidateQuery query);

    /**
     * 候选详情。
     *
     * @throws org.dromara.heron.domain.HeronBusinessException 候选不存在（404）
     */
    NewsCandidateVo candidate(long candidateId);

    /** 人工新增候选，入队前照常做去重与打分。 */
    NewsCandidateVo addManual(NewsCandidateBo bo);

    /**
     * 领取候选并创建作品。
     *
     * @throws org.dromara.heron.domain.HeronBusinessException 候选不存在或已被领取（404/409）
     */
    NewsWorkVo claim(long candidateId);

    /** 分页查询作品。 */
    PageResult<NewsWorkVo> queryPageList(NewsWorkQuery query);

    /** 作品详情。 */
    NewsWorkVo queryById(long workId);

    /** 保存人工编辑后的稿件草稿；允许编辑的范围由当前阶段的契约决定。 */
    NewsWorkVo saveDraft(long workId, NewsDraftBo bo);

    /**
     * 提交生产，返回任务回执。
     *
     * <p>同一作品同一版本的重复提交走幂等键收敛，不重复起任务。
     */
    ProductionReceiptVo generate(long workId, NewsGenerateBo bo);

    /** 当前版本的策划结论与可编辑范围：只有数据看板线与趋势洞察线带策划结论。 */
    NewsStoryVo story(long workId);

    /** 按人工编辑后的策划结论重出片：沿用上一版选材，只换策划结论。 */
    ProductionReceiptVo reproduceWithStory(long workId, NewsStoryBo bo);

    /** 分页查询作品的视频版本，按版本号倒序。 */
    PageResult<NewsVideoVersionVo> versions(long workId, PageQuery page);

    /** 审片队列：跨作品的待审版本，供审片中心一屏处理。 */
    PageResult<NewsVideoVersionVo> reviewQueue(PageQuery page);

    /** 发布记录：已有发布事实的版本，含沙箱与命令行提交。 */
    PageResult<NewsVideoVersionVo> published(PageQuery page);

    /** 版本详情。 */
    NewsVideoVersionVo version(long workId, long versionId);

    /** 记录审片结论（通过/驳回）；只落审核意见，不触发发布。 */
    NewsVideoVersionVo review(long workId, long versionId, NewsReviewBo bo);

    /** 一次确认：批准即由发布适配器出回执，拒绝只落审核结论。手动模式的唯一人工动作。 */
    NewsVideoVersionVo confirm(long workId, long versionId, NewsReviewBo bo);

    /** 自动模式：后台线程没有会话，用系统账号走同一套确认与幂等规则。 */
    NewsVideoVersionVo confirmForAuto(long workId, long versionId, long actor);

    /** 人工发布回执：只写已审且指纹仍匹配的版本，同一版本重复回填不产生第二条发布事实。 */
    NewsVideoVersionVo publish(long workId, long versionId, NewsPublishBo bo);

    /** 命令行发布只在提交时留痕，作品链接事后人工补一次。 */
    NewsVideoVersionVo backfillPublishUrl(long workId, long versionId, NewsPublishUrlBo bo);

    /**
     * 裁决一次结果未知的发布尝试：确认成功则补回执，确认失败则允许重新发布。
     *
     * @throws org.dromara.heron.domain.HeronBusinessException 尝试不存在或已裁决（404/409）
     */
    NewsVideoVersionVo resolvePublishAttempt(long workId, long versionId, long attemptId, NewsPublishResolveBo bo);

    /** 审片专用文件入口，不赋予正式下载权。 */
    NewsFileVo preview(long workId, long versionId, String artifactId);

    /** 补充评审：按字幕实测区间从成片抽帧，帧只回给页面，不落库、不进质量报告。 */
    List<QualityFrameVo> qualityFrames(long workId, long versionId);

    /** 仅返回已审且双指纹仍匹配的 MP4。调用方负责关闭返回句柄。 */
    NewsFileVo download(long workId, long versionId, String artifactId, String videoSha256);
}
