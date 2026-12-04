/**
 * 分发域：各平台发布适配、发布调度、回执与平台指标。
 *
 * <p>发布适配器只依赖 {@code domain} 的发布契约和 {@code config}，不得反向依赖
 * {@code studio} 或 {@code content} 的内部实现；平台差异收敛在适配器内部。
 */
package org.dromara.heron.distribution;
