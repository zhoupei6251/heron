package org.dromara.heron.content.research;

import tools.jackson.databind.JsonNode;

/**
 * 按来源类型实现的研究适配器；每个实现只负责一种来源。
 *
 * <p>新闻适配器允许调用 HTML 抓取；数据集/趋势/知识包适配器不得发起 HTTP 网页抓取，
 * 只读既有数据源、快照或本地知识包。能力未落地的来源在 {@link #resolve} 中抛
 * 稳定错误码的业务异常，不由路由静默降级成新闻。
 */
public interface TopicSourceAdapter {

    /** {@link SourceType} 闭集取值。 */
    String sourceType();

    /**
     * 按冻结引用解析研究包与草稿。
     *
     * @param ref   冻结来源引用
     * @param input 阶段输入中与该来源相关的口径（窗口点数、条目 ID 等）
     */
    ResearchOutcome resolve(ResearchRef ref, JsonNode input);
}
