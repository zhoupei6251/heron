package org.dromara.heron.content.topic;

/**
 * 冻结快照里的一条来源引用：只带可追溯身份与证据定位，不复制正文。
 *
 * <p>PR6 会把同名 ResearchRef 上移到跨图文/Vibe 的共享契约包；本 PR 只在 topic 包内
 * 定义这份最小不可变形态，不提前造 adapter 群。
 *
 * @param sourceType    冻结来源类型，如 NEWS/DATASET/TREND/KNOWLEDGE
 * @param sourceItemId  采集侧来源条目 ID
 * @param publisher     发布方
 * @param url           可追溯 HTTPS 正文地址；无可核验来源时为 null
 * @param sourceId      旧新闻来源 ID；Topic-only 链路暂无上游来源号时为 null
 */
public record TopicSourceRef(String sourceType, String sourceItemId, String publisher,
                             String url, Long sourceId) {
}
