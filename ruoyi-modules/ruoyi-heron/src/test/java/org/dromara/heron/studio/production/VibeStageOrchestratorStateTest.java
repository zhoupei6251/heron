package org.dromara.heron.studio.production;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 阶段状态经 JSON 落盘后会把显式 null 读成 NullNode；新闻稿没有 dataset，
 * 不能在 evidence.check 被误判成数据看板线。
 */
class VibeStageOrchestratorStateTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void normalizeFoldsExplicitJsonNullToJavaNull() {
        VibeStageOrchestrator.State state = JSON.readValue(
            "{\"source\":\"news_explainer\",\"dataset\":null,\"trend\":null,\"gates\":null}", 
            VibeStageOrchestrator.State.class);

        state.normalize();

        assertNull(state.dataset);
        assertNull(state.trend);
        assertNull(state.gates);
    }
}
