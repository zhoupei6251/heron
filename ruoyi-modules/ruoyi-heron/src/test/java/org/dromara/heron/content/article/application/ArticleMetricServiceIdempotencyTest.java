package org.dromara.heron.content.article.application;

import org.dromara.heron.domain.HeronArticleMetric;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticlePublication;
import org.dromara.heron.domain.HeronArticleStrategyStat;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.persistence.mapper.HeronArticleMetricMapper;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublicationMapper;
import org.dromara.heron.persistence.mapper.HeronArticleStrategyStatMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronTopicDecisionMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 图文指标：同窗口同来源重复采集只落一行；身份回溯断链标 missing。 */
@DisplayName("图文指标幂等采集与回溯")
class ArticleMetricServiceIdempotencyTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronArticleMetricMapper metrics = mock(HeronArticleMetricMapper.class);
    private final HeronArticlePublicationMapper publications = mock(HeronArticlePublicationMapper.class);
    private final HeronArticleProjectMapper projects = mock(HeronArticleProjectMapper.class);
    private final HeronArticleStrategyStatMapper stats = mock(HeronArticleStrategyStatMapper.class);
    private final HeronTopicDecisionMapper decisions = mock(HeronTopicDecisionMapper.class);
    private final HeronArticleVersionMapper articleVersions = mock(HeronArticleVersionMapper.class);

    private ArticleMetricService service() {
        return new ArticleMetricService(metrics, publications, projects, stats, decisions, articleVersions);
    }

    private void stubPublication() {
        HeronArticlePublication publication = new HeronArticlePublication();
        publication.setId(1L);
        publication.setProjectId(10L);
        publication.setVersionId(5L);
        publication.setAccountId("acc-pub");
        publication.setPublishedAt(LocalDateTime.of(2026, 12, 1, 20, 0));
        when(publications.selectById(1L)).thenReturn(publication);
    }

    private static JsonNode metric() {
        return JSON.createObjectNode().put("views", 100);
    }

    @Test
    @DisplayName("同窗口同来源重复采集：insert 只发生一次，第二次命中已有行")
    void duplicateCaptureInsertsOnce() {
        stubPublication();
        HeronArticleMetric existing = new HeronArticleMetric();
        existing.setId(9L);
        when(metrics.selectOne(any())).thenReturn(null).thenReturn(existing);

        ArticleMetricService service = service();
        HeronArticleMetric first = service.capture(1L, "24h", metric(), "API", "receipt-1", 7L);
        HeronArticleMetric second = service.capture(1L, "24h", metric(), "API", "receipt-1", 7L);

        verify(metrics, times(1)).insert(any(HeronArticleMetric.class));
        assertEquals(9L, second.getId());
        assertTrue(first.getIdempotencyKey().startsWith("article:1:24h:"));
        assertEquals("receipt-1", first.getRawRef());
    }

    @Test
    @DisplayName("不同窗口视为不同采集，各自落行")
    void differentWindowInsertsAgain() {
        stubPublication();
        when(metrics.selectOne(any())).thenReturn(null);

        ArticleMetricService service = service();
        service.capture(1L, "24h", metric(), "API", null, 7L);
        service.capture(1L, "72h", metric(), "API", null, 7L);

        verify(metrics, times(2)).insert(any(HeronArticleMetric.class));
    }

    @Test
    @DisplayName("完整回溯：账号、角度、画像版本、路由键带出")
    void tracebackFullChain() {
        stubPublication();
        HeronArticleProject project = new HeronArticleProject();
        project.setId(10L);
        project.setTopicDecisionId(20L);
        project.setAccountId("acc-proj");
        project.setAngleHash("ang-proj");
        when(projects.selectById(10L)).thenReturn(project);
        HeronTopicDecision decision = new HeronTopicDecision();
        decision.setAccountId("acc-1");
        decision.setAngleHash("ang-1");
        decision.setRouteKey("article_v3:article");
        when(decisions.selectById(20L)).thenReturn(decision);
        HeronArticleVersion version = new HeronArticleVersion();
        version.setAccountProfileVersion("profile-3");
        when(articleVersions.selectById(5L)).thenReturn(version);

        ArticleMetricService.ArticleTraceback traceback = service().traceback(1L);

        assertEquals("acc-1", traceback.accountId());
        assertEquals("ang-1", traceback.angleHash());
        assertEquals("profile-3", traceback.accountProfileVersion());
        assertEquals("article_v3:article", traceback.routeKey());
        assertTrue(traceback.decisionPresent());
    }

    @Test
    @DisplayName("没有决策：路由键与画像缺失标 missing，不抛错")
    void tracebackMissingDecision() {
        stubPublication();
        HeronArticleProject project = new HeronArticleProject();
        project.setId(10L);
        project.setTopicDecisionId(null);
        project.setAccountId("acc-proj");
        when(projects.selectById(10L)).thenReturn(project);
        when(articleVersions.selectById(5L)).thenReturn(null);

        ArticleMetricService.ArticleTraceback traceback = service().traceback(1L);

        assertEquals("acc-proj", traceback.accountId());
        assertEquals("missing", traceback.routeKey());
        assertEquals("missing", traceback.accountProfileVersion());
        assertFalse(traceback.decisionPresent());
    }

    @Test
    @DisplayName("计划：按发布时间算出 24h/72h/7d 三个时点")
    void planComputesThreeWindows() {
        stubPublication();
        var plan = service().planFor(1L);
        assertEquals(3, plan.size());
        assertEquals("24h", plan.get(0).windowKey());
    }
}
