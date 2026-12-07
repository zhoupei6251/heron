package org.dromara.heron.content.research;

import java.time.LocalDateTime;

/**
 * 适配器产出的主题来源草稿：落库前的不可变条目，按来源身份幂等写入 {@code heron_topic_source}。
 *
 * @param sourceType        {@link SourceType} 闭集取值
 * @param sourceItemId      来源内稳定条目 ID；数据集为 source_key，知识包为包 key
 * @param title             选题标题
 * @param url               可追溯链接；数据集/知识包可取上游仓库或端点
 * @param publisher         来源发布方或栏目名，可空
 * @param rankNo            新闻榜序；数据集/趋势/知识包一律为空，不伪造名次
 * @param publishedAt       来源发布或数据时间，可空
 * @param bodyStatus        正文状态：FETCHED / FAILED / TOPIC_ONLY / UNKNOWN
 * @param legacyCandidateId 旧候选 ID，只用于影子对账与回滚去重，可空
 */
public record TopicSourceDraft(String sourceType, String sourceItemId, String title, String url,
                               String publisher, Integer rankNo, LocalDateTime publishedAt,
                               String bodyStatus, Long legacyCandidateId) {

    public TopicSourceDraft {
        sourceType = SourceType.normalize(sourceType);
        sourceItemId = ResearchSupport.blankToNull(sourceItemId);
        title = ResearchSupport.blankToNull(title);
        url = ResearchSupport.blankToNull(url);
        publisher = ResearchSupport.blankToNull(publisher);
        bodyStatus = ResearchSupport.blankToNull(bodyStatus);
    }
}
