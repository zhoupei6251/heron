package org.dromara.heron.controller;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.bo.EditorialRunQuery;
import org.dromara.heron.domain.vo.EditorialRunVo;
import org.dromara.heron.service.impl.shared.research.EditorialRunService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 编辑运行只读视图：看每天为什么走这条线、盘子里有什么。写入只走自动任务本身。
 *
 * <p>读取权限由服务层检查：列表 {@code heron:editorial:list}、详情 {@code heron:editorial:query}。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/editorial")
public class EditorialController extends BaseController {

    private final EditorialRunService runs;

    /**
     * 分页查询槽位运行，一槽一行，按日期与时刻倒序。
     *
     * @param query 状态、选中产线与 {@code params.beginDate}/{@code params.endDate} 日期范围筛选
     * @return 补齐作品标题与审片状态后的运行分页
     * @throws org.dromara.heron.domain.HeronAccessException 未登录或缺 {@code heron:editorial:list}（统一 404）
     */
    @GetMapping("/runs")
    public R<PageResult<EditorialRunVo>> list(EditorialRunQuery query) {
        return R.ok(runs.queryPageList(query));
    }

    /**
     * 按槽位日期与时刻查一次运行，并补作品标题、审片状态与选择/审稿详情。
     *
     * <p>槽位时刻就是 cron 表达式，含空格与星号，只能走查询参数不能进路径。
     * 权限 {@code heron:editorial:query}。
     *
     * @param slotDate 槽位日期
     * @param slotTime 槽位标识（cron 表达式）
     * @return 运行详情
     * @throws org.dromara.heron.domain.HeronBusinessException 日期或时刻为空（400 {@code slot_required}）、
     *         槽位没有运行记录（404 {@code editorial_run_not_found}）
     * @throws org.dromara.heron.domain.HeronAccessException    未登录或缺 {@code heron:editorial:query}（统一 404）
     */
    @GetMapping("/runs/detail")
    public R<EditorialRunVo> detail(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate slotDate,
                                    @RequestParam String slotTime) {
        return R.ok(runs.queryOne(slotDate, slotTime));
    }
}
