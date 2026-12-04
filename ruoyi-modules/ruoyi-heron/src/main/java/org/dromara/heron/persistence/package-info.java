/**
 * 持久化适配层：MyBatis Mapper 与数据库映射。
 *
 * <p>只被 {@code kernel}、{@code content}、{@code studio}、{@code distribution}
 * 的实现依赖；业务域不得把 Mapper 暴露到 {@code api} 或 {@code app}。
 */
package org.dromara.heron.persistence;
