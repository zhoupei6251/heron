package org.dromara.heron.domain.bo;

import org.dromara.heron.domain.EditorialDecision;
import org.dromara.heron.domain.EditorialSelection;
import org.dromara.heron.domain.enums.ProductionBizType;

/**
 * 业务入口提交参数，画布等可变内容必须先落入草稿并递增 revision。
 *
 * <p>editorial / selection 只在自动线出现：它们是线内编辑的产物，必须在预留版本时
 * 一次性冻结进快照。手工认领没有这两项，两段都为 null。
 *
 * <p>override 是人工编辑策划结论时的沿用件：沿用上一版冻结快照里的 selection / editorial 节点，
 * 只换 story 一个键。有 override 时 editorial / selection 不再使用。
 *
 * <p>topic 只在 Topic 统一入口出现：把不可变快照、冻结决策和认领身份一起写进 Run 输入，
 * 让 Vibe 与图文共享同一条可回溯链路；旧入口为 null，不改变既有快照。
 *
 * @param bizType          生产线类型
 * @param bizId            业务对象 ID
 * @param requestKey       幂等键；同一操作人、生产线与对象下重复提交返回原任务，同键不同输入返回 409
 * @param expectedRevision 提交所基于的草稿版本号，参与请求哈希
 * @param editorial        自动线冻结的编辑决策；手工路径为 null
 * @param selection        自动线的线内选择；手工路径为 null
 * @param override         人工改策划结论时的沿用件；非 null 时忽略 editorial / selection
 * @param topic            Topic 身份；非 Topic 入口为 null
 */
public record ProductionSubmitBo(ProductionBizType bizType, long bizId,
                                 String requestKey, long expectedRevision,
                                 EditorialDecision editorial,
                                 EditorialSelection selection,
                                 org.dromara.heron.domain.EditorialOverride override,
                                 TopicBinding topic) {

    /** 手工路径：没有编辑决策。 */
    public ProductionSubmitBo(ProductionBizType bizType, long bizId, String requestKey, long expectedRevision) {
        this(bizType, bizId, requestKey, expectedRevision, null, null, null, null);
    }

    /** 自动线路径：带编辑决策与线内选择。 */
    public ProductionSubmitBo(ProductionBizType bizType, long bizId, String requestKey, long expectedRevision,
                              EditorialDecision editorial,
                              EditorialSelection selection) {
        this(bizType, bizId, requestKey, expectedRevision, editorial, selection, null, null);
    }

    /** 兼容既有自动线：没有 Topic 身份。 */
    public ProductionSubmitBo(ProductionBizType bizType, long bizId, String requestKey, long expectedRevision,
                              EditorialDecision editorial, EditorialSelection selection,
                              org.dromara.heron.domain.EditorialOverride override) {
        this(bizType, bizId, requestKey, expectedRevision, editorial, selection, override, null);
    }

    /**
     * Topic 身份：冻结快照、决策与认领必须同时存在，缺一项就无法解释“为什么生产这条”。
     *
     * @param snapshotId    不可变 Topic 快照
     * @param snapshotItemId 快照条目
     * @param decisionId    冻结决策
     * @param reservationId 认领
     */
    public record TopicBinding(long snapshotId, long snapshotItemId, long decisionId, long reservationId) {
    }
}
