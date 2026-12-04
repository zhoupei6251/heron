/**
 * Run 终态与恢复入口：完成、失败、取消、过期回收。
 *
 * <p>这里是 Run/Task/Version/Artifact 终态的唯一编排点；恢复扫描只有一个入口
 * {@code RunRecoveryScheduler}，worker 不再各自调用恢复。
 */
package org.dromara.heron.kernel.run;
