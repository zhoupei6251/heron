package org.dromara.heron.domain;

import org.dromara.heron.domain.creative.CreativeContracts;
import org.dromara.heron.domain.creative.StoryBeat;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 新拍字段（beatType/loopBack/shareTrigger）兼容与硬门：
 * 旧冻结产物缺字段时保持旧判定；新 Run 带任一字段才启用新门。
 */
class StoryBeatEndpointTest {

    @Test
    void legacyBeatsWithoutNewFields_keepOldCompatibility() {
        var legacy = List.of(
            new StoryBeat("b1", "抛出问题", "好奇"),
            new StoryBeat("b2", "推进冲突", "紧张"),
            new StoryBeat("b3", "落地结论", "释然"));

        // 旧件全部新字段为 null：不应触发任何新硬门。
        assertDoesNotThrow(() -> CreativeContracts.validateBeatEndpoints(legacy));
    }

    @Test
    void decoratedBeatsWithValidEndpoints_passNewGate() {
        var decorated = List.of(
            new StoryBeat("b1", "抛出问题", "好奇", 0.3, "setup", null, "两句记住开场"),
            new StoryBeat("b2", "推进冲突", "紧张", 0.7, "turn", "b1", null),
            new StoryBeat("b3", "落地结论", "释然", 0.9, "resolution", null, "转给朋友讨论"));

        assertDoesNotThrow(() -> CreativeContracts.validateBeatEndpoints(decorated));
    }

    @Test
    void unknownBeatType_isRejected() {
        var decorated = List.of(
            new StoryBeat("b1", "抛出问题", "好奇", 0.3, "explode", null, null));

        var e = assertThrows(HeronBusinessException.class,
            () -> CreativeContracts.validateBeatEndpoints(decorated));
        assertTrue(e.getMessage().contains("beatType"), e.getMessage());
    }

    @Test
    void loopBackToSelfOrLaterBeat_isRejected() {
        var selfLoop = List.of(new StoryBeat("b1", "抛出问题", "好奇", 0.3, "setup", "b1", null));
        var forwardLoop = List.of(
            new StoryBeat("b1", "抛出问题", "好奇", 0.3, "setup", "b2", null),
            new StoryBeat("b2", "推进冲突", "紧张", 0.7, "turn", null, null));

        assertThrows(HeronBusinessException.class, () -> CreativeContracts.validateBeatEndpoints(selfLoop));
        assertThrows(HeronBusinessException.class, () -> CreativeContracts.validateBeatEndpoints(forwardLoop));
    }

    @Test
    void blankShareTrigger_isRejected() {
        var decorated = List.of(
            new StoryBeat("b1", "抛出问题", "好奇", 0.3, "setup", null, "   "));

        var e = assertThrows(HeronBusinessException.class,
            () -> CreativeContracts.validateBeatEndpoints(decorated));
        assertTrue(e.getMessage().contains("shareTrigger"), e.getMessage());
    }
}
