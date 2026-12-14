package org.dromara.heron.app.controller.intake;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.vo.HeronDataSourceVo;
import org.dromara.heron.video.evidence.dataset.DataSourceCatalogService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 数据源注册表：只读。登记与授权变更走 SQL 迁移，不在这里开写口。
 *
 * <p>读取权限由服务层检查：列表 {@code heron:dataSource:list}、详情 {@code heron:dataSource:query}，
 * 不满足时统一按 404 隐藏。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/dataSource")
public class DataSourceController extends BaseController {

    private final DataSourceCatalogService catalog;

    /**
     * 分页查询数据源注册表，结果按栏目、名称升序。
     *
     * @param category     数据源类别，空不过滤
     * @param commercialOk 是否允许商用（true/false/unknown），空不过滤
     * @param probeStatus  探测状态，空不过滤
     * @param page         分页参数
     * @return 数据源分页结果
     * @throws org.dromara.heron.domain.HeronAccessException 未登录或缺 {@code heron:dataSource:list}（统一 404）
     */
    @GetMapping("/list")
    public R<PageResult<HeronDataSourceVo>> list(@RequestParam(required = false) String category,
                                                 @RequestParam(required = false) String commercialOk,
                                                 @RequestParam(required = false) String probeStatus,
                                                 PageQuery page) {
        return R.ok(catalog.queryPageList(category, commercialOk, probeStatus, page));
    }

    /**
     * 按 sourceKey 查一条数据源；sourceKey 同时是表主键。
     *
     * @param sourceKey 数据源 key
     * @return 数据源详情
     * @throws org.dromara.heron.domain.HeronBusinessException 源不存在（404 {@code data_source_not_found}）
     * @throws org.dromara.heron.domain.HeronAccessException    未登录或缺 {@code heron:dataSource:query}（统一 404）
     */
    @GetMapping("/{sourceKey}")
    public R<HeronDataSourceVo> get(@PathVariable String sourceKey) {
        return R.ok(catalog.queryByKey(sourceKey));
    }
}
