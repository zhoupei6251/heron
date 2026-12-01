package org.dromara.heron.service.impl.shared.production;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.dromara.heron.domain.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.*;

class CreativeTimelineTest {
    @Test
    void openingUsesOnlyRequiredClipsAndTrimsAtExactlyTwelveSeconds() {
        var shots = List.of(shot("s1", 0, 7000), shot("s2", 7000, 15_000), shot("s3", 15_000, 60_000));
        String opening = CreativeTimeline.html(shots, 12_000);
        assertTrue(opening.contains("src=\"shots/s2.mp4\" data-start=\"7.000\" data-duration=\"5.000\""));
        assertFalse(opening.contains("shots/s3.mp4"));
        assertTrue(CreativeTimeline.html(shots, 60_000).contains("shots/s3.mp4"));
    }

    @Test
    void captionsComeFromStoryboardWindowsNotOriginalScript() {
        var board = new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(shot("s1", 0, 7000), shot("s2", 7000, 60_000)));
        var cues = JsonMapper.builder().build().readTree(NewsCompositionStage.subtitleJson(CreativeTimeline.vtt(board)));
        assertEquals(2, cues.size());
        assertEquals(7000, cues.get(1).path("startMs").asInt());
        assertEquals("字幕s2", cues.get(1).path("text").asString());
        assertEquals("closing-slot", CreativeTimeline.spans(board).getLast().id());
    }

    @Test
    void compilesWipeAtFrozenBoundaryWithoutShiftingShotsOrOpening() {
        var shots = List.of(shot("s1", 0, 7000, "wipe"), shot("s2", 7000, 12_000, "dip"),
            shot("s3", 12_000, 18_000));
        String opening = CreativeTimeline.html(shots, 12_000);
        assertTrue(opening.contains("src=\"shots/s2.mp4\" data-start=\"7.000\" data-duration=\"5.000\""));
        assertTrue(opening.contains("id=\"transition-s1\""));
        assertTrue(opening.contains("duration:0.400"));
        assertTrue(opening.contains("},6.800)"));
        assertFalse(opening.contains("transition-s2"));
        assertTrue(CreativeTimeline.html(shots, 18_000).contains("transition-s2"));
    }

    @Test
    void preservesHardCutsForLegacyTransitionDescriptions() {
        var shots = List.of(shot("s1", 0, 7000, "旧分镜描述"), shot("s2", 7000, 12_000));
        assertFalse(CreativeTimeline.html(shots, 12_000).contains("transition-s1"));
    }

    private static ShotPlan shot(String id, int start, int end) {
        return shot(id, start, end, "剪切");
    }

    private static ShotPlan shot(String id, int start, int end, String transition) {
        return new ShotPlan(id, start, end, "原因", List.of(), List.of(), "字幕" + id,
            "构图", List.of(), "推近", transition, List.of(), List.of(), List.of(), "w1");
    }
}
