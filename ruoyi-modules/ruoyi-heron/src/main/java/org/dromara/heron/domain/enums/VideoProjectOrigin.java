package org.dromara.heron.domain.enums;

/**
 * 视频项目的来源类型：决定创建时是否绑定候选/研究记录。
 *
 * <p>来源只表示选题从哪来，不表示业务线；所有来源最终都走 Vibe 执行队列。
 */
public enum VideoProjectOrigin {
    /** 手工选题：用户直接输入主题。 */
    manual,
    /** 新闻候选：绑定 {@code heron_news_candidate}。 */
    candidate,
    /** 研究结论：绑定研究记录。 */
    research,
    /** 定时选题：由自动槽位创建。 */
    scheduled,
    /** Topic 冻结决策直接发起的 Vibe 项目。 */
    topic
}
