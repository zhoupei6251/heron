package org.dromara.heron.api;

import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronVibeProperties;
import org.dromara.heron.persistence.mapper.*;
import org.dromara.heron.studio.production.NewsAutoService;
import org.dromara.heron.content.research.NewsCandidateScreener;import org.dromara.heron.support.NewsMysqlTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.junit.jupiter.api.Assertions.*;

/** 自动产出槽位：重复触发只算一次，提前退出必须留下可查的原因。 */
class NewsAutoTickTest extends NewsMysqlTestSupport {
    @Autowired private HeronNewsSourceMapper sourceMapper;
    @Autowired private HeronNewsCandidateMapper candidateMapper;
    @Autowired private HeronNewsWorkMapper workMapper;
    @Autowired private HeronVideoVersionMapper versionMapper;
    @Autowired private HeronAutoSlotMapper slotMapper;

    @Test
    void sameSlotFiresOnceAndLeavesReason() {
        NewsAutoService auto = autoService();

        auto.tick("0 0 11 * * ?");
        auto.tick("0 0 11 * * ?");

        assertEquals(1, slotCount(), "同一槽位重复触发不能产生第二行");
        assertEquals("skipped", jdbc.queryForObject("SELECT status FROM heron_auto_slot", String.class));
        assertEquals("no_news_source_and_no_opportunity",
            jdbc.queryForObject("SELECT detail FROM heron_auto_slot", String.class),
            "空槽原因要看得出是没配源，还是没算出机会");
    }

    @Test
    void disabledAndPausedBothLeaveTrace() {
        NewsAutoService auto = autoService();
        HeronVibeProperties off = new HeronVibeProperties();
        off.getAuto().setEnabled(false);
        newAuto(new HeronNewsProperties(), off).tick("0 0 15 * * ?");
        assertEquals("auto_disabled",
            jdbc.queryForObject("SELECT detail FROM heron_auto_slot WHERE slot_time = ?", String.class, "0 0 15 * * ?"));

        auto.pause(true);
        try {
            auto.tick("0 0 19 * * ?");
            assertEquals("paused",
                jdbc.queryForObject("SELECT detail FROM heron_auto_slot WHERE slot_time = ?", String.class, "0 0 19 * * ?"));
        } finally {
            auto.pause(false);
        }
    }

    private NewsAutoService autoService() {
        HeronNewsProperties properties = new HeronNewsProperties();
        HeronVibeProperties vibe = new HeronVibeProperties();
        vibe.getAuto().setEnabled(true);
        vibe.getAuto().setConfirmEnabled(false);
        vibe.getAuto().setActorId(OWNER);
        return newAuto(properties, vibe);
    }

    /** 测试里没有模型：provider 返回 null，筛选层直接放弃，走热度排序。 */
    @SuppressWarnings("unchecked")
    private static NewsCandidateScreener noModelScreener() {
        return new NewsCandidateScreener(
            org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class), null);
    }

    private NewsAutoService newAuto(HeronNewsProperties properties, HeronVibeProperties vibe) {
        return new NewsAutoService(properties, vibe, sourceMapper, candidateMapper, workMapper, versionMapper, slotMapper,
            org.mockito.Mockito.mock(org.dromara.heron.persistence.mapper.HeronDataOpportunityMapper.class),
            org.mockito.Mockito.mock(org.dromara.heron.persistence.mapper.HeronDataSourceMapper.class),
            maintenance, memoryPause(), noModelScreener(),
            org.mockito.Mockito.mock(org.dromara.heron.content.research.EditorialDecisionService.class),
            org.mockito.Mockito.mock(org.dromara.heron.studio.production.NewsProductionDomain.class),
            org.mockito.Mockito.mock(org.dromara.heron.content.research.EditorialLineEditor.class),
            org.mockito.Mockito.mock(org.dromara.heron.video.evidence.dataset.DatasetRouter.class),
            org.mockito.Mockito.mock(org.dromara.heron.content.research.StrategyReferenceService.class),
            org.mockito.Mockito.mock(org.dromara.heron.video.evidence.knowledge.KnowledgeCandidateCollector.class),
            org.mockito.Mockito.mock(org.dromara.heron.studio.production.StoryRewriter.class),
            clock);
    }

    /** 测试里不接 Redis：暂停标记用进程内实现即可。 */
    private AutoPauseStore memoryPause() {
        return new AutoPauseStore() {
            private boolean paused;

            @Override
            public boolean paused() {
                return paused;
            }

            @Override
            public void pause(boolean value) {
                paused = value;
            }
        };
    }

    private int slotCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM heron_auto_slot", Integer.class);
    }
}
