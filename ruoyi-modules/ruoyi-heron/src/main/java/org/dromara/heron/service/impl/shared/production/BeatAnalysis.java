package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.service.impl.shared.support.ProductionProcessService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.CreativeContracts.BeatAnchor;
import org.dromara.heron.domain.CreativeContracts.EnergyPoint;
import org.dromara.heron.domain.CreativeContracts.MusicMap;
import org.dromara.heron.domain.CreativeContracts.MusicSection;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.springframework.stereotype.Service;

import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * BGM 节拍分析：能量包络峰值检测，产出节拍时刻表给视觉同步。
 *
 * <p>为什么不引 librosa/aubio：整库依赖只为一个 onset 检测太重；低频段
 * RMS 包络 + 滑动均值阈值在这个仓库的 BGM（电子/氛围类）上足够稳定，
 * Java 端零新依赖。误差可接受：视觉同步要的是节拍感，不是乐谱级精度。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BeatAnalysis {

    /** 现有 BGM 没有拍号标注；相位可以选，拍号不能可靠推断，按上游缺省用 4/4。 */
    private static final int DEFAULT_METER = 4;
    /** 峰值判定：窗口能量超过前后 1s 邻域中位数的倍数——局部对比而非全曲均值，
     *  连续噪声（粉噪/白噪）全曲均匀，局部对比检不出峰，正好用来拒绝无节拍素材。 */
    private static final double PEAK_RATIO = 2.2;
    /** 相邻节拍最小间隔（秒）：防同一次打击被拆成两拍。 */
    private static final double MIN_GAP = 0.25;
    /** 分析只取低频打击乐段（Hz）。 */
    private static final int HIGH_HZ = 300;
    private static final int WINDOW = 512;
    /** 邻域半径（秒）：峰值要显著高于邻域才是一拍。 */
    private static final double NEIGHBOR_SEC = 1.0;

    private final ProductionProcessService processes;

    /** tempo = 平均节拍间隔（秒）；times = 逐拍时刻。 */
    public record Beats(double tempo, List<Double> times, String source) { }

    /**
     * 分析一条 BGM：先 ffmpeg 抽低频单声道 wav，再能量包络找峰。
     *
     * <p>分析失败抛出——调用方决定是否回退无节拍模式；静默给空节拍
     * 会让视觉同步悄悄失效，那比失败更难排查。
     */
    public Beats analyze(ProductionRunVo run, Path work, Path bgm) {
        var audio = envelope(run, work, bgm);
        var peaks = peaks(audio.rms(), audio.step(), audio.rms().length);
        return new Beats(round3(interval(peaks, audio.step())), peaks.stream()
            .map(i -> round3(i * audio.step())).toList(), bgm.getFileName().toString());
    }

    /** 使用实际音频窗口计算拍点和 1 秒能量采样，不循环短曲伪造乐句。 */
    MusicMap analyzeMusic(ProductionRunVo run, Path work, Path bgm, String assetId, String source,
                          String license, String useScope, int durationMs) {
        var audio = envelope(run, work, bgm);
        return musicMap(audio.rms(), audio.step(), assetId, source, license, useScope, durationMs);
    }

    private record Envelope(double[] rms, double step) { }

    private Envelope envelope(ProductionRunVo run, Path work, Path bgm) {
        Path wav = work.resolve("beat-analysis.wav");
        var result = processes.run(run, new org.dromara.heron.domain.bo.ProductionProcessBo(
            "ffmpeg", List.of("-v", "error", "-i", bgm.toAbsolutePath().toString(),
                "-af", "highpass=f=60,lowpass=f=" + HIGH_HZ + ",aresample=44100", "-ac", "1",
                "-t", "300", "beat-analysis.wav", "-y"), work, java.time.Duration.ofSeconds(60)));
        if (result.exitCode() != 0) {
            throw new HeronBusinessException(503, "beat_analysis_failed", "BGM 节拍分析失败：低频段提取失败");
        }
        try (var stream = new java.io.BufferedInputStream(java.nio.file.Files.newInputStream(wav))) {
            var audio = AudioSystem.getAudioInputStream(stream);
            var format = audio.getFormat();
            if (format.getSampleSizeInBits() != 16 || format.getChannels() != 1) {
                throw new HeronBusinessException(503, "beat_analysis_failed", "节拍分析只支持 16bit 单声道 wav");
            }
            byte[] raw = audio.readAllBytes();
            int rate = (int) format.getSampleRate();
            int count = raw.length / 2;
            double[] rms = new double[count / WINDOW];
            for (int i = 0; i < rms.length; i++) {
                double energy = 0;
                for (int j = 0; j < WINDOW; j++) {
                    int offset = (i * WINDOW + j) * 2;
                    int sample = (short) ((raw[offset] & 0xff) | (raw[offset + 1] << 8));
                    energy += sample * sample;
                }
                rms[i] = Math.sqrt(energy / WINDOW);
            }
            return new Envelope(rms, WINDOW / (double) rate);
        } catch (UnsupportedAudioFileException | IOException e) {
            throw new HeronBusinessException(503, "beat_analysis_failed", "节拍分析音频不可读", e);
        }
    }

    /**
     * 把低频能量包络转成拍点与小节网格。纯函数，便于用合成包络单独验证。
     *
     * <p>小节线可空：拟合不出两个小节时返回空列表并记日志，下游退回只有拍点的模式。
     */
    public static MusicMap musicMap(double[] envelope, double step, String assetId, String source, String license,
                                    String useScope, int durationMs) {
        int limit = (int) Math.ceil(durationMs / (step * 1000));
        if (limit < 1 || limit > envelope.length + 1) {
            throw new HeronBusinessException(409, "creative_music_short", "实测音乐无法覆盖成片 " + durationMs + "ms");
        }
        limit = Math.min(limit, envelope.length);
        List<Integer> peaks = peaks(envelope, step, limit);
        double maxPeak = peaks.stream().mapToDouble(i -> envelope[i]).max().orElseThrow();
        List<BeatAnchor> anchors = new ArrayList<>();
        for (int peak : peaks) {
            int timeMs = (int) Math.round(peak * step * 1000);
            if (timeMs < durationMs) {
                anchors.add(new BeatAnchor("a" + (anchors.size() + 1), timeMs, round3(envelope[peak] / maxPeak)));
            }
        }
        List<EnergyPoint> points = new ArrayList<>();
        double max = 0;
        for (int start = 0; start < durationMs; start += 1000) {
            int from = (int) (start / (step * 1000));
            int to = Math.min(limit, (int) ((start + 1000) / (step * 1000)));
            double sum = 0;
            for (int i = from; i < to; i++) {
                sum += envelope[i] * envelope[i];
            }
            double energy = Math.sqrt(sum / Math.max(1, to - from));
            max = Math.max(max, energy);
            points.add(new EnergyPoint(start, energy));
        }
        for (int i = 0; i < points.size(); i++) {
            var point = points.get(i);
            points.set(i, new EnergyPoint(point.timeMs(), round3(point.energy() / max)));
        }
        List<MusicSection> sections = new ArrayList<>();
        int start = 0;
        String label = section(points, 0);
        for (int i = 4; i < points.size(); i += 4) {
            String next = section(points, i);
            if (!label.equals(next)) {
                int boundary = points.get(i).timeMs();
                sections.add(new MusicSection(label, start, boundary));
                label = next;
                start = boundary;
            }
        }
        sections.add(new MusicSection(label, start, durationMs));
        return new MusicMap(assetId, source, license, useScope, round3(60 / interval(peaks, step)), durationMs,
            sections, anchors, points, DEFAULT_METER, barStarts(peaks, envelope, step, durationMs));
    }

    /**
     * 按低频能量在 meter 个相位里选最重的那个，取每 meter 个拍点为小节线（downbeat）。
     *
     * <p>不足两个小节就不声称有网格：返回空并记日志，绝不因此让整片失败。
     */
    private static List<Integer> barStarts(List<Integer> peaks, double[] envelope, double step, int durationMs) {
        int meter = DEFAULT_METER;
        if (peaks.size() < meter * 2) {
            log.warn("BGM 拍点不足以形成两个小节，barStarts 留空（拍点数={}，meter={}）", peaks.size(), meter);
            return List.of();
        }
        int best = 0;
        double heaviest = -1;
        for (int offset = 0; offset < meter; offset++) {
            double energy = 0;
            for (int i = offset; i < peaks.size(); i += meter) {
                energy += envelope[peaks.get(i)];
            }
            if (energy > heaviest) {
                heaviest = energy;
                best = offset;
            }
        }
        List<Integer> bars = new ArrayList<>();
        for (int i = best; i < peaks.size(); i += meter) {
            int timeMs = (int) Math.round(peaks.get(i) * step * 1000);
            if (timeMs > 0 && timeMs < durationMs) {
                bars.add(timeMs);
            }
        }
        if (bars.size() < 2) {
            log.warn("BGM 小节不足两条，barStarts 留空（拍点数={}，meter={}，小节数={}）", peaks.size(), meter, bars.size());
            return List.of();
        }
        return List.copyOf(bars);
    }

    // shortcut: 可复核的能量段，不声称识别了小节或乐曲结构；有标注音轨后再校准或接入乐句分析。
    private static String section(List<EnergyPoint> points, int start) {
        double energy = points.subList(start, Math.min(start + 4, points.size())).stream()
            .mapToDouble(EnergyPoint::energy).average().orElseThrow();
        return energy >= .76 ? "peak" : energy >= .38 ? "build" : "quiet";
    }

    private static double interval(List<Integer> peaks, double step) {
        return (peaks.getLast() - peaks.getFirst()) * step / (peaks.size() - 1);
    }

    private static List<Integer> peaks(double[] envelope, double step, int limit) {
        int neighbor = Math.max(1, (int) Math.round(NEIGHBOR_SEC / step));
        double[] locals = new double[neighbor * 2];
        List<Integer> beats = new ArrayList<>();
        double last = -MIN_GAP;
        for (int i = 0; i < limit; i++) {
            double t = i * step;
            if (t - last < MIN_GAP || envelope[i] <= 100) {
                continue;
            }
            int count = 0;
            for (int j = Math.max(0, i - neighbor); j <= Math.min(limit - 1, i + neighbor); j++) {
                if (j != i) {
                    locals[count++] = envelope[j];
                }
            }
            java.util.Arrays.sort(locals, 0, count);
            if (count > 0 && envelope[i] > locals[count / 2] * PEAK_RATIO) {
                beats.add(i);
                last = t;
            }
        }
        if (beats.size() < 4) {
            throw new HeronBusinessException(509, "beat_analysis_failed", "节拍数过少，BGM 可能不适合节拍驱动视觉");
        }
        return beats;
    }

    private static double round3(double value) {
        return Math.round(value * 1000) / 1000.0;
    }
}
