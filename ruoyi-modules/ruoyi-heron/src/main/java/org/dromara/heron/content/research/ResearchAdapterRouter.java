package org.dromara.heron.content.research;

import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 研究适配器路由：按冻结 {@link ResearchRef} 的来源类型选适配器。
 *
 * <p>只有 {@link SourceType#NEWS} 允许走 HTML 抓取；数据集/趋势/知识包由各自适配器
 * 读取既有快照、数据看板或本地知识包。未登记或能力未落地的类型抛
 * {@code research_source_unsupported:<type>}，不静默降级成新闻。
 */
@Service
public class ResearchAdapterRouter {

    private final Map<String, TopicSourceAdapter> adapters;

    public ResearchAdapterRouter(List<TopicSourceAdapter> adapterList) {
        Map<String, TopicSourceAdapter> map = new LinkedHashMap<>();
        for (TopicSourceAdapter adapter : adapterList) {
            map.put(adapter.sourceType(), adapter);
        }
        this.adapters = Map.copyOf(map);
    }

    public ResearchOutcome resolve(ResearchRef ref, JsonNode input) {
        if (ref == null) {
            throw new HeronBusinessException(400, "research_ref", "研究引用为空");
        }
        TopicSourceAdapter adapter = adapters.get(ref.sourceType());
        if (adapter == null) {
            throw ResearchSupport.unsupported(ref.sourceType(),
                "该研究来源类型还没有可用适配器: " + ref.sourceType());
        }
        return adapter.resolve(ref, input);
    }

    /** 路由层是否登记了该来源类型；不抛异常，供准入判断。 */
    public boolean supports(String sourceType) {
        return adapters.containsKey(SourceType.normalize(sourceType));
    }
}
