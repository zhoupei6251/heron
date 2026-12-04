package org.dromara.heron.api;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.heron.domain.ContentBrief;
import org.dromara.heron.domain.LegacyBizTypeAdapter;
import org.dromara.heron.domain.bo.ProductionQueryBo;
import org.dromara.heron.domain.bo.ProductionSubmitBo;
import org.dromara.heron.domain.vo.ProductionReceiptVo;
import org.dromara.heron.domain.vo.ProductionTaskVo;

/**
 * 生产任务的对外入口：提交准入、幂等与取消。
 */
public interface IProductionService {

    /**
     * 提交生产请求。
     *
     * <p>同一 actor + 执行队列 + 业务对象 + requestKey 视为同一请求：已存在时直接返回原回执；
     * 请求键相同但输入摘要不同则拒绝，防止误复用请求键。
     *
     * @param command 生产命令（执行队列 bizType、业务对象 ID、幂等键与预期版本）
     * @return 任务回执（任务 ID、版本与初始状态）
     * @throws org.dromara.heron.domain.HeronBusinessException 参数非法（400）、请求键冲突（409）、
     *         无权操作或无可用执行队列（403/503）
     */
    ProductionReceiptVo submit(ProductionSubmitBo command);

    /**
     * 新入口：用内容意图提交生产，内部映射到 legacy 执行队列。
     *
     * <p>新代码不再直接拼 {@code bizType}；历史任务仍走
     * {@link #submit(ProductionSubmitBo)}。两种入口共用同一套幂等、准入与版本校验。
     *
     * @param brief          内容意图（来源、形态、生产方式、风险等级）
     * @param bizId          业务对象 ID
     * @param requestKey     幂等键
     * @param expectedRevision 提交所基于的草稿版本号
     * @return 任务回执
     */
    default ProductionReceiptVo submit(ContentBrief brief, long bizId, String requestKey, long expectedRevision) {
        return submit(new ProductionSubmitBo(LegacyBizTypeAdapter.toLegacy(brief), bizId, requestKey, expectedRevision));
    }

    /**
     * 查询生产任务详情，附带阶段回执与用量明细。
     *
     * @param taskId 生产任务 ID
     * @return 任务详情
     * @throws org.dromara.heron.domain.HeronBusinessException 任务不存在或无权查看（按 404 隐藏）
     */
    ProductionTaskVo queryById(long taskId);

    /**
     * 分页查询生产任务。
     *
     * <p>支持按执行队列、状态、业务对象 ID 过滤；非超管只能看到本人任务与拥有 all 权限的执行队列。
     *
     * @param query     查询条件
     * @param pageQuery 分页参数
     * @return 任务分页结果
     */
    PageResult<ProductionTaskVo> queryPageList(ProductionQueryBo query, PageQuery pageQuery);

    /**
     * 取消生产任务。
     *
     * <p>queued 直接置为 cancelled；running 转 cancelling，由执行方收口；重复取消保持幂等。
     *
     * @param taskId 生产任务 ID
     * @return 取消后的任务快照
     * @throws org.dromara.heron.domain.HeronBusinessException 任务不存在或无权取消（按 404 隐藏）、
     *         状态已被并发修改（409）
     */
    ProductionTaskVo cancel(long taskId);
}
