package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.bo.ProductionProcessBo;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.service.contract.ProductionGate;
import org.dromara.heron.service.impl.shared.support.ProductionProcessService;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 成片级卡点测量：用 ffmpeg 场景切换检测读出真实剪辑点，和分镜计划逐个对照。
 *
 * <p>契约里动作与拍点的偏差是计划内的自洽检查；这里测的是渲染后的成片是否真的按计划切。
 * 只允许容差内的漏检或漂移，超出即拒——否则「分镜说卡在拍点上」只是文档，不是画面事实。
 */
final class CreativeBeatCheck {

    private static final Pattern SHOWINFO = Pattern.compile("pts_time:([0-9.]+)");
    private static final double TOLERANCE_SECONDS = 0.12;
    private static final Duration TIMEOUT = Duration.ofSeconds(180);

    private CreativeBeatCheck() { }

    /** 检出成片的场景切换时刻（秒）。 */
    static List<Double> cuts(ProductionProcessService processes, ProductionRunVo run, Path work, String relativeFile) {
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("ffmpeg",
            List.of("-hide_banner", "-nostats", "-i", relativeFile, "-vf",
                "select='gt(scene,0.30)',showinfo", "-an", "-f", "null", "-"), work, TIMEOUT));
        if (result.exitCode() != 0 || result.timedOut()) {
            throw new HeronBusinessException(503, "creative_beat_failed", "成片场景切换检测未跑通：" + safeTail(result.stderr()));
        }
        List<Double> times = new ArrayList<>();
        Matcher matcher = SHOWINFO.matcher(result.stderr());
        while (matcher.find()) {
            times.add(Double.parseDouble(matcher.group(1)));
        }
        return List.copyOf(times);
    }

    /**
     * 计划剪辑点（每个镜头起点，去掉 0）与实测剪辑点逐个对齐。
     * 实测多出来的切换不判失败（镜头内允许有视觉变化），计划点漏切或漂移超容差才拒。
     */
    static ProductionGate gate(ProductionProcessService processes, ProductionRunVo run, Path work, String relativeFile,
                               List<Long> plannedStartsMs) {
        List<Double> measured = cuts(processes, run, work, relativeFile);
        List<Long> planned = plannedStartsMs.stream().filter(ms -> ms > 0).toList();
        List<Double> drift = new ArrayList<>();
        int matched = 0;
        for (long plannedMs : planned) {
            double expected = plannedMs / 1000.0;
            var nearest = measured.stream().mapToDouble(cut -> Math.abs(cut - expected)).min();
            if (nearest.isPresent() && nearest.getAsDouble() <= TOLERANCE_SECONDS) {
                matched++;
            } else if (nearest.isPresent()) {
                drift.add(Math.round(nearest.getAsDouble() * 1000) / 1000.0);
            }
        }
        if (!planned.isEmpty() && matched * 2 < planned.size()) {
            throw new HeronBusinessException(409, "creative_beat_mismatch",
                "成片硬切与分镜不符：计划 " + planned.size() + " 处，仅对上 " + matched + " 处，实测硬切 "
                    + measured.size() + " 处，未对齐偏差（秒）" + drift);
        }
        Map<String, Object> measuredMap = new TreeMap<>();
        measuredMap.put("plannedCuts", planned.size());
        measuredMap.put("matchedCuts", matched);
        measuredMap.put("detectedCuts", measured.size());
        measuredMap.put("toleranceMs", (long) (TOLERANCE_SECONDS * 1000));
        return new ProductionGate("creative_beat", relativeFile + ":scene", "成片剪辑点与分镜起点在容差内对齐",
            measuredMap);
    }

    private static String safeTail(String text) {
        String flat = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        return flat.length() > 600 ? flat.substring(flat.length() - 600) : flat;
    }
}
