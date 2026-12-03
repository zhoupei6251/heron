package org.dromara.heron.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.vo.ArtifactVo;
import org.dromara.heron.service.IArtifactCatalogService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 产物目录查询入口；下载仍走受保护的现有产物接口。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron")
public class ArtifactController extends BaseController {

    private final IArtifactCatalogService artifacts;

    /**
     * 查询项目产物。
     *
     * @param projectId 项目 ID
     * @return 产物列表
     */
    @SaCheckPermission("heron:project:query")
    @GetMapping("/projects/{projectId}/artifacts")
    public R<List<ArtifactVo>> projectArtifacts(@PathVariable long projectId) {
        return R.ok(artifacts.listByProject(projectId));
    }

    /**
     * 查询某次 Run 的产物。
     *
     * @param runId Run ID
     * @return 产物列表
     */
    @SaCheckPermission("heron:project:query")
    @GetMapping("/runs/{runId}/artifacts")
    public R<List<ArtifactVo>> runArtifacts(@PathVariable long runId) {
        return R.ok(artifacts.listByRun(runId));
    }
}
