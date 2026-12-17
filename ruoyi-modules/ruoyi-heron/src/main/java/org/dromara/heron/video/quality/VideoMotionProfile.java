package org.dromara.heron.video.quality;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.bo.ProductionProcessBo;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.support.ProductionProcessService;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 成片运动曲线：每秒平均帧间差（YDIF）、峰值秒与平秒数。
 *
 * <p>为什么要有这一层：黑场与冻结段（{@link VideoSignalCheck}）只回答「有没有整段不动」，
 * 回答不了「哪几秒最平、峰值落在哪、整片的能量形状是什么」。审片拿这条曲线对照联络表看节奏，
 * 不再只凭零星样本猜整片。
 *
 * <p>口径与 data/tools/benchmark/measure.mjs 的 motionCurve / motionPeaks / flatSeconds 一致：
 * 每秒一格取平均 YDIF，首帧无前帧不计；曲线中比相邻秒高且高于静止线的局部峰最多取三个；
 * 低于静止线的秒数记为平秒。只取 YDIF 键，避免 signalstats 全部键把子进程输出撑过 1MiB。
 */
public final class VideoMotionProfile {

    /** 近静止线：每秒平均 YDIF 低于它算这一秒画面几乎不动（与 measure.mjs 的 STILL_DIFF 一致）。 */
    static final double STILL_DIFF = 0.05;

    /** 峰值最多取几个：只给审片指方向，不列完整时间表。 */
    static final int PEAK_LIMIT = 3;

    private static final Duration TIMEOUT = Duration.ofSeconds(180);

    /** scale 缩到 270 宽再算：帧间差是平均绝对差，缩放几乎不改它，但能快几倍（与 measure.mjs 同口径）。 */
    private static final String FILTER = "scale=270:-2,signalstats,metadata=print:key=lavfi.signalstats.YDIF:file=-";

    private static final Pattern YDIF = Pattern.compile("^lavfi\\.signalstats\\.YDIF=(\\S+)");

    private VideoMotionProfile() { }

    /** 一个运动峰值秒：秒索引与每秒平均帧间差。 */
    public record Peak(int sec, double diff) { }

    /** 一次运动曲线的结果；seconds 是成片时长（秒，两位小数）。 */
    public record Result(double seconds, List<Double> motionCurve, List<Peak> motionPeaks, int flatSeconds) {

        /** 可直接进闸 measured 或阶段状态的普通 Map（秒、曲线、峰值、平秒数）。 */
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("seconds", seconds);
            map.put("motionCurve", motionCurve);
            map.put("motionPeaks", motionPeaks.stream()
                .map(peak -> Map.<String, Object>of("sec", peak.sec(), "diff", peak.diff())).toList());
            map.put("flatSeconds", flatSeconds);
            return map;
        }
    }

    /**
     * 跑一遍运动曲线检测。
     *
     * @param relativeFile 相对工作目录的成片路径
     * @param videoSeconds 成片时长，用来分秒与算帧率
     * @throws HeronBusinessException 503 {@code news_video_motion_failed} 子进程失败或超时
     */
    public static Result run(ProductionProcessService processes, ProductionRunVo run, Path work, String relativeFile,
                             double videoSeconds) {
        List<String> args = List.of("-hide_banner", "-nostats", "-i", relativeFile, "-an", "-vf", FILTER,
            "-f", "null", "-");
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("ffmpeg", args, work, TIMEOUT));
        if (result.exitCode() != 0 || result.timedOut()) {
            throw new HeronBusinessException(503, "news_video_motion_failed",
                "运动曲线检测没有跑通：" + tail(result.stderr()));
        }
        return parse(result.stdout(), videoSeconds);
    }

    /**
     * 从 ffmpeg metadata 打印的 stdout 算曲线。
     *
     * <p>只认 {@code frame:} 与 {@code lavfi.signalstats.YDIF=} 两类行；数值读不出的帧丢弃，
     * 真正没有有效帧时曲线全为 0（平秒数等于格数），由上层按需判读。
     */
    public static Result parse(String stdout, double videoSeconds) {
        List<Double> diffs = new ArrayList<>();
        boolean inFrame = false;
        double pending = Double.NaN;
        String text = stdout == null ? "" : stdout;
        for (String raw : text.split("\\R")) {
            String line = raw.strip();
            if (line.startsWith("frame:")) {
                if (inFrame && !Double.isNaN(pending)) {
                    diffs.add(pending);
                }
                inFrame = true;
                pending = Double.NaN;
                continue;
            }
            if (!inFrame) {
                continue;
            }
            Matcher matcher = YDIF.matcher(line);
            if (matcher.find()) {
                double value = number(matcher.group(1));
                if (!Double.isNaN(value)) {
                    pending = value;
                }
            }
        }
        if (inFrame && !Double.isNaN(pending)) {
            diffs.add(pending);
        }
        int frameCount = diffs.size();
        int buckets = Math.max(1, (int) Math.ceil(Math.max(0, videoSeconds)));
        double fps = videoSeconds > 0 ? frameCount / videoSeconds : 0;
        double[] sums = new double[buckets];
        int[] counts = new int[buckets];
        if (fps > 0) {
            for (int i = 1; i < frameCount; i++) {
                int sec = Math.min(buckets - 1, (int) Math.floor(i / fps));
                sums[sec] += diffs.get(i);
                counts[sec] += 1;
            }
        }
        List<Double> curve = new ArrayList<>(buckets);
        for (int i = 0; i < buckets; i++) {
            curve.add(counts[i] == 0 ? 0.0 : round3(sums[i] / counts[i]));
        }
        return summarize(videoSeconds, List.copyOf(curve));
    }

    private static Result summarize(double videoSeconds, List<Double> curve) {
        List<Peak> peaks = new ArrayList<>();
        for (int i = 0; i < curve.size(); i++) {
            double left = i > 0 ? curve.get(i - 1) : -1;
            double right = i + 1 < curve.size() ? curve.get(i + 1) : -1;
            if (curve.get(i) > left && curve.get(i) >= right && curve.get(i) > STILL_DIFF) {
                peaks.add(new Peak(i, curve.get(i)));
            }
        }
        peaks.sort((a, b) -> Double.compare(b.diff(), a.diff()) != 0
            ? Double.compare(b.diff(), a.diff()) : Integer.compare(a.sec(), b.sec()));
        List<Peak> top = peaks.size() > PEAK_LIMIT ? List.copyOf(peaks.subList(0, PEAK_LIMIT)) : List.copyOf(peaks);
        int flatSeconds = (int) curve.stream().filter(value -> value < STILL_DIFF).count();
        return new Result(round2(videoSeconds), curve, top, flatSeconds);
    }

    private static double number(String text) {
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    private static String tail(String text) {
        if (text == null || text.isBlank()) {
            return "（无输出）";
        }
        return text.length() <= 200 ? text : text.substring(text.length() - 200);
    }
}
