/**
 * 工作室域：导演、分镜、渲染、审片与媒体资产。
 *
 * <p>子包：{@code production} 是生产流水线与舞台执行；{@code quality} 是客观检查
 * 与视觉审稿；{@code media} 是媒体资产。工作室可以依赖 {@code content} 的公开
 * 能力；{@code content} 不得反向依赖工作室内部实现。
 */
package org.dromara.heron.studio;
