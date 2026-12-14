package org.dromara.heron.app.controller.intake;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.bo.NewsCandidateBo;
import org.dromara.heron.domain.bo.NewsCandidateQuery;
import org.dromara.heron.domain.vo.NewsCandidateVo;
import org.dromara.heron.domain.vo.VideoWorkVo;
import org.dromara.heron.api.IVideoWorkService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 团队新闻输入与认领；来源 CRUD 留给 N2，不开放任意 URL 抓取。
 *
 * <p>列表与详情依赖服务层的 {@code heron:newsCandidate:list}/{@code query} 检查，
 * 认领额外要求 {@code heron:newsCandidate:claim}，不满足时统一按 404 隐藏。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/newsCandidate")
public class NewsCandidateController extends BaseController {
    private final IVideoWorkService news;

    /**
     * 分页查询候选，支持标题、是否已认领与时间范围过滤。
     *
     * <p>权限 {@code heron:newsCandidate:list}（方法注解，服务层再校验一次）。
     *
     * @param query 筛选条件；时间范围走 {@code params}
     * @return 候选分页结果
     */
    @SaCheckPermission("heron:newsCandidate:list")
    @GetMapping("/list")
    public R<PageResult<NewsCandidateVo>> list(NewsCandidateQuery query) { return R.ok(news.candidates(query)); }

    /**
     * 候选详情。
     *
     * @param id 候选 ID
     * @return 候选详情
     * @throws org.dromara.heron.domain.HeronAccessException 不存在或缺 {@code heron:newsCandidate:query}（统一 404）
     */
    @GetMapping("/{id}")
    public R<NewsCandidateVo> get(@PathVariable long id) { return R.ok(news.candidate(id)); }

    /**
     * 手工新增候选；入队前照常做去重与打分。
     *
     * <p>权限 {@code heron:newsCandidate:manual}。
     *
     * @param bo 标题与摘要（只接收文本，不接收来源 URL、认领或发布状态）
     * @return 新增或命中去重后的候选
     * @throws org.dromara.heron.domain.HeronBusinessException 标题/摘要非法（400 {@code news_invalid_input}）
     */
    @SaCheckPermission("heron:newsCandidate:manual")
    @RepeatSubmit
    @Log(title = "手工新闻候选", businessType = BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/manual")
    public R<NewsCandidateVo> manual(@RequestBody NewsCandidateBo bo) { return R.ok(news.addManual(bo)); }

    /**
     * 认领候选并创建作品。
     *
     * <p>持久认领语义允许同用户重放，不由短期防重缓存提前拒绝。
     * 权限 {@code heron:newsCandidate:claim}（服务层检查）。
     *
     * @param id 候选 ID
     * @return 认领产生的作品；同一用户重复认领返回已有作品
     * @throws org.dromara.heron.domain.HeronAccessException 候选不存在（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 已被其他用户认领或作品创建失败（409 {@code news_already_claimed}/{@code news_claim_failed}）
     */
    @Log(title = "认领新闻候选", businessType = BusinessType.UPDATE, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/claim")
    public R<VideoWorkVo> claim(@PathVariable long id) { return R.ok(news.claim(id)); }
}
