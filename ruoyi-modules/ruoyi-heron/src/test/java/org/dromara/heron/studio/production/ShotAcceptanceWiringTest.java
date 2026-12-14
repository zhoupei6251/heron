package org.dromara.heron.studio.production;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 镜头验收单是生成侧与审片侧共用的唯一口径；单镜返工意见按「最近一次为准」排序，先交付再细修。
 */
class ShotAcceptanceWiringTest {

    private static final String ACCEPTANCE = "# 镜头验收单";

    @Test
    void storyboardAndScenePlanCarryTheSharedAcceptance() {
        String storyboard = CreativeDirector.storyboard();
        assertTrue(storyboard.contains(ACCEPTANCE), "分镜 system 应附验收单");
        assertFalse(storyboard.contains("{{"), "模板占位符应全部注入");
        assertTrue(CreativeDirector.scenePlan().contains(ACCEPTANCE), "声明式场景 system 应附验收单");
    }

    @Test
    void latestFailureLeadsAndEarlierOnesOnlyGuardRegressions() {
        String notes = CreativeScenes.reworkNotes(List.of("太静", "主体过小", "太静", "构图崩"));
        assertTrue(notes.startsWith("\n返工意见（以最近一次为准）：\n最近一次：构图崩"), notes);
        assertTrue(notes.indexOf("- 太静") < notes.indexOf("- 主体过小"), "更早意见由近到远：" + notes);
        assertEquals(notes.indexOf("太静"), notes.lastIndexOf("太静"), "重复意见只留一条：" + notes);
    }

    @Test
    void earlierNotesAreCappedAndEmptyHistoryAddsNothing() {
        assertEquals("", CreativeScenes.reworkNotes(List.of()));
        String notes = CreativeScenes.reworkNotes(List.of("a1", "a2", "a3", "a4", "a5"));
        assertFalse(notes.contains("a1"), "只带最近三条更早意见：" + notes);
        assertTrue(notes.contains("- a4") && notes.contains("- a2"), notes);
    }

    @Test
    void layoutFailuresNameOnlySectionsWithErrors() {
        var check = JsonMapper.builder().build().readTree(
            "{\"ok\":false,\"layout\":{\"errorCount\":2},\"contrast\":{\"errorCount\":0},\"craft\":{\"errorCount\":1}}");
        assertEquals(List.of("layout=2", "craft=1"), CreativeScenes.layoutFailures(check));
        assertEquals(List.of(), CreativeScenes.layoutFailures(null));
    }
}
