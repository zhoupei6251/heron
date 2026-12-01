package org.dromara.heron.service.impl.shared.production;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.dromara.heron.domain.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.*;

class CreativeMotifTest {

    private static final Motif CONE = new Motif("m1", "锥体", "灰色渐变锥体，底宽顶尖，哑光", List.of("悬念", "机制"));
    private static final Motif BEAM = new Motif("m2", "光束", "细长橙红光束", List.of("出现", "扫过"));
    private static final VisualBible VISUAL = new VisualBible("极简中性画廄", List.of("锥体"), "米白", "黑体", "哑光", "侧光",
        "拉远", "逐步", "居中", "同一画廄", List.of(), List.of(), List.of(CONE, BEAM));

    @Test
    void taskCardCarriesOnlyTheMotifsTheShotCites() {
        var visual = CreativeScenes.forShots(VISUAL, List.of(shot("s1", "m1")));
        assertEquals(List.of(CONE), visual.motifs());
        assertEquals(VISUAL.artDirection(), visual.artDirection());
        assertEquals(List.of(CONE, BEAM), CreativeScenes.forShots(VISUAL, List.of(shot("s1", "m1", "m2"))).motifs());
        assertTrue(CreativeScenes.forShots(VISUAL, List.of(shot("s2"))).motifs().isEmpty());
    }

    @Test
    void motifLineFixesTheDrawingAndListsTheStates() {
        String line = CreativeScenes.motifLine(VISUAL, shot("s1", "m1"));
        assertTrue(line.contains("锥体"), line);
        assertTrue(line.contains(CONE.drawing()), line);
        assertTrue(line.contains("悬念") && line.contains("机制"), line);
        assertFalse(line.contains(BEAM.drawing()), line);
    }

    @Test
    void motifLineIsEmptyWithoutRefs() {
        assertEquals("", CreativeScenes.motifLine(VISUAL, shot("s2")));
        assertEquals("", CreativeScenes.motifLine(VISUAL, shot("s3", "m9")));
    }

    private static ShotPlan shot(String id, String... motifs) {
        return new ShotPlan(id, 0, 4000, "测试", List.of(), List.of(), "字幕", "构图", List.of(), "固定", "cut",
            List.of(), List.of(), List.of(), "w1", null, List.of(motifs));
    }
}
