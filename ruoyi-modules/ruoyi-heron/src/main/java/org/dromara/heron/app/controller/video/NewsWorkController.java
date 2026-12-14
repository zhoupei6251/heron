package org.dromara.heron.app.controller.video;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.bo.*;
import org.dromara.heron.domain.vo.*;
import org.dromara.heron.api.IVideoWorkService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 新闻作品、版本、审核和受保护文件；按 ID 的权限由业务层统一返回真实 404。
 *
 * <p>列表、审片队列与发布记录在方法上挂按钮权限；按 ID 的查询、草稿、生成、预览与下载
 * 依赖服务层的对象级判定（本人或 Vibe 全量权限 + 具体动作权限），不满足时统一按 404 隐藏。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/newsWork")
public class NewsWorkController extends BaseController {

    private static final Pattern RANGE = Pattern.compile("bytes=(\\d{0,18})-(\\d{0,18})");
    private static final long[] UNSATISFIED = {-1, -1};
    private final IVideoWorkService news;

    /**
     * 分页查询作品，支持标题、候选 ID 与更新时间范围过滤。
     *
     * <p>非全量权限用户只看到自己的作品；权限 {@code heron:newsWork:list}（服务层再校验一次）。
     *
     * @param query 筛选条件；时间范围走 {@code params.beginUpdateTime}/{@code endUpdateTime}
     * @return 作品分页结果
     */
    @SaCheckPermission("heron:newsWork:list")
    @GetMapping("/list")
    public R<PageResult<NewsWorkVo>> list(NewsWorkQuery query) { return R.ok(news.queryPageList(query)); }

    /**
     * 作品详情。
     *
     * <p>对象级权限：本人或拥有 Vibe 全量权限，且具备 {@code heron:newsWork:query}。
     *
     * @param id 作品 ID
     * @return 作品详情
     * @throws org.dromara.heron.domain.HeronAccessException 不存在或无权查看（统一 404）
     */
    @GetMapping("/{id}")
    public R<NewsWorkVo> get(@PathVariable long id) { return R.ok(news.queryById(id)); }

    /**
     * 保存人工编辑后的稿件草稿，用 {@code expectedRevision} 做乐观锁。
     *
     * <p>对象级权限要求 {@code heron:newsWork:edit}。
     *
     * @param id 作品 ID
     * @param bo 下一版标题、草稿、模板与声音；{@code expectedRevision} 必须等于当前版本
     * @return 更新后的作品
     * @throws org.dromara.heron.domain.HeronAccessException 作品不存在或无权编辑（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 输入非法（400 {@code news_invalid_input}）、
     *         草稿已被其他操作更新（409 {@code news_revision_conflict}）
     */
    @RepeatSubmit
    @Log(title = "新闻草稿", businessType = BusinessType.UPDATE, isSaveRequestData = false, isSaveResponseData = false)
    @PutMapping("/{id}/draft")
    public R<NewsWorkVo> draft(@PathVariable long id, @RequestBody NewsDraftBo bo) { return R.ok(news.saveDraft(id, bo)); }

    /**
     * 提交生产，返回任务回执。
     *
     * <p>同一作品同一版本的重复提交走 {@code requestKey} 幂等键收敛，不重复起任务。
     * 对象级权限要求 {@code heron:newsWork:generate}。
     *
     * @param id 作品 ID
     * @param bo 幂等键与预期修订号，不携带可变草稿内容
     * @return 任务回执（任务 ID、执行队列 bizType、版本与初始状态）
     * @throws org.dromara.heron.domain.HeronAccessException 作品不存在或无权操作（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 请求不合法（400）、
     *         同一请求键对应不同输入（409 {@code production_request_conflict}）等提交准入失败
     */
    @Log(title = "新闻生成", businessType = BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/generate")
    public R<ProductionReceiptVo> generate(@PathVariable long id, @RequestBody NewsGenerateBo bo) { return R.ok(news.generate(id, bo)); }

    /**
     * 当前版本的策划结论与可编辑范围：只有数据证据与趋势证据来源带策划结论。
     *
     * <p>权限 {@code heron:newsWork:query}（方法注解 + 服务层对象判定）。
     *
     * @param id 作品 ID
     * @return 策划结论、当前版本与该证据来源允许的叙事/张力等枚举
     * @throws org.dromara.heron.domain.HeronAccessException 作品不存在或无权查看（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 还没有版本（404 {@code news_story_not_found}）、
     *         该证据来源没有策划结论（400 {@code news_story_not_found}）
     */
    @SaCheckPermission("heron:newsWork:query")
    @GetMapping("/{id}/story")
    public R<NewsStoryVo> story(@PathVariable long id) { return R.ok(news.story(id)); }

    /**
     * 按人工编辑后的策划结论重出片：改故事不改选材，故事不落到片子上等于没改。
     *
     * <p>沿用上一版选材，只换策划结论；对象级权限要求 {@code heron:newsWork:generate}。
     *
     * @param id 作品 ID
     * @param bo 幂等键、预期修订号与编辑后的 story/1
     * @return 任务回执
     * @throws org.dromara.heron.domain.HeronAccessException 作品不存在或无权操作（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 输入非法（400）、策划结论不成立（409）、
     *         数据源不可用（503 {@code news_story_dataset_unavailable}）
     */
    @SaCheckPermission("heron:newsWork:generate")
    @Log(title = "编辑策划结论出片", businessType = BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/story/reproduce")
    public R<ProductionReceiptVo> reproduceWithStory(@PathVariable long id, @RequestBody NewsStoryBo bo) {
        return R.ok(news.reproduceWithStory(id, bo));
    }

    /**
     * 分页查询作品的视频版本，按版本号倒序。
     *
     * <p>对象级权限要求 {@code heron:newsWork:query}。
     *
     * @param id   作品 ID
     * @param page 分页参数
     * @return 版本分页结果
     * @throws org.dromara.heron.domain.HeronAccessException 作品不存在或无权查看（统一 404）
     */
    @GetMapping("/{id}/versions")
    public R<PageResult<NewsVideoVersionVo>> versions(@PathVariable long id, PageQuery page) { return R.ok(news.versions(id, page)); }

    /**
     * 审片队列：跨作品的待审版本，供审片中心一屏处理。
     *
     * <p>只按 {@code review_status=pending} 过滤，不预先剔除渲染失败的版本；
     * 非全量权限用户只看到自己的版本。权限 {@code heron:newsWork:review}。
     *
     * @param page 分页参数
     * @return 待审版本分页结果
     */
    @SaCheckPermission("heron:newsWork:review")
    @GetMapping("/review/queue")
    public R<PageResult<NewsVideoVersionVo>> reviewQueue(PageQuery page) { return R.ok(news.reviewQueue(page)); }

    /**
     * 发布记录：已有发布事实的版本，含沙箱与命令行提交，回执与链接一并返回。
     *
     * <p>非全量权限用户只看到自己的版本。权限 {@code heron:newsWork:list}。
     *
     * @param page 分页参数
     * @return 已发布版本分页结果
     */
    @SaCheckPermission("heron:newsWork:list")
    @GetMapping("/published")
    public R<PageResult<NewsVideoVersionVo>> published(PageQuery page) { return R.ok(news.published(page)); }

    /**
     * 版本详情：版本必须属于指定作品，且作品具备 {@code heron:newsWork:query} 或为本人所有。
     *
     * @param id        作品 ID
     * @param versionId 版本 ID
     * @return 版本详情（含发布尝试）
     * @throws org.dromara.heron.domain.HeronAccessException 作品/版本不存在或无权查看（统一 404）
     */
    @GetMapping("/{id}/versions/{versionId}")
    public R<NewsVideoVersionVo> version(@PathVariable long id, @PathVariable long versionId) { return R.ok(news.version(id, versionId)); }

    /**
     * 记录审片结论（通过/驳回）；只落审核意见，不触发发布。
     *
     * <p>必须同时绑定联络表与 MP4 的完整 SHA-256；驳回必须写理由。
     * 对象级权限要求 {@code heron:newsWork:review}。
     *
     * @param id        作品 ID
     * @param versionId 版本 ID
     * @param bo        决议、双指纹与理由
     * @return 更新后的版本
     * @throws org.dromara.heron.domain.HeronAccessException 作品/版本不存在或无权审片（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 决议/指纹/理由非法（400）、
     *         指纹不匹配或版本不在待审状态（409）
     */
    @SaCheckPermission("heron:newsWork:review")
    @Log(title = "新闻审片", businessType = BusinessType.UPDATE, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/versions/{versionId}/review")
    public R<NewsVideoVersionVo> review(@PathVariable long id, @PathVariable long versionId, @RequestBody NewsReviewBo bo) {
        return R.ok(news.review(id, versionId, bo));
    }

    /**
     * 一次确认：批准即由发布适配器出回执，拒绝只落审核结论。手动模式下唯一的人工动作。
     *
     * <p>需要同时具备审片与发布权限（{@code heron:newsWork:review}、{@code heron:newsWork:publish}）；
     * 批准时会核对双指纹与版本状态，随后由发布适配器出回执。
     *
     * @param id        作品 ID
     * @param versionId 版本 ID
     * @param bo        审片决议、双指纹与理由
     * @return 更新后的版本（含回执与发布尝试）
     * @throws org.dromara.heron.domain.HeronAccessException 作品/版本不存在或无权操作（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 决议/指纹/理由非法（400）、
     *         指纹不匹配或版本不在待审状态、发布冲突或已有未核对尝试（409）、
     *         未配置发布账号（503）、发布结果未知（503 {@code news_publish_unknown}）
     */
    @SaCheckPermission({"heron:newsWork:review", "heron:newsWork:publish"})
    @Log(title = "新闻确认发布", businessType = BusinessType.UPDATE, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/versions/{versionId}/confirm")
    public R<NewsVideoVersionVo> confirm(@PathVariable long id, @PathVariable long versionId, @RequestBody NewsReviewBo bo) {
        return R.ok(news.confirm(id, versionId, bo));
    }

    /**
     * 人工发布回执：只写已审且指纹仍匹配的版本，同一版本重复回填不产生第二条发布事实。
     *
     * <p>对象级权限要求 {@code heron:newsWork:publish}。
     *
     * @param id        作品 ID
     * @param versionId 版本 ID
     * @param bo        作品链接、账号、发布时间与成片 SHA-256
     * @return 更新后的版本
     * @throws org.dromara.heron.domain.HeronAccessException 作品/版本不存在或无权发布（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 回执字段非法（400）、
     *         存在未核对完的发布尝试（409 {@code news_publish_resolve_required}）等
     */
    @SaCheckPermission("heron:newsWork:publish")
    @Log(title = "人工发布回执", businessType = BusinessType.UPDATE, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/versions/{versionId}/publish")
    public R<NewsVideoVersionVo> publish(@PathVariable long id, @PathVariable long versionId, @RequestBody NewsPublishBo bo) {
        return R.ok(news.publish(id, versionId, bo));
    }

    /**
     * 补回作品链接：命令行发布不回传链接，人从抖音后台复制一次填进来。
     *
     * <p>对象级权限要求 {@code heron:newsWork:publish}。
     *
     * @param id        作品 ID
     * @param versionId 版本 ID
     * @param bo        抖音作品链接
     * @return 更新后的版本
     * @throws org.dromara.heron.domain.HeronAccessException 作品/版本不存在或无权操作（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 链接非法（400）、
     *         来源不是命令行发布/尚未提交/已有链接（409）
     */
    @SaCheckPermission("heron:newsWork:publish")
    @Log(title = "补作品链接", businessType = BusinessType.UPDATE, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/versions/{versionId}/publish-url")
    public R<NewsVideoVersionVo> publishUrl(@PathVariable long id, @PathVariable long versionId, @RequestBody NewsPublishUrlBo bo) {
        return R.ok(news.backfillPublishUrl(id, versionId, bo));
    }

    /**
     * 审片专用文件流：内联返回，不赋予正式下载权。
     *
     * <p>对象级权限要求 {@code heron:newsWork:reviewPreview}；带 Range 时回 206，便于拖动进度条。
     *
     * @param id         作品 ID
     * @param versionId  版本 ID
     * @param artifactId 产物 ID
     * @param request    用于读取 Range
     * @param response   响应流
     * @throws java.io.IOException 写响应失败
     */
    @GetMapping("/{id}/versions/{versionId}/preview/{artifactId}")
    public void preview(@PathVariable long id, @PathVariable long versionId, @PathVariable String artifactId,
                        HttpServletRequest request, HttpServletResponse response) throws IOException {
        try (NewsFileVo file = news.preview(id, versionId, artifactId)) { stream(file, response, false, request); }
    }

    /**
     * 补充评审：按字幕实测区间从成片抽帧，给审片的人看画面。
     *
     * <p>帧只回给页面，不落库、不当产物，也不改写质量报告——它不参与任何闸。
     * 对象级权限要求 {@code heron:newsWork:review}。
     *
     * @param id        作品 ID
     * @param versionId 版本 ID
     * @return 抽帧结果
     * @throws org.dromara.heron.domain.HeronAccessException 作品/版本不存在或无权查看（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 版本没有成片（410 {@code news_files_expired}）
     */
    @SaCheckPermission("heron:newsWork:review")
    @GetMapping("/{id}/versions/{versionId}/quality-frames")
    public R<List<QualityFrameVo>> qualityFrames(@PathVariable long id, @PathVariable long versionId) {
        return R.ok(news.qualityFrames(id, versionId));
    }

    /**
     * 裁决一次结果未知的发布尝试：确认成功则补回执，确认失败则允许重新发布。
     *
     * <p>对象级权限要求 {@code heron:newsWork:publish}。
     *
     * @param id        作品 ID
     * @param versionId 版本 ID
     * @param attemptId 发布尝试 ID
     * @param bo        结论与成片指纹；判成功时还要带完整回执
     * @return 更新后的版本
     * @throws org.dromara.heron.domain.HeronAccessException 作品/版本不存在、无权操作或尝试不属于该版本（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 结论/指纹不匹配（400）、
     *         回执指纹/账号不一致、尝试不可裁决或已有发布事实（409）
     */
    @SaCheckPermission("heron:newsWork:publish")
    @Log(title = "核对发布尝试", businessType = BusinessType.UPDATE, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/versions/{versionId}/publish-attempts/{attemptId}/resolve")
    public R<NewsVideoVersionVo> resolvePublishAttempt(@PathVariable long id, @PathVariable long versionId,
                                                     @PathVariable long attemptId, @RequestBody NewsPublishResolveBo bo) {
        return R.ok(news.resolvePublishAttempt(id, versionId, attemptId, bo));
    }

    /**
     * 正式下载成片：只返回已审且双指纹仍匹配的 MP4，以附件形式流式输出。
     *
     * <p>对象级权限要求 {@code heron:newsWork:download}；带 Range 时回 206。
     *
     * @param id          作品 ID
     * @param versionId   版本 ID
     * @param artifactId  产物 ID
     * @param videoSha256 期望的成片 SHA-256
     * @param request     用于读取 Range
     * @param response    响应流
     * @throws java.io.IOException 写响应失败
     */
    @Log(title = "新闻正式下载", businessType = BusinessType.EXPORT, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/versions/{versionId}/download")
    public void download(@PathVariable long id, @PathVariable long versionId, @RequestParam String artifactId,
                         @RequestParam String videoSha256, HttpServletRequest request,
                         HttpServletResponse response) throws IOException {
        try (NewsFileVo file = news.download(id, versionId, artifactId, videoSha256)) { stream(file, response, true, request); }
    }

    /**
     * 带 Range 时必须回 206 + Content-Range，否则审片的 mp4 拖不动进度条；没有 Range 头时与原来一样回完整体。
     * 归属与哈希已由业务层校验过，这里只搬运区间。
     */
    private void stream(NewsFileVo file, HttpServletResponse response, boolean attachment,
                        HttpServletRequest request) throws IOException {
        long total = file.bytes();
        long[] range = rangeOf(request.getHeader("Range"), total);
        if (range == UNSATISFIED) {
            unsatisfiable(response, total);
            return;
        }
        response.setContentType(file.mediaType());
        response.setContentLengthLong(total);
        response.setHeader("Content-Disposition", (attachment ? "attachment" : "inline") + "; filename=\"" + file.fileName() + "\"");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-SHA256", file.sha256());
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Accept-Ranges", "bytes");
        if (range == null) {
            file.content().transferTo(response.getOutputStream());
            return;
        }
        response.setStatus(HttpServletResponse.SC_PARTIAL_CONTENT);
        long start = range[0];
        long end = range[1];
        // shortcut: 对象存储模式下这里从 0 起跳读，远端 Range 会把前缀重新拉一遍（实测 7 MB 片段的末 500 B 约 4 秒）。
        // 前端目前取整段 blob 播放，走不到这条分支；要做断点续传就改成带 range 的 GetObject。
        response.setContentLengthLong(end - start + 1);
        response.setHeader("Content-Range", "bytes " + start + "-" + end + "/" + total);
        InputStream input = file.content();
        input.skipNBytes(start);
        OutputStream output = response.getOutputStream();
        byte[] buffer = new byte[8192];
        long remaining = end - start + 1;
        while (remaining > 0) {
            int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (read < 0) {
                break;
            }
            output.write(buffer, 0, read);
            remaining -= read;
        }
        output.flush();
    }

    /** 回 416 并带 {@code bytes *}{@code /total}，告诉客户端文件的实际长度。 */
    private static void unsatisfiable(HttpServletResponse response, long total) {
        response.setStatus(HttpServletResponse.SC_REQUESTED_RANGE_NOT_SATISFIABLE);
        response.setHeader("Content-Range", "bytes */" + total);
    }

    /** 单段闭区间：null 表示回整段，UNSATISFIED 表示 416。多段等不认识的写法按无 Range 处理。 */
    static long[] rangeOf(String header, long total) {
        Matcher range = header == null ? null : RANGE.matcher(header);
        if (range == null || !range.matches()) {
            return null;
        }
        String from = range.group(1);
        String to = range.group(2);
        if (from.isEmpty() && to.isEmpty()) {
            return UNSATISFIED;
        }
        long start;
        long end;
        if (from.isEmpty()) {
            // bytes=-N 是末尾 N 字节，不是从 N 开始。
            start = Math.max(0, total - Long.parseLong(to));
            end = total - 1;
        } else {
            start = Long.parseLong(from);
            end = to.isEmpty() ? total - 1 : Math.min(total - 1, Long.parseLong(to));
        }
        return start > end || start >= total ? UNSATISFIED : new long[] {start, end};
    }
}
