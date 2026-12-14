/**
 * 上游取材：两条业务线共用的来源、选题、研究、策略与内容画像。
 *
 * <p>子包按能力划分：{@code source}（来源抓取与冻结正文）、{@code topic}（选题、栏目与发起闸）、
 * {@code research}（研究适配器与 AgentScope 研究）、{@code strategy}（策略参考）、{@code profile}（账号画像）。
 *
 * <p>只依赖 {@code domain}、{@code api}、{@code config}、{@code persistence}、{@code kernel}；不得依赖
 * {@code article}、{@code video}、{@code distribution}（由 {@code PackageBoundaryTest} 固化）。
 * 线专用的证据来源通过本包定义的端口接入，例如 {@code TopicSourceAdapter}、{@code DatasetSnapshotSource}。
 */
package org.dromara.heron.intake;
