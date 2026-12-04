/**
 * 共享领域模型：实体、BO/VO、枚举、异常与跨域契约。
 *
 * <p>{@code domain} 是依赖图的叶子：只能依赖 JDK 和基础公共库，不得依赖
 * {@code api}、{@code app}、{@code kernel}、{@code content}、{@code studio}、
 * {@code distribution} 或 {@code persistence}。这样领域模型才能被所有域安全复用。
 */
package org.dromara.heron.domain;
