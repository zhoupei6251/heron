package org.dromara.heron.article.pipeline;

import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.article.workbench.ArticleLaunchService;
import org.dromara.heron.article.workbench.ArticleArtifactService;
import org.dromara.heron.article.workbench.ArticleProjectService;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class ArticleReworkRegressionTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HeronProductionTaskMapper tasks = mock(HeronProductionTaskMapper.class);
    private final ArticleProjectService projects = mock(ArticleProjectService.class);
    private final HeronRunTaskMapper stages = mock(HeronRunTaskMapper.class);
    private final HeronArticleVersionMapper versions = mock(HeronArticleVersionMapper.class);
    private final ArticleArtifactService artifacts = mock(ArticleArtifactService.class);
    private final ArticleLaunchService service = new ArticleLaunchService(tasks, mock(HeronArticleProjectMapper.class),
        projects, mock(IRunTaskService.class), stages, versions, artifacts);
    private final HeronProductionTask source = new HeronProductionTask();
    private final HeronArticleProject project = new HeronArticleProject();
    private final String edit = "明明在手机上排到了，为什么站里指定的车位还停着别人的车？有车主就遇到了这个问题。";

    ArticleReworkRegressionTest() {
        project.setId(2L);
        project.setLatestVersionId(4L);
        project.setCreateBy(1L);
        project.setStatus("REVIEW");
        when(projects.lockForRun(2L, 1L, false)).thenReturn(project);
        source.setBizType("article_line");
        source.setStatus("succeeded");
        source.setBizId(2L);
        source.setProjectId(2L);
        source.setVersionId(4L);
        source.setInputSnapshot("{\"title\":\"旧选题\"}");
        when(tasks.selectById(3L)).thenReturn(source);
    }

    @Test
    void foreignRunStaleVersionAndBusyProjectNeverEnqueue() {
        source.setProjectId(9L);
        assertThatThrownBy(() -> service.rework(2, 3, 4, List.of(edit), 1)).isInstanceOf(HeronBusinessException.class);
        source.setProjectId(2L);
        project.setLatestVersionId(9L);
        assertThatThrownBy(() -> service.rework(2, 3, 4, List.of(edit), 1)).isInstanceOf(HeronBusinessException.class);
        project.setLatestVersionId(4L);
        project.setStatus("RUNNING");
        assertThatThrownBy(() -> service.rework(2, 3, 4, List.of(edit), 1)).isInstanceOf(HeronBusinessException.class);
        verifyNoInteractions(stages, versions);
        verify(tasks, never()).insert(any(HeronProductionTask.class));
    }

    @Test
    void unchangedDraftRejectedAndRealEditKeepsFrozenLineage() {
        var version = new HeronArticleVersion();
        version.setProjectId(2L);
        version.setProductionTaskId(3L);
        version.setContentSnapshot("{\"paragraphs\":[{\"text\":\"" + edit + "\"}]}");
        when(versions.selectById(4L)).thenReturn(version);
        var visual = new HeronRunTask();
        visual.setOutputSnapshot("{\"reworkBase\":{\"draftArtifactId\":30,\"planArtifactId\":31,\"visualArtifactId\":32}}");
        when(stages.byRunNode(3L, "quality.audit")).thenReturn(visual);
        when(artifacts.read(30L)).thenReturn(JSON.writeValueAsBytes(JSON.readTree(version.getContentSnapshot())));
        assertThatThrownBy(() -> service.rework(2, 3, 4, List.of(edit), 1)).hasMessageContaining("先修改");
        when(tasks.insert(any(HeronProductionTask.class))).thenReturn(1);
        service.rework(2, 3, 4, List.of(edit + "现场怎么回事？"), 1);
        var captured = ArgumentCaptor.forClass(HeronProductionTask.class);
        verify(tasks).insert(captured.capture());
        var frozen = JSON.readTree(captured.getValue().getInputSnapshot()).path("rework");
        assertThat(frozen.path("previousVersionId").asLong()).isEqualTo(4L);
        assertThat(frozen.path("visualArtifactId").asInt()).isEqualTo(32);
        assertThat(frozen.path("revisedParagraphs").path(0).asString()).endsWith("现场怎么回事？");
        assertThat(source.getStatus()).isEqualTo("succeeded");
    }

    @Test
    void identicalNumberInAnUnrelatedSentenceIsNotEvidence() {
        var plan = JSON.readTree("{\"evidence_cards\":[{\"quote\":\"站内可以排队充电\"}]}");
        var draft = JSON.readTree("{\"paragraphs\":[{\"card\":1,\"text\":\"申请后多等 30 秒\"}]}");
        String source = "如果需要更多时间，还可以额外申请 30 秒。";
        ArticleDrafter.registerExactQuotes(draft, plan, source);
        assertThat(draft.path("paragraphs").get(0).has("evidence_quotes")).isFalse();
        ArticleStageNodes.applyParagraphEdits(draft, JSON.createArrayNode().add(source));
        ArticleDrafter.registerExactQuotes(draft, plan, source);
        assertThat(draft.path("paragraphs").get(0).path("evidence_quotes").path(0).asString())
            .isEqualTo("还可以额外申请 30 秒");
    }

    @Test
    void preservesCardAndImageQueryAndRejectsShapeDrift() {
        var draft = JSON.readTree("{\"paragraphs\":[{\"card\":1,\"image_query\":\"charger\",\"text\":\"旧文\"}]}");
        assertThatThrownBy(() -> ArticleStageNodes.applyParagraphEdits(draft, JSON.readTree("[]")))
            .isInstanceOf(HeronBusinessException.class);
        assertThatThrownBy(() -> ArticleStageNodes.applyParagraphEdits(draft, JSON.readTree("[{\"card\":2}]")))
            .isInstanceOf(HeronBusinessException.class);
        ArticleStageNodes.applyParagraphEdits(draft, JSON.createArrayNode().add(edit));
        var paragraph = draft.path("paragraphs").path(0);
        assertThat(paragraph.path("card").asInt()).isEqualTo(1);
        assertThat(paragraph.path("image_query").asString()).isEqualTo("charger");
        assertThat(paragraph.path("text").asString()).isEqualTo(edit);
    }
}
