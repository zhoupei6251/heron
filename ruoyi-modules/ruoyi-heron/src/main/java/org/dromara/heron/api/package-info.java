/**
 * 应用服务契约（use-case API）。
 *
 * <p>这里只放跨模块可调用的接口和少量稳定参数对象。实现放在 {@code studio}、
 * {@code content}、{@code kernel} 等业务域内；{@code app} 只负责把它们暴露成 HTTP。
 * 依赖方向：{@code api -> domain}，不得反向依赖任何实现包。
 */
package org.dromara.heron.api;
