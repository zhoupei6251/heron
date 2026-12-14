package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.director.BeatAnalysis;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class CreativeMusicTest {
    @Test
    void locatesEnergyChangesAndUsesMeasuredBeatStrengths() {
        var envelope = IntStream.range(0, 61_000).mapToDouble(i -> (i < 20_000 ? 30 : 300)
            + (i % 500 < 10 ? (i < 20_000 ? 500 : 1200) : 0)).toArray();
        var map = BeatAnalysis.musicMap(envelope, .001, "track", "local:track", "unverified", "preview-only", 60_000);
        assertEquals(120, map.bpm(), 1);
        assertEquals(0, map.sections().getFirst().startMs());
        assertEquals(60_000, map.sections().getLast().endMs());
        assertTrue(map.energyCurve().get(30).energy() > map.energyCurve().getFirst().energy());
        assertTrue(map.beatAnchors().get(70).strength() > map.beatAnchors().getFirst().strength());
        assertTrue(map.beatAnchors().stream().allMatch(beat -> beat.timeMs() < 60_000));
    }

    @Test
    void rejectsAnalyzedTrackShorterThanTheStoryboard() {
        assertThrows(HeronBusinessException.class,
            () -> BeatAnalysis.musicMap(new double[700], .01, "track", "local:track", "unknown", "preview-only", 60_000));
    }
}
