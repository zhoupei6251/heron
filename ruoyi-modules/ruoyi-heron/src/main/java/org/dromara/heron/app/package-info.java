/**
 * 入站适配层：HTTP 控制器、启动装配、运行期守卫。
 *
 * <p>{@code app} 可以依赖所有业务域，业务域不得反向依赖 {@code app}。控制器只做
 * 参数校验、权限与响应映射，不写业务规则，也不直接操作 Mapper。
 */
package org.dromara.heron.app;
