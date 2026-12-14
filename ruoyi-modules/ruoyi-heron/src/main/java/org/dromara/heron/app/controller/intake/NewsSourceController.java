package org.dromara.heron.app.controller.intake;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import jakarta.validation.groups.Default;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.bo.NewsSourceBo;
import org.dromara.heron.domain.bo.NewsNowEnableBo;
import org.dromara.heron.domain.bo.NewsSourceQuery;
import org.dromara.heron.domain.vo.NewsNowPlatformVo;
import org.dromara.heron.domain.vo.NewsSourceVo;
import org.dromara.heron.api.INewsSourceService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 新闻来源维护与手动采集。
 *
 * <p>采集只接受已登记来源的 id，不接受任意 URL；保存时地址只做结构校验，
 * 出网目标仍由部署白名单与地址策略在采集时裁决。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/newsSource")
public class NewsSourceController extends BaseController {
    private final INewsSourceService sources;

    /**
     * 分页查询来源，支持名称、类型与启用状态过滤。
     *
     * <p>权限 {@code heron:newsSource:list}。
     *
     * @param query 筛选条件；时间范围走 {@code params}
     * @return 来源分页结果
     */
    @SaCheckPermission("heron:newsSource:list")
    @GetMapping("/list")
    public R<PageResult<NewsSourceVo>> list(NewsSourceQuery query) { return R.ok(sources.list(query)); }

    /**
     * 来源详情。
     *
     * <p>权限 {@code heron:newsSource:query}。
     *
     * @param id 来源 ID
     * @return 来源详情
     * @throws org.dromara.heron.domain.HeronAccessException 来源不存在（服务层统一 404）
     */
    @SaCheckPermission("heron:newsSource:query")
    @GetMapping("/{id}")
    public R<NewsSourceVo> get(@PathVariable long id) { return R.ok(sources.query(id)); }

    /**
     * 新增来源。
     *
     * <p>权限 {@code heron:newsSource:add}。
     *
     * @param bo 名称、类型、地址、采集周期与两个开关；地址只做结构校验
     * @throws org.dromara.heron.domain.HeronBusinessException 地址为 IP 直连或 NewsNow 地址缺平台 id（400）、
     *         保存失败（409 {@code news_source_write}）
     */
    @SaCheckPermission("heron:newsSource:add")
    @RepeatSubmit
    @Log(title = "新闻来源", businessType = BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping
    public R<Void> add(@RequestBody @Valid NewsSourceBo bo) {
        sources.add(bo);
        return R.ok();
    }

    /**
     * 修改来源；{@code auto} 为空时保留原值。
     *
     * <p>编辑同时校验默认组与 EditGroup：只传一个组会静默跳过另一组的约束。
     * 权限 {@code heron:newsSource:edit}。
     *
     * @param bo 来源内容
     * @throws org.dromara.heron.domain.HeronAccessException    来源不存在（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 地址非法（400）、保存失败（409 {@code news_source_write}）
     */
    @SaCheckPermission("heron:newsSource:edit")
    @RepeatSubmit
    @Log(title = "新闻来源", businessType = BusinessType.UPDATE, isSaveRequestData = false, isSaveResponseData = false)
    @PutMapping
    public R<Void> edit(@RequestBody @Validated({Default.class, EditGroup.class}) NewsSourceBo bo) {
        sources.edit(bo);
        return R.ok();
    }

    /**
     * 删除来源。
     *
     * <p>权限 {@code heron:newsSource:remove}。
     *
     * @param id 来源 ID
     * @throws org.dromara.heron.domain.HeronAccessException 来源不存在（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 删除失败（409 {@code news_source_write}）
     */
    @SaCheckPermission("heron:newsSource:remove")
    @Log(title = "新闻来源", businessType = BusinessType.DELETE, isSaveRequestData = false, isSaveResponseData = false)
    @DeleteMapping("/{id}")
    public R<Void> remove(@PathVariable long id) {
        sources.remove(id);
        return R.ok();
    }

    /**
     * 立即采集一个来源。
     *
     * <p>手动采集是短事务外的受控出网，同来源并发由租约 CAS 挡下；失败原因先如实入库，再把异常原样抛出。
     * 权限 {@code heron:newsSource:fetch}。
     *
     * @param id 来源 ID
     * @throws org.dromara.heron.domain.HeronAccessException 来源不存在（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 正在采集（409 {@code news_fetch_running}）、
     *         来源已停用（409 {@code news_source_disabled}），以及采集器抛出的原始业务异常
     */
    @SaCheckPermission("heron:newsSource:fetch")
    @Log(title = "采集新闻来源", businessType = BusinessType.UPDATE, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/fetch")
    public R<Void> fetch(@PathVariable long id) {
        sources.fetch(id);
        return R.ok();
    }

    /**
     * NewsNow 平台目录：只读，地址由部署基址拼出，前端据此批量启用。
     *
     * <p>权限 {@code heron:newsSource:list}。
     *
     * @return 平台列表，{@code enabled} 表示同平台来源已存在
     */
    @SaCheckPermission("heron:newsSource:list")
    @GetMapping("/newsnow/platforms")
    public R<List<NewsNowPlatformVo>> newsnowPlatforms() {
        return R.ok(sources.newsnowPlatforms());
    }

    /**
     * 批量把平台目录里的平台建成 newsnow 来源，已存在的跳过。
     *
     * <p>权限 {@code heron:newsSource:add}。
     *
     * @param bo 平台 ID 列表，最多 100 个
     * @return 本次新建的来源条数
     * @throws org.dromara.heron.domain.HeronBusinessException 未知平台（400 {@code news_source_platform}）、
     *         保存失败（409 {@code news_source_write}）
     */
    @SaCheckPermission("heron:newsSource:add")
    @RepeatSubmit
    @Log(title = "启用 NewsNow 平台", businessType = BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/newsnow/enable")
    public R<Integer> enableNewsnow(@RequestBody @Valid NewsNowEnableBo bo) {
        return R.ok(sources.enableNewsnow(bo.getPlatformIds()));
    }
}
