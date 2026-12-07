package org.dromara.heron.content.strategy;

import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronVideoProject;
import org.dromara.heron.domain.HeronVideoVersion;
import org.dromara.heron.persistence.mapper.HeronTopicDecisionMapper;
import org.dromara.heron.persistence.mapper.HeronVideoProjectMapper;
import org.dromara.heron.persistence.mapper.HeronVideoVersionMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 视频回溯：Version → Project → TopicDecision；断链标 missing，不抛错、不猜。 */
@DisplayName("视频指标身份回溯")
class VideoMetricAttributionServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronVideoVersionMapper versions = mock(HeronVideoVersionMapper.class);
    private final HeronVideoProjectMapper projects = mock(HeronVideoProjectMapper.class);
    private final HeronTopicDecisionMapper decisions = mock(HeronTopicDecisionMapper.class);
    private final VideoMetricAttributionService service =
        new VideoMetricAttributionService(versions, projects, decisions);

    @Test
    @DisplayName("完整链路：账号/角度/路由键/钩子/节奏密度/回指/封面变体都能带出")
    void resolvesFullChain() {
        HeronVideoVersion version = version(1001L, 100L);
        version.setContentProfile("{\"hookType\":\"数字反差\",\"shotCount\":12}");
        version.setScript("{\"scenes\":[{\"beats\":[{\"id\":\"b1\"},{\"id\":\"b2\",\"loopBack\":\"b1\"}]}]}");
        version.setDurationMs(60_000L);
        version.setCoverUrl("https://cdn.example/cover/1001.jpg");
        version.setArtifactManifest("[{\"artifactId\":\"contact_sheet\",\"sha256\":\"abcdef1234567890\"}]");
        when(versions.selectById(1001L)).thenReturn(version);
        when(projects.selectById(100L)).thenReturn(project(100L, 200L, "acc-proj", "ang-proj"));
        when(decisions.selectById(200L)).thenReturn(decision("acc-1", "ang-1", "vibe_video:news"));

        VideoMetricAttributionService.Attribution attribution = service.attribute(1001L);

        assertEquals("acc-1", attribution.accountId());
        assertEquals("ang-1", attribution.angleHash());
        assertEquals("vibe_video:news", attribution.routeKey());
        assertEquals("数字反差", attribution.hookType());
        assertEquals("0.20", attribution.beatDensity());
        assertEquals("b1", attribution.loopBack());
        assertEquals("https://cdn.example/cover/1001.jpg", attribution.coverVariant());
        assertTrue(attribution.decisionPresent());
    }

    @Test
    @DisplayName("没有决策：账号回落到项目，路由键标 missing，不抛错")
    void missingDecisionFallsBackAndMarksMissing() {
        HeronVideoVersion version = version(1002L, 101L);
        version.setContentProfile(null);
        version.setScript(null);
        version.setDurationMs(null);
        when(versions.selectById(1002L)).thenReturn(version);
        when(projects.selectById(101L)).thenReturn(project(101L, null, "acc-proj", "ang-proj"));

        VideoMetricAttributionService.Attribution attribution = service.attribute(1002L);

        assertEquals("acc-proj", attribution.accountId());
        assertEquals("ang-proj", attribution.angleHash());
        assertEquals(StrategyDimensions.MISSING, attribution.routeKey());
        assertEquals(StrategyDimensions.MISSING, attribution.hookType());
        assertEquals(StrategyDimensions.MISSING, attribution.beatDensity());
        assertEquals(StrategyDimensions.MISSING, attribution.loopBack());
        assertEquals(StrategyDimensions.MISSING, attribution.coverVariant());
        assertFalse(attribution.decisionPresent());
    }

    @Test
    @DisplayName("版本不存在：全部字段 missing，不抛异常")
    void missingVersionReturnsAllMissing() {
        when(versions.selectById(any())).thenReturn(null);

        VideoMetricAttributionService.Attribution attribution = service.attribute(999L);

        assertEquals(StrategyDimensions.MISSING, attribution.accountId());
        assertEquals(StrategyDimensions.MISSING, attribution.routeKey());
        assertFalse(attribution.decisionPresent());
    }

    @Test
    @DisplayName("报文损坏：属性按 missing 处理，不猜默认值")
    void brokenJsonStaysMissing() {
        HeronVideoVersion version = version(1003L, 102L);
        version.setContentProfile("{not json");
        version.setScript("[broken");
        version.setDurationMs(60_000L);
        version.setArtifactManifest("[]");
        when(versions.selectById(1003L)).thenReturn(version);
        when(projects.selectById(102L)).thenReturn(project(102L, null, null, null));

        VideoMetricAttributionService.Attribution attribution = service.attribute(1003L);

        assertEquals(StrategyDimensions.MISSING, attribution.hookType());
        assertEquals(StrategyDimensions.MISSING, attribution.loopBack());
        assertEquals(StrategyDimensions.MISSING, attribution.coverVariant());
    }

    @Test
    @DisplayName("封面变体回落：无封面地址时取产物清单 contact_sheet 指纹前缀")
    void coverVariantFallsBackToContactSheet() {
        HeronVideoVersion version = version(1004L, 103L);
        version.setCoverUrl("  ");
        version.setArtifactManifest("[{\"artifactId\":\"contact_sheet\",\"sha256\":\"0123456789abcdef\"}]");
        when(versions.selectById(1004L)).thenReturn(version);
        when(projects.selectById(103L)).thenReturn(project(103L, null, null, null));

        VideoMetricAttributionService.Attribution attribution = service.attribute(1004L);

        assertEquals("contact_sheet:0123456789ab", attribution.coverVariant());
    }

    private static HeronVideoVersion version(long id, Long projectId) {
        HeronVideoVersion version = new HeronVideoVersion();
        version.setId(id);
        version.setProjectId(projectId);
        version.setPublishAt(LocalDateTime.of(2026, 12, 1, 20, 0));
        return version;
    }

    private static HeronVideoProject project(long id, Long decisionId, String accountId, String angleHash) {
        HeronVideoProject project = new HeronVideoProject();
        project.setId(id);
        project.setTopicDecisionId(decisionId);
        project.setAccountId(accountId);
        project.setAngleHash(angleHash);
        return project;
    }

    private static HeronTopicDecision decision(String accountId, String angleHash, String routeKey) {
        HeronTopicDecision decision = new HeronTopicDecision();
        decision.setAccountId(accountId);
        decision.setAngleHash(angleHash);
        decision.setRouteKey(routeKey);
        return decision;
    }
}
