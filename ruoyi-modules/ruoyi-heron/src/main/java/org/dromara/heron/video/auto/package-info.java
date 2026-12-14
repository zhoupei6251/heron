/**
 * 视频线自动模式：按槽位自动出片的调度与执行、过期作品清理。
 *
 * <p>自动模式只关人工闸，其余闸照常（业务规格 §3.10）；依赖 {@code video.workbench} 与
 * {@code video.pipeline}，二者不反向依赖本包。
 */
package org.dromara.heron.video.auto;
