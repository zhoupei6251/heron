/**
 * 跨图文与 Vibe 共享的账号画像应用层：版本解析、不可变快照与确定性内容哈希。
 *
 * <p>本包只依赖领域模型与持久层；图文线、Vibe 线在创建 Run 前解析一次并冻结引用，
 * 运行中不再回读可能已改版的账号配置。
 */
package org.dromara.heron.content.profile;
