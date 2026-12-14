package org.dromara.heron.app.controller.video;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.enums.ProductionStatus;
import org.dromara.heron.domain.bo.ProductionQueryBo;
import org.dromara.heron.domain.vo.ProductionCapabilitiesVo;
import org.dromara.heron.domain.vo.ProductionFileVo;
import org.dromara.heron.domain.vo.ProductionStepVo;
import org.dromara.heron.domain.vo.ProductionTaskVo;
import org.dromara.heron.api.IProductionService;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.video.pipeline.ProductionCapabilityService;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 任务中心：列表走按钮权限，按 ID 的查询、取消与证据下载先做对象判定。
 *
 * <p>对象级语义：超管直接放行，其余用户必须是任务所有者或拥有该执行队列全量权限，
 * 且具备对应动作权限；不满足时统一 404，不暴露任务是否存在。
 */
@RestController
@RequestMapping("/heron/production")
public class ProductionController {

    private final IProductionService productionService;
    private final ProductionCapabilityService capabilities;
    private final ProductionArtifactService artifacts;
    private final HeronAccessService access;

    /**
     * 构造任务中心入口；依赖由 Spring 注入。
     *
     * @param productionService 生产任务服务
     * @param capabilities      执行队列能力探测
     * @param artifacts         产物与证据存取
     * @param access            对象级权限判定
     */
    public ProductionController(IProductionService productionService,
                                ProductionCapabilityService capabilities,
                                ProductionArtifactService artifacts,
                                HeronAccessService access) {
        this.productionService = productionService;
        this.capabilities = capabilities;
        this.artifacts = artifacts;
        this.access = access;
    }

    /**
     * 分页查询生产任务，支持执行队列、状态与业务对象 ID 过滤。
     *
     * <p>非超管只能看到本人任务与拥有全量权限的执行队列；权限 {@code heron:production:list}。
     *
     * @param query     查询条件
     * @param pageQuery 分页参数
     * @return 任务分页结果
     */
    @SaCheckPermission(value = {"heron:production:list", "heron:articleProject:query"}, mode = SaMode.OR)
    @GetMapping("/list")
    public R<PageResult<ProductionTaskVo>> list(ProductionQueryBo query, PageQuery pageQuery) {
        return R.ok(productionService.queryPageList(query, pageQuery));
    }

    /**
     * Vibe（新闻）与音乐视频两条执行队列的本地执行条件（是否配置、可用、原因与并发容量），内容脱敏。
     *
     * <p>要求 {@code heron:newsWork:query} 或 {@code heron:musicVideo:query} 任一权限（服务层检查），
     * 这里不挂 {@code @SaCheckPermission}，是为了让两条队列各自的人都能看。
     *
     * @return Vibe 新闻队列与音乐视频队列的能力状态
     * @throws org.dromara.heron.domain.HeronAccessException 未登录或两个权限都没有（统一 404）
     */
    @GetMapping("/capabilities")
    public R<ProductionCapabilitiesVo> capabilities() {
        access.requireAnyPermission("heron:newsWork:query", "heron:musicVideo:query");
        return R.ok(capabilities.getCapabilities());
    }

    /**
     * 任务详情，附带阶段回执与用量明细。
     *
     * <p>对象级权限要求 {@code heron:production:query}。
     *
     * @param taskId 生产任务 ID
     * @return 任务详情
     * @throws org.dromara.heron.domain.HeronAccessException 任务不存在或无权查看（统一 404）
     */
    @GetMapping("/{taskId}")
    public R<ProductionTaskVo> getInfo(@PathVariable long taskId) {
        return R.ok(productionService.queryById(taskId));
    }

    /**
     * 取消生产任务：排队中直接置为已取消，执行中转 cancelling 由执行方收口，重复取消幂等。
     *
     * <p>对象级权限要求 {@code heron:production:cancel}；非任务发起人还需该执行队列全量权限。
     *
     * @param taskId 生产任务 ID
     * @return 取消后的任务快照
     * @throws org.dromara.heron.domain.HeronAccessException 任务不存在或无权取消（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 状态被并发修改（409）等取消失败
     */
    @PostMapping("/{taskId}/cancel")
    public R<ProductionTaskVo> cancel(@PathVariable long taskId) {
        return R.ok(productionService.cancel(taskId));
    }

    /**
     * 下载失败步骤留下的证据文件，以附件形式流式返回。
     *
     * <p>先做任务对象判定，再只允许失败步骤证据里出现的产物；文件按 taskId + artifactId 重新定位并校验长度与哈希。
     *
     * @param taskId     生产任务 ID
     * @param artifactId 证据产物 ID
     * @return 证据文件流（附件）
     * @throws org.dromara.heron.domain.HeronAccessException 任务不存在/无权查看，或证据不属于失败步骤（统一 404）
     * @throws org.dromara.heron.domain.HeronBusinessException 证据参数非法（404 {@code production_evidence_missing}）、
     *         证据已清理（410 {@code production_evidence_gone}）、长度或哈希不符（409 {@code production_file_corrupt}）
     */
    @GetMapping("/{taskId}/evidence/{artifactId}")
    public ResponseEntity<InputStreamResource> evidence(@PathVariable long taskId,
                                                        @PathVariable String artifactId) {
        ProductionTaskVo task = productionService.queryById(taskId);
        ProductionFileVo file = evidenceOf(task, artifactId);
        ProductionArtifactService.EvidenceStream stream = artifacts.openEvidence(taskId, task.getBizType(),
            file.artifactId(), file.bytes(), file.sha256(), file.mediaType());
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(stream.mediaType()))
            .contentLength(stream.bytes())
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(stream.fileName(), StandardCharsets.UTF_8).build().toString())
            .body(new InputStreamResource(stream.content()));
    }

    /** 只在失败步骤的证据里找产物；找不到按不存在处理，不暴露任务其它文件。 */
    private static ProductionFileVo evidenceOf(ProductionTaskVo task, String artifactId) {
        List<ProductionStepVo> steps = task.getSteps();
        if (steps != null) {
            for (ProductionStepVo step : steps) {
                if (!ProductionStatus.failed.name().equals(step.getStatus()) || step.getEvidence() == null) {
                    continue;
                }
                for (ProductionFileVo file : step.getEvidence()) {
                    if (file.artifactId().equals(artifactId)) {
                        return file;
                    }
                }
            }
        }
        throw new HeronAccessException();
    }
}
