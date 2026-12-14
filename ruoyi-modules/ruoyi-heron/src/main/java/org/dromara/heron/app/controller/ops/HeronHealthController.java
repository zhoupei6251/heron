package org.dromara.heron.app.controller.ops;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.vo.HeronHealthVo;
import org.dromara.heron.api.IHeronHealthService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 操作台底部状态条的数据来源。只读，按生产查询权限 {@code heron:production:query} 可见。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/health")
public class HeronHealthController extends BaseController {
    private final IHeronHealthService health;

    /**
     * 汇总来源、任务、成本与自动暂停原因，回答「今天有没有正常产出」。
     *
     * <p>权限 {@code heron:production:query}。
     *
     * @return 健康概览；暂停时带原因，数据是否陈旧看 {@code generatedAt}
     */
    @SaCheckPermission("heron:production:query")
    @GetMapping("/overview")
    public R<HeronHealthVo> overview() {
        return R.ok(health.overview());
    }
}
