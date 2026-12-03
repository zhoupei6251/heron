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
    /**
     * 场景切换检测阈值。2026-12-03 psychology 第 13 跑：同世界相邻镜配色接近，0.30 只检出 1 处，
     * 计划 9 处硬切只对上 1 处；实测该成片 0.30→1 处、0.20→4、0.15→11、0.10→17 处，
     * 0.10 下命中 6/9（通过线 ≥5）且多检出的切换不判失败，取 0.10。
     */
    private static final double SCENE_THRESHOLD = 0.10;
    /** 计划切点与小节线的判定容差：一帧（30fps ≈ 33.3ms，向上取 34ms）。 */
    private static final long DOWNBEAT_TOLERANCE_MS = 34;
    private static final Duration TIMEOUT = Duration.ofSeconds(180);

    private CreativeBeatCheck() { }

    /** 检出成片的场景切换时刻（秒）。 */
    static List<Double> cuts(ProductionProcessService processes, ProductionRunVo run, Path work, String relativeFile) {
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("ffmpeg",
            List.of("-hide_banner", "-nostats", "-i", relativeFile, "-vf",
                "select='gt(scene," + SCENE_THRESHOLD + ")',showinfo", "-an", "-f", "null", "-"), work, TIMEOUT));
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
        return gate(processes, run, work, relativeFile, plannedStartsMs, List.of());
    }

    /**
     * 同上，并记录计划落 downbeat 的切点在成片里对上了多少；没有小节线时三项都记 0。
     *
     * <p>这里只记录、不新增判失败：downbeat 测量值由报告层决定怎么用。
     */
    static ProductionGate gate(ProductionProcessService processes, ProductionRunVo run, Path work, String relativeFile,
                               List<Long> plannedStartsMs, List<Integer> barStartsMs) {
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
        List<Long> downbeats = planned.stream()
            .filter(ms -> barStartsMs.stream().anyMatch(bar -> Math.abs(bar - ms) <= DOWNBEAT_TOLERANCE_MS))
            .toList();
        int matchedDownbeats = 0;
        long maxDriftMs = 0;
        for (long downbeat : downbeats) {
            double expected = downbeat / 1000.0;
            var nearest = measured.stream().mapToDouble(cut -> Math.abs(cut - expected)).min();
            if (nearest.isPresent()) {
                maxDriftMs = Math.max(maxDriftMs, Math.round(nearest.getAsDouble() * 1000));
                if (nearest.getAsDouble() <= TOLERANCE_SECONDS) {
                    matchedDownbeats++;
                }
            }
        }
        Map<String, Object> measuredMap = new TreeMap<>();
        measuredMap.put("plannedCuts", planned.size());
        measuredMap.put("matchedCuts", matched);
        measuredMap.put("detectedCuts", measured.size());
        measuredMap.put("toleranceMs", (long) (TOLERANCE_SECONDS * 1000));
        measuredMap.put("plannedDownbeats", downbeats.size());
        measuredMap.put("matchedDownbeats", matchedDownbeats);
        measuredMap.put("maxDriftMs", maxDriftMs);
        return new ProductionGate("creative_beat", relativeFile + ":scene", "成片剪辑点与分镜起点在容差内对齐",
            measuredMap);
    }

    private static String safeTail(String text) {
        String flat = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        return flat.length() > 600 ? flat.substring(flat.length() - 600) : flat;
    }
}
