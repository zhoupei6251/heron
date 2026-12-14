package org.dromara.heron.content.research;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 研究适配器测试共用的离线夹具；不连库、不联网。 */
public final class ResearchTestFixtures {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    public static final String SOURCE_KEY = "sina-gold-xau";
    public static final String DIGEST = "digest-abc123";
    public static final String METRIC_KEY = "xau_usd";
    public static final String UNIT = "USD/oz";

    private ResearchTestFixtures() {
    }

    /** 一份 10 期上行的 wide 数据集/1 快照，供数据集与趋势适配器复用。 */
    public static JsonNode risingDataset() {
        ObjectNode node = JSON.createObjectNode();
        node.put("contract", "dataset/1");
        node.put("source_key", SOURCE_KEY);
        node.put("source_name", "黄金价格");
        node.put("source_url", "https://example.com/gold");
        node.put("retrieved_at", "2026-12-07T00:00:00Z");
        node.put("cadence", "daily");
        node.put("shape", "wide");
        ObjectNode metric = node.putObject("metric");
        metric.put("key", METRIC_KEY);
        metric.put("label", "金价");
        metric.put("unit", UNIT);
        metric.put("precision", 2);
        ArrayNode rows = node.putArray("rows");
        for (int i = 0; i < 10; i++) {
            rows.addArray().add("2026-11-" + (20 + i)).add(2000 + i * 20);
        }
        ObjectNode range = node.putObject("time_range");
        range.put("start", "2026-11-20");
        range.put("end", "2026-11-29");
        range.put("points", 10);
        node.put("data_sha256", DIGEST);
        return node;
    }
}
