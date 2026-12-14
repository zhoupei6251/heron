package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.pipeline.VideoCleanupRunner;
import org.dromara.heron.video.pipeline.VideoWorkServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("成片清理调度：到期清理被驱动，失败不取消调度")
class VideoCleanupRunnerTest {

    @Test
    @DisplayName("tick 驱动真实清理（非 dryRun）")
    void tickRunsCleanup() {
        VideoWorkServiceImpl maintenance = mock(VideoWorkServiceImpl.class);
        new VideoCleanupRunner(maintenance, null).tick();
        verify(maintenance).cleanupExpired(false);
    }

    @Test
    @DisplayName("清理抛异常时 tick 吞掉，固定延时调度不会被取消")
    void tickSwallowsFailure() {
        VideoWorkServiceImpl maintenance = mock(VideoWorkServiceImpl.class);
        when(maintenance.cleanupExpired(false)).thenThrow(new IllegalStateException("db down"));
        assertDoesNotThrow(() -> new VideoCleanupRunner(maintenance, null).tick());
    }
}
