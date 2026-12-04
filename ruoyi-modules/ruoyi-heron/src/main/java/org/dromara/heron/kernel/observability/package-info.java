/**
 * 指标出口：只依赖 Micrometer API，不绑定具体注册表。
 *
 * <p>业务代码通过本包记录 Run、阶段、队列与成本指标；Prometheus/Actuator 的装配
 * 留在启动模块，避免业务模块反向依赖运维组件。
 */
package org.dromara.heron.kernel.observability;
