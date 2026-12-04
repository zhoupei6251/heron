/**
 * 工作室生产域：任务提交、Worker 调度、DAG 阶段、创意导演、新闻流水线与交付接缝。
 *
 * <p>产品只有一条 Vibe 线；{@link org.dromara.heron.domain.enums.ProductionBizType} 中除
 * {@link org.dromara.heron.domain.enums.ProductionBizType#music_video} 外，提交侧多为<strong>证据来源</strong>，
 * {@code heron.production.creative-engine-enabled=true} 时新任务调度到 {@code vibe_video} 队列。
 *
 * <p>{@link VideoLanePipelines} 是统一队列下的证据适配，不是四条并列产线。
 * 本包仍偏大，后续按 {@code production/director}、{@code production/render}、
 * {@code production/news}、{@code production/asset} 继续拆分；拆分前不得再向本包
 * 增加新的横切职责。
 */
package org.dromara.heron.studio.production;
