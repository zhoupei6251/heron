package org.dromara.heron.content.article.application;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** CSV 导入只认表头，不猜列序；中文列名与 BOM 都要能处理。 */
class ArticleMetricCsvTest {

    @Test
    void parsesChineseHeaderAndBom() {
        String csv = "\uFEFF作品ID,窗口,阅读量,展现量,点击率,完读率,点赞\n"
            + "9001,24h,12000,80000,15%,42.5%,320\n";
        var rows = ArticleMetricCsv.parse(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().publicationId()).isEqualTo(9001L);
        assertThat(rows.getFirst().windowKey()).isEqualTo("24h");
        assertThat(rows.getFirst().metrics().path("views").asDouble()).isEqualTo(12000);
        assertThat(rows.getFirst().metrics().path("ctr").asDouble()).isEqualTo(15);
        assertThat(rows.getFirst().metrics().path("completionRate").asDouble()).isEqualTo(42.5);
    }

    @Test
    void rejectsMissingHeader() {
        String csv = "id,window,views\n9001,24h,12000\n";
        assertThatThrownBy(() -> ArticleMetricCsv.parse(
            new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("publicationId");
    }

    @Test
    void rejectsNegativeMetric() {
        String csv = "publicationId,windowKey,views\n9001,24h,-1\n";
        assertThatThrownBy(() -> ArticleMetricCsv.parse(
            new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("views");
    }

    @Test
    void rejectsRowWithoutAnyMetric() {
        String csv = "publicationId,windowKey\n9001,24h\n";
        assertThatThrownBy(() -> ArticleMetricCsv.parse(
            new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("没有任何指标");
    }
}
