package org.dromara.heron.service.impl.shared.production;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.service.impl.shared.quality.QualityCriteria;
import org.dromara.heron.service.impl.shared.quality.QualityReviewer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import static org.dromara.heron.service.impl.shared.production.DeliveryFiles.SHEET_TILES;
import static org.dromara.heron.service.impl.shared.production.NewsDirectorStage.focusMap;

/** 成片质量审稿：把冻结输入与成片证据交给质检，审稿失败不阻断草稿交付。 */
@Slf4j
public final class NewsQualityStage {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final QualityReviewer qualityReviewer;

    public NewsQualityStage(QualityReviewer qualityReviewer) {
        this.qualityReviewer = qualityReviewer;
    }

    String qualityReport(ProductionRunVo run, JsonNode script, JsonNode dataset, String checks,
                         String subtitles, Path sheet, ProfileRegistry.Profile profile) {
        try {
            QualityCriteria.Context ctx = new QualityCriteria.Context(run.versionId(), "final", script, dataset,
                JSON.readTree(checks), subtitles == null ? null : JSON.readTree(subtitles), focusMap(script, dataset));
            return qualityReviewer.review(run, ctx, sheet, SHEET_TILES, profile == null ? "legacy" : profile.id());
        } catch (RuntimeException e) {
            log.warn("质量审稿未完成，成片照常交付（versionId={}）：{}", run.versionId(), e.getMessage());
            return null;
        }
    }
}
