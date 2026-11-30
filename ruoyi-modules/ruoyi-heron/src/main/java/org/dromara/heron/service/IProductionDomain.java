package org.dromara.heron.service;

import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.bo.ProductionSubmitBo;
import org.dromara.heron.domain.vo.ProductionReservationVo;
import org.dromara.heron.domain.vo.ProductionResultVo;

/**
 * 固定业务线的预留与提交接缝，实现只依赖自身 mapper 和快照校验。
 */
public interface IProductionDomain {

    /** 锁定业务对象，串行化同一对象的提交与执行。 */
    void lockObject(long bizId);

    /**
     * 预留对象版本并冻结本次生产输入。
     *
     * @param actorId 发起人
     * @param taskId  即将创建的生产任务 ID
     * @return 冻结后的版本、输入 JSON 与归属人
     */
    ProductionReservationVo reserve(ProductionSubmitBo command, long actorId, long taskId);

    /** 任务成功后的业务收尾：落版本、关联产物、推进业务状态。 */
    void complete(HeronProductionTask task, ProductionResultVo result);

    /** 任务终结（成功、失败或取消）后释放预留与对象锁。 */
    void release(HeronProductionTask task);
}
