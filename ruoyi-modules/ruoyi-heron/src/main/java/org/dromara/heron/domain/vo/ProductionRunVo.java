package org.dromara.heron.domain.vo;

import org.dromara.heron.domain.enums.ProductionBizType;

/**
 * 领取后的执行上下文，runToken 只供持有者写入。
 *
 * <p>不带阶段续跑信息：{@code checkpoint} 曾经写进阶段行，但生产链路从来没有读者，
 * 已经按计划删除（列保留，历史数据仍可查）。真要做阶段级续跑，先看渲染失败分布再单独立项。
 *
 * @param taskId    生产任务 id
 * @param bizType   产线类型
 * @param bizId     业务对象 id
 * @param versionId 版本 id
 * @param attemptNo 第几次执行；每次领取递增
 * @param runToken  执行者令牌，心跳与写回都必须匹配它
 * @param inputJson 冻结输入 JSON
 * @param staged    是否按阶段 DAG 执行；阶段执行的工作目录跨重试稳定，不能按 attempt 隔离
 */
public record ProductionRunVo(long taskId, ProductionBizType bizType, long bizId,
                              long versionId, int attemptNo, String runToken,
                              String inputJson, boolean staged) {

    /** 旧调用点：默认按整条 pipeline 执行，工作目录仍按 attempt 隔离。 */
    public ProductionRunVo(long taskId, ProductionBizType bizType, long bizId,
                           long versionId, int attemptNo, String runToken, String inputJson) {
        this(taskId, bizType, bizId, versionId, attemptNo, runToken, inputJson, false);
    }
}
