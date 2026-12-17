package org.dromara.heron.article.workbench;

import org.dromara.heron.article.claim.ArticlePlan;
import org.dromara.heron.article.claim.ArticleClaimCompiler;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleRun;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronArticleVoiceProfile;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ArticleClaimProjectionServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SOURCE = """
        2026 年 12 月 8 日，桌面同步开始向第一批用户开放。用户在设置页看到“桌面同步”开关，就说明这一批已经覆盖到当前账号。
        第二批开放时间取决于网络情况，官方没有给出固定日期。设置页没有开关时，继续等待即可，不需要重装程序。
        同步开启后，本机修改会在联网时上传，其他设备登录同一账号即可看到。关闭同步不会删除本机文件。
        如果设置页一直显示“等待开放”，先检查账号是否登录，再检查客户端版本是否为 3.2。版本低于 3.2 时，设置页不会显示入口。
        账号登录状态和客户端版本都会影响入口显示。设置页刷新较慢时，先等页面加载完成，不要连续点击开关。
        同一账号在多台设备登录时，设备名称会显示在设置页。同步状态从同步中变为已完成，才表示上传结束。
        第二批名单不会提前公布，设置页状态是唯一可见的入口。没有看到开关时，不要相信非官方渠道的开放时间。
        """;

    @Mock
    private ArticleProjectService projects;
    @Mock
    private ArticleRunService runs;
    @Mock
    private ArticleEvidenceService evidence;
    @Mock
    private ArticleVisualService visuals;
    @Mock
    private ArticleReviewService reviews;
    @Mock
    private ArticleArtifactService artifacts;
    @Mock
    private ArticleVoiceService voices;
    @Mock
    private HeronArticleVersionMapper versions;
    @InjectMocks
    private ArticleClaimProjectionService projection;

    @Test
    void projectsAnAutoDraftIntoProjectRunEvidenceVisualsAndReviews() {
        long workId = 6001, versionId = 7001, projectId = 9001, runId = 8001, actor = 42;
        HeronArticleVersion version = new HeronArticleVersion();
        version.setId(versionId);
        version.setWorkId(workId);
        version.setVersionNo(1);
        version.setContentSha256("a".repeat(64));
        when(versions.selectById(versionId)).thenReturn(version);
        HeronArticleProject project = new HeronArticleProject();
        project.setId(projectId);
        when(projects.create(anyString(), anyString(), isNull(), isNull(), eq(workId), eq(actor))).thenReturn(project);
        when(artifacts.storeText(anyLong(), isNull(), isNull(), eq(versionId), anyString(), anyString(), anyString(), eq(actor)))
            .thenAnswer(call -> {
                HeronArticleArtifact artifact = new HeronArticleArtifact();
                artifact.setId("PLAN".equals(call.getArgument(4)) ? 11L : 12L);
                return artifact;
            });
        HeronArticleRun run = new HeronArticleRun();
        run.setId(runId);
        when(runs.create(eq(projectId), eq("SCHEDULED"), anyString(), eq(actor))).thenReturn(run);
        HeronArticleVoiceProfile voice = new HeronArticleVoiceProfile();
        voice.setVersion("draft-voice");
        when(voices.active("fixture")).thenReturn(voice);

        ObjectNode article = JSON.createObjectNode().put("title", "12月8日桌面同步开放，先看设置页有没有开关")
            .put("cover_asset_id", "1");
        tools.jackson.databind.node.ArrayNode paragraphs = article.putArray("paragraphs");
        paragraphs.addObject().put("text", "12 月 8 日开放第一批，设置页出现“桌面同步”开关就说明账号已覆盖。");
        paragraphs.addObject().put("text", "第二批开放取决于网络情况，官方没有给出固定日期，没有开关时继续等待。");
        var compiled = new ArticleClaimCompiler().compile("https://example.test/news", SOURCE, article,
            JSON.createObjectNode().put("category", "technology").put("hook_fact", "2026 年 12 月 8 日，桌面同步开始向第一批用户开放"));
        var document = compiled.document();

        projection.project(workId, versionId, "fixture", "公开技术解读", document,
            JSON.createObjectNode().put("reader", "关注同步功能的用户"), compiled, true, actor);

        ArgumentCaptor<String> stages = ArgumentCaptor.forClass(String.class);
        verify(runs, times(ArticleRunService.STAGES.size())).completeHistoricalStage(eq(runId), stages.capture(), isNull(), eq(actor));
        assertEquals(ArticleRunService.STAGES, stages.getAllValues());
        verify(evidence).record(projectId, versionId, actor, compiled);
        verify(visuals).plan(eq(projectId), eq(versionId), eq(document), any(ArticlePlan.class), eq(compiled.ledger()), eq(actor));
        verify(reviews).submitSystemReview(eq(versionId), eq("FACT"), anyString(), eq("PASS"), any(), eq(version.getContentSha256()), eq(actor));
        verify(reviews).submitSystemReview(eq(versionId), eq("EDITORIAL"), anyString(), eq("PASS"), any(), eq(version.getContentSha256()), eq(actor));
        verify(projects).attachVersion(projectId, versionId, actor);
        verify(versions).updateById(version);
        assertEquals(projectId, version.getProjectId());
        assertEquals(11L, version.getPlanArtifactId());
        assertEquals(12L, version.getDocumentArtifactId());
        assertEquals("draft-voice", version.getVoiceProfileVersion());
    }

    @Test
    void marksEditorialChangesRequestedWhenQualityDidNotPass() {
        long workId = 6002, versionId = 7002, projectId = 9002, runId = 8002, actor = 43;
        HeronArticleVersion version = new HeronArticleVersion();
        version.setId(versionId);
        version.setWorkId(workId);
        version.setContentSha256("b".repeat(64));
        when(versions.selectById(versionId)).thenReturn(version);
        HeronArticleProject project = new HeronArticleProject();
        project.setId(projectId);
        when(projects.create(anyString(), anyString(), isNull(), isNull(), eq(workId), eq(actor))).thenReturn(project);
        when(artifacts.storeText(anyLong(), isNull(), isNull(), eq(versionId), anyString(), anyString(), anyString(), eq(actor)))
            .thenReturn(new HeronArticleArtifact());
        HeronArticleRun run = new HeronArticleRun();
        run.setId(runId);
        when(runs.create(eq(projectId), eq("SCHEDULED"), anyString(), eq(actor))).thenReturn(run);
        ObjectNode article = JSON.createObjectNode().put("title", "短标题").put("cover_asset_id", "1");
        article.putArray("paragraphs").addObject().put("text", "短正文");
        var compiled = new ArticleClaimCompiler().compile("https://example.test/news", SOURCE, article, JSON.createObjectNode());

        projection.project(workId, versionId, "fixture", "短标题", compiled.document(), JSON.createObjectNode(), compiled, false, actor);

        verify(reviews).submitSystemReview(eq(versionId), eq("EDITORIAL"), anyString(), eq("CHANGES_REQUESTED"), any(), anyString(), eq(actor));
    }

    @Test
    void emptyDocumentOrCompilationIsRejectedBeforeAnyWrite() {
        var service = new ArticleClaimProjectionService(projects, runs, evidence, visuals, reviews, artifacts, voices, versions);
        org.junit.jupiter.api.Assertions.assertThrows(org.dromara.heron.domain.HeronBusinessException.class,
            () -> service.project(1, 2, "fixture", "标题", null, null, null, true, 3));
        verify(projects, times(0)).create(anyString(), anyString(), any(), any(), anyLong(), anyLong());
    }
}
