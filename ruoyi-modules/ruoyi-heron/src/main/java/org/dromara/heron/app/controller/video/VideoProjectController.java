package org.dromara.heron.app.controller.video;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.bo.VideoProjectBo;
import org.dromara.heron.domain.bo.VideoProjectQueryBo;
import org.dromara.heron.domain.bo.VideoProjectRunBo;
import org.dromara.heron.domain.vo.ProjectRunVo;
import org.dromara.heron.domain.vo.VideoProjectVo;
import org.dromara.heron.api.IVideoProjectService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 视频项目入口：项目库、创建、编辑与发起 Run。
 *
 * <p>权限统一在 {@code heron:project:*} 下；写接口带 {@code @RepeatSubmit}，Run 发起另有在途校验。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/projects")
public class VideoProjectController extends BaseController {

    private final IVideoProjectService projects;

    /**
     * 分页查询视频项目。
     *
     * <p>权限 {@code heron:project:list}。
     *
     * @param bo        查询条件；时间范围走 {@code params}
     * @param pageQuery 分页参数
     * @return 项目分页结果
     */
    @SaCheckPermission("heron:project:list")
    @GetMapping("/list")
    public R<PageResult<VideoProjectVo>> list(VideoProjectQueryBo bo, PageQuery pageQuery) {
        return R.ok(projects.queryPageList(bo, pageQuery));
    }

    /**
     * 查询项目详情，包含活动 Run 的实时状态。
     *
     * <p>权限 {@code heron:project:query}。
     *
     * @param id 项目 ID
     * @return 项目详情
     */
    @SaCheckPermission("heron:project:query")
    @GetMapping("/{id}")
    public R<VideoProjectVo> get(@PathVariable long id) {
        return R.ok(projects.queryById(id));
    }

    /**
     * 新建视频项目。
     *
     * <p>权限 {@code heron:project:add}。
     *
     * @param bo 项目参数
     * @return 新建后的项目
     */
    @SaCheckPermission("heron:project:add")
    @Log(title = "视频项目", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping
    public R<VideoProjectVo> add(@Validated(AddGroup.class) @RequestBody VideoProjectBo bo) {
        return R.ok(projects.insertByBo(bo));
    }

    /**
     * 编辑视频项目；运行中项目拒绝修改。
     *
     * <p>权限 {@code heron:project:edit}。
     *
     * @param bo 项目参数，必须携带 revision
     * @return 更新后的项目
     */
    @SaCheckPermission("heron:project:edit")
    @Log(title = "视频项目", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PutMapping
    public R<VideoProjectVo> edit(@Validated(EditGroup.class) @RequestBody VideoProjectBo bo) {
        return R.ok(projects.updateByBo(bo));
    }

    /**
     * 发起一次 Run；项目已有在途 Run 时返回 409。
     *
     * <p>权限 {@code heron:project:generate}。
     *
     * @param id 项目 ID
     * @param bo 运行参数
     * @return 新 Run 的凭据
     */
    @SaCheckPermission("heron:project:generate")
    @Log(title = "发起项目运行", businessType = BusinessType.OTHER)
    @RepeatSubmit
    @PostMapping("/{id}/runs")
    public R<ProjectRunVo> createRun(@PathVariable long id, @Validated @RequestBody VideoProjectRunBo bo) {
        return R.ok(projects.createRun(id, bo));
    }

    /**
     * 查询项目历史 Run。
     *
     * <p>权限 {@code heron:project:query}。
     *
     * @param id 项目 ID
     * @return Run 列表
     */
    @SaCheckPermission("heron:project:query")
    @GetMapping("/{id}/runs")
    public R<List<ProjectRunVo>> runs(@PathVariable long id) {
        return R.ok(projects.queryRuns(id));
    }
}
