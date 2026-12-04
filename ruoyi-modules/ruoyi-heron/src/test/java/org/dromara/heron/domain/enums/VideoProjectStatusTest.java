package org.dromara.heron.domain.enums;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 项目状态派生：成功只到待审片，失败/取消回到就绪。 */
class VideoProjectStatusTest {

    @Test
    void mapsRunStatusToProjectStatus() {
        assertEquals(VideoProjectStatus.running, VideoProjectStatus.fromRunStatus(ProductionStatus.queued));
        assertEquals(VideoProjectStatus.running, VideoProjectStatus.fromRunStatus(ProductionStatus.running));
        assertEquals(VideoProjectStatus.running, VideoProjectStatus.fromRunStatus(ProductionStatus.cancelling));
        assertEquals(VideoProjectStatus.review_required, VideoProjectStatus.fromRunStatus(ProductionStatus.succeeded));
        assertEquals(VideoProjectStatus.ready, VideoProjectStatus.fromRunStatus(ProductionStatus.failed));
        assertEquals(VideoProjectStatus.ready, VideoProjectStatus.fromRunStatus(ProductionStatus.cancelled));
    }
}
