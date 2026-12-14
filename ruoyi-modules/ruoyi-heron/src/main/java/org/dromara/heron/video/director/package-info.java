/**
 * 视频线导演：分镜导演与返修 Agent、分镜渲染工具、注意力契约、节拍分析与档案注册表。
 *
 * <p>只提供导演能力的公开 API，不依赖 {@code video.pipeline}；流水线单向调用本包。
 * 逐镜渲染引擎 {@code CreativeScenes} 及其包内组件留在流水线，因为它们与阶段编排紧耦合。
 */
package org.dromara.heron.video.director;
