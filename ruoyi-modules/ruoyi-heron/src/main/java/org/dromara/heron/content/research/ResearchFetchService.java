package org.dromara.heron.content.research;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * {@code research.fetch} 节点的统一入口：解析冻结引用 → 按来源类型选适配器 → 幂等落库。
 *
 * <p>阶段输入里的 {@code sourceType} 决定走哪条来源；只有新闻适配器会调用 HTML 抓取，
 * 数据集/趋势/知识包只读取既有快照、数据看板或本地知识包。
 */
@Service
@RequiredArgsConstructor
public class ResearchFetchService {

    private final ResearchAdapterRouter router;
    private final TopicSourceSignalWriter writer;

    /** 按已解析的冻结引用走适配器；调用方已持有引用时使用。 */
    public ResearchOutcome fetch(ResearchRef ref, JsonNode input) {
        return router.resolve(ref, input);
    }

    /** 从阶段输入 JSON 解析冻结引用并走适配器；历史输入缺 sourceType 时按新闻兼容。 */
    public ResearchOutcome fetchFromInput(JsonNode input) {
        ResearchRef ref = ResearchRef.fromInput(input);
        return router.resolve(ref, input);
    }

    /** 研究草稿幂等写入主题来源与信号，返回来源行 ID。 */
    public long record(long topicId, ResearchOutcome outcome, long actor) {
        return writer.record(topicId, outcome, actor);
    }
}
