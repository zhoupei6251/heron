/**
 * 视频线生产流水线：DAG 阶段、整链编排、逐镜渲染引擎与交付接缝。
 *
 * <p>产品只有一条 Vibe 线；{@link org.dromara.heron.domain.enums.ProductionBizType} 中除
 * {@link org.dromara.heron.domain.enums.ProductionBizType#music_video} 外，提交侧多为<strong>证据来源</strong>，
 * {@code heron.production.creative-engine-enabled=true} 时新任务调度到 {@code vibe_video} 队列。
 * {@link VideoLanePipelines} 是统一队列下的证据适配，不是四条并列产线。
 *
 * <p>{@link CreativeScenes} 是逐镜渲染引擎，{@code CreativeDirector}、{@code CreativeReview} 等是它的包内组件，
 * 因此与它同包。导演 Agent 与导演契约在 {@code video.director}，本包单向依赖它；后台用例在
 * {@code video.workbench}、自动模式在 {@code video.auto}，二者依赖本包，本包不反向依赖。
 */
package org.dromara.heron.video.pipeline;
