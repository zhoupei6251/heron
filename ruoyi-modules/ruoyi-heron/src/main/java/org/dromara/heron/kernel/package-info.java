/**
 * 执行内核：Run/Task/Attempt/Event、租约、恢复、成本、产物与资产目录。
 *
 * <p>子包：{@code run} 是 Run 终态与恢复入口；{@code support} 是进程、用量、
 * 产物、运行时身份等执行支撑；{@code observability} 是指标出口。持久化 Mapper
 * 统一在 {@code persistence.mapper}，内核不直接拥有 Mapper。内核不得依赖
 * {@code studio}、{@code content}、{@code distribution} 或 {@code app} 的实现；
 * 需要执行具体流水线时通过 {@code api} 的 {@code IProductionPipeline} 查表。
 */
package org.dromara.heron.kernel;
