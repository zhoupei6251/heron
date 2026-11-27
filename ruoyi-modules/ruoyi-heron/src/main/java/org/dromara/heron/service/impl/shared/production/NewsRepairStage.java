package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.service.contract.NewsNarrationTiming;
import org.dromara.heron.service.contract.ProductionGate;
import org.dromara.heron.service.impl.shared.media.NewsCover;
import org.dromara.heron.service.impl.shared.media.SubtitleBurn;
import org.dromara.heron.service.impl.shared.support.ProductionProcessService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import static org.dromara.heron.service.impl.shared.production.DeliveryFiles.*;
import static org.dromara.heron.service.impl.shared.production.DeliveryFiles.RAW_FILE;
import static org.dromara.heron.service.impl.shared.production.DeliveryFiles.SHEET_FILE;
import static org.dromara.heron.service.impl.shared.production.NewsRenderStage.relative;
import static org.dromara.heron.service.impl.shared.production.NewsRenderStage.copyDirectory;
import static org.dromara.heron.service.impl.shared.production.ProductionGates.aigcVisibleGate;
import static org.dromara.heron.service.impl.shared.production.ProductionGates.decodeGate;
import static org.dromara.heron.service.impl.shared.production.ProductionGates.gateJson;
import static org.dromara.heron.service.impl.shared.production.ProductionGates.renderGate;
import static org.dromara.heron.service.impl.shared.production.ProductionGates.visualGate;

/** 整片返工：重排问题镜头、重渲染、复核闸与质量报告。 */
public final class NewsRepairStage {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ProductionProcessService processes;
    private final HeronNewsProperties newsProperties;
    private final NewsRenderStage renderStage;
    private final NewsQualityStage qualityStage;

    public NewsRepairStage(ProductionProcessService processes, HeronNewsProperties newsProperties,
                           NewsRenderStage renderStage, NewsQualityStage qualityStage) {
        this.processes = processes;
        this.newsProperties = newsProperties;
        this.renderStage = renderStage;
        this.qualityStage = qualityStage;
    }



    record ReworkedVideo(Path finalFile, Path sheet, Path composition, String checks, JsonNode report,
                                 NewsCover.Result cover) { }

    ReworkedVideo renderRepair(ProductionRunVo run, Path work, ProfileRegistry.Profile profile,
                                       Path originalComposition, JsonNode script, JsonNode renderScript, JsonNode dataset,
                                       List<DirectorPipeline.Shot> shots, List<DirectorVisualRework.Sample> samples,
                                       DirectorVisualRework.Patch patch, Path originalFinal, SubtitleBurn.Prepared burn,
                                       double audioSeconds, String subtitles, List<ProductionGate> originalGates,
                                       NewsNarrationTiming.Span first) throws IOException {
        Path attempt = Files.createDirectory(work.resolve("visual-rework"));
        Path composition = DirectorPipeline.prepare(attempt, profile);
        Files.copy(originalComposition.resolve(VOICE_FILE), composition.resolve(VOICE_FILE));
        Files.copy(originalComposition.resolve(SUBTITLES_FILE), composition.resolve(SUBTITLES_FILE));
        if (burn != null) Files.copy(burn.file(), composition.resolve(burn.file().getFileName()));
        for (String image : shots.stream().map(DirectorPipeline.Shot::image).filter(name -> !name.isBlank()).distinct().toList()) {
            Files.copy(originalComposition.resolve(image), composition.resolve(image));
        }
        // 返工沿用 Agent 创作的镜头 HTML：只重排问题镜头的版式，其余镜头保持 Agent 原作
        boolean agentShots = Files.isDirectory(originalComposition.resolve("shots"));
        if (agentShots) {
            copyDirectory(originalComposition.resolve("shots"), composition.resolve("shots"));
        }
        DirectorPipeline.compose(composition, profile, renderScript, dataset, shots, patch, agentShots);
        String component = relative(work, composition);
        JsonNode check = renderStage.checkComposition(run, work, component);
        Path raw = attempt.resolve(RAW_FILE);
        long began = System.nanoTime();
        renderStage.render(run, work, false, component, relative(work, raw));
        long renderMs = (System.nanoTime() - began) / 1_000_000;
        Path finalFile = attempt.resolve(FINAL_FILE);
        List<ProductionGate> checked = new ArrayList<>(originalGates.stream().filter(gate -> !Set.of("render", "decode", "subtitles_burn",
            "aigc_metadata", "visual", "video_signal", "cover", "aigc_visible").contains(gate.gate())).toList());
        checked.add(renderGate(raw, renderMs, audioSeconds));
        checked.add(decodeGate(renderStage.decode(run, raw), audioSeconds, profile.width(), profile.height()));
        renderStage.remuxRepair(run, work, raw, originalFinal, finalFile, burn);
        decodeGate(renderStage.decode(run, finalFile), audioSeconds, profile.width(), profile.height());
        if (burn != null) {
            checked.add(SubtitleBurn.verify(processes, run, work, relative(work, raw), relative(work, finalFile), burn));
        }
        checked.add(renderStage.aigcMetadataGate(run, finalFile));
        Path sheet = renderStage.contactSheet(run, work, finalFile, attempt.resolve(SHEET_FILE), samples);
        checked.add(visualGate(check, sheet));
        checked.add(renderStage.videoSignalGate(run, work, finalFile));
        checked.add(aigcVisibleGate(check, composition));
        NewsCover.Result cover = newsProperties.getCover().isEnabled()
            ? NewsCover.create(processes, run, work, finalFile, profile.width(), profile.height(), first, attempt) : null;
        if (cover != null) checked.add(cover.gate());
        checked.sort(java.util.Comparator.comparing(ProductionGate::gate));
        String checks = gateJson(checked);
        String report = qualityStage.qualityReport(run, script, dataset, checks, subtitles, sheet, profile);
        return new ReworkedVideo(finalFile, sheet, composition, checks, report == null ? JsonNodeFactory.instance.objectNode()
            : JSON.readTree(report), cover);
    }
}
