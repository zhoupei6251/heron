/**
 * Vibe 知识视频生产：任务提交、Worker 调度、创意交付与发布接缝。
 *
 * <p>产品只有一条 Vibe 线；{@link org.dromara.heron.enums.ProductionBizType} 中除
 * {@link org.dromara.heron.enums.ProductionBizType#music_video} 外，提交侧多为<strong>证据来源</strong>，
 * {@code heron.production.creative-engine-enabled=true} 时新任务调度到 {@code vibe_video} 队列。
 *
 * <p>{@link VideoLanePipelines} 是统一队列下的证据适配，不是四条并列产线。
 */
package org.dromara.heron.service.impl.shared.production;
