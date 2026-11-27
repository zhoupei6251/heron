package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.service.impl.shared.support.ProductionProcessService;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.service.contract.NewsNarrationTiming;
import org.dromara.heron.service.impl.shared.media.AudioLoudness;
import org.dromara.heron.service.impl.shared.media.SoundCue;
import org.dromara.heron.service.impl.shared.media.SoundCueMixer;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.service.contract.ProductionGate;
import org.dromara.heron.service.impl.shared.media.BgmCatalog;
import org.dromara.heron.service.impl.shared.media.SubtitleBurn;
import org.dromara.heron.domain.bo.ProductionProcessBo;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import static org.dromara.heron.service.impl.shared.production.DeliveryFiles.*;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 音频渲染与混音滤镜：不持有流水线状态，只读配置与进程服务。 */
public final class NewsAudioStage {

    private final ProductionProcessService processes;
    private final HeronProductionProperties properties;

    public NewsAudioStage(ProductionProcessService processes, HeronProductionProperties properties) {
        this.processes = processes;
        this.properties = properties;
    }

    /** V3：只使用实测场景窗与字幕句窗规划，音效床非空时才作为额外混音输入。 */
    public SoundCueMixer.Result renderSoundCues(ProductionRunVo run, Path work,
                                                   List<NewsNarrationTiming.Span> timeline,
                                                   JsonNode subtitles, JsonNode script) {
        List<SoundCue.Window> scenes = timeline.stream()
            .map(span -> new SoundCue.Window(span.id(), span.startMs(), span.endMs())).toList();
        List<SoundCue.Window> narration = new ArrayList<>();
        for (int index = 0; index < subtitles.size(); index++) {
            JsonNode cue = subtitles.get(index);
            narration.add(new SoundCue.Window("cue-" + (index + 1), cue.path("startMs").asLong(-1),
                cue.path("endMs").asLong(-1)));
        }
        Path root = properties.getNewsTemplate();
        Path sfx = root == null ? Path.of("data/audio/sfx") : root.toAbsolutePath().normalize().getParent()
            .resolve("audio").resolve("sfx");
        SoundCue.Plan plan = SoundCue.plan(scenes, narration, script, sfx);
        return SoundCueMixer.render(processes, run, work, plan, narration,
            timeline.getLast().endMs());
    }

    /**
     * 混音滤镜链。
     *
     * <p>旁白先按实测响度加增益，再限幅；配乐连包络一起加增益再限幅；两路相加后还要再限一次——
     * 两路各自的峰值都不越界，不代表相加后不越界。
     */
    public static String mixFilter(String envelope, double voiceGain, double bgmGain, boolean withBgm) {
        String limiter = AudioLoudness.limiter();
        StringBuilder text = new StringBuilder();
        text.append("[0:a]volume=").append(AudioLoudness.fmt(AudioLoudness.factor(voiceGain)))
            .append(',').append(limiter).append("[vo];");
        if (withBgm) {
            text.append("[1:a]").append(envelope)
                .append(",volume=").append(AudioLoudness.fmt(AudioLoudness.factor(bgmGain)))
                .append(',').append(limiter).append("[bg];");
            text.append("[vo][bg]amix=inputs=2:duration=first:dropout_transition=0:normalize=0,")
                .append(limiter).append("[mix]");
        } else {
            text.append("[vo]").append(limiter).append("[mix]");
        }
        return text.toString();
    }

    /**
     * 正文配乐增益0.22，实际结尾内平滑升至0.40，完整片尾淡出；短结尾缩短两段过渡。
     */
    public static String bgmEnvelope(NewsNarrationTiming.Span closing) {
        if (closing == null || !"closing-slot".equals(closing.id()) || closing.startMs() < 0
            || closing.endMs() <= closing.startMs()) {
            throw new HeronBusinessException(409, "news_audio_alignment", "配乐缺少有效的实际结尾时间");
        }
        double start = closing.startMs() / 1000.0;
        double total = closing.endMs() / 1000.0;
        double halfClosing = (closing.endMs() - closing.startMs()) / 2000.0;
        double rise = Math.min(0.8, halfClosing);
        double fade = Math.min(1.2, halfClosing);
        return "atrim=duration=" + fmt(total) + ",asetpts=PTS-STARTPTS,"
            + "volume='if(isnan(t),0.22,0.22+0.18*min(1,max(0,(t-" + fmt(start) + ")/" + fmt(rise)
            + ")))':eval=frame,afade=t=in:st=0:d=" + fmt(Math.min(0.8, total / 2)) + ","
            + "afade=t=out:st=" + fmt(total - fade) + ":d=" + fmt(fade);
    }

    static String fmt(double seconds) {
        return String.format(java.util.Locale.ROOT, "%.3f", seconds);
    }

    private record MixAttempt(boolean ok, double voiceGain, AudioLoudness.Measurement measured, int attempts) { }

    record AudioMix(Path finalFile, ProductionGate gate) { }

    AudioMix mixAndTag(ProductionRunVo run, Path work, NewsNarrationTiming.Span closing, Path sfxBed,
                               JsonNode script, JsonNode input, SubtitleBurn.Prepared subtitles,
                               BgmCatalog.Pick pick) {
        // 测旁白：量的是渲染后成片里的那条音轨，不是工作目录里的配音文件
        AudioLoudness.Measurement voice = AudioLoudness.measureFile(processes, run, work, RAW_FILE);
        double voiceGain = AudioLoudness.voiceGain(voice);
        Path bgm = pick.file();
        String envelope = bgmEnvelope(closing);
        AudioLoudness.Measurement bgmMeasured = null;
        double bgmGain = 0;
        if (bgm != null) {
            // 配乐连包络一起测：正文与片尾音量不同，只测原始曲目会算错增益
            bgmMeasured = AudioLoudness.measureBgm(processes, run, work, bgm, envelope);
            bgmGain = AudioLoudness.bgmGain(bgmMeasured);
        }
        MixAttempt attempt = mixAndMeasure(run, work, bgm, envelope, voiceGain, bgmGain, sfxBed, subtitles, MIX_ATTEMPTS);
        boolean bgmDropped = false;
        if (!attempt.ok() && bgm != null) {
            // 配乐导致超标：去掉配乐重来一次，不为音乐卡住出片
            attempt = mixAndMeasure(run, work, null, envelope, voiceGain, 0, sfxBed, subtitles, MIX_ATTEMPTS);
            bgmDropped = true;
        }
        if (!attempt.ok()) {
            throw new HeronBusinessException(409, "news_audio_loudness_failed",
                "成片响度不达标：整体 " + fmt(attempt.measured().integratedLufs()) + " LUFS，真峰值 "
                    + fmt(attempt.measured().truePeakDb()) + " dBTP；目标 " + fmt(AudioLoudness.TARGET_LUFS)
                    + " LUFS ±" + fmt(AudioLoudness.TOLERANCE_LUFS) + "，真峰值上限 "
                    + fmt(AudioLoudness.MAX_TRUE_PEAK) + " dBTP");
        }
        return new AudioMix(work.resolve(FINAL_FILE),
            audioMixGate(voice, attempt, bgm, bgmMeasured, bgmGain, bgmDropped, sfxBed != null, pick));
    }

    private MixAttempt mixAndMeasure(ProductionRunVo run, Path work, Path bgm, String envelope,
                                      double voiceGain, double bgmGain, Path sfxBed,
                                      SubtitleBurn.Prepared subtitles, int maxAttempts) {
        double gain = voiceGain;
        AudioLoudness.Measurement measured = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            mixTo(run, work, bgm, envelope, gain, bgmGain, sfxBed, subtitles);
            measured = AudioLoudness.measureFile(processes, run, work, FINAL_FILE);
            if (measured.deliveryOk()) {
                return new MixAttempt(true, gain, measured, attempt);
            }
            double residual = AudioLoudness.TARGET_LUFS - measured.integratedLufs();
            if (Math.abs(residual) < 0.2) {
                // 差得不多但仍在范围外：再混一次也不会变，去留由失败分支处理
                break;
            }
            gain += residual;
        }
        return new MixAttempt(false, gain, measured, maxAttempts);
    }

    public void mixTo(ProductionRunVo run, Path work, Path bgm, String envelope,
               double voiceGain, double bgmGain, Path sfxBed) {
        mixTo(run, work, bgm, envelope, voiceGain, bgmGain, sfxBed, null);
    }

    public void mixTo(ProductionRunVo run, Path work, Path bgm, String envelope,
               double voiceGain, double bgmGain, Path sfxBed, SubtitleBurn.Prepared subtitles) {
        List<String> command = new ArrayList<>();
        command.addAll(List.of("-y", "-loglevel", "error", "-i", RAW_FILE));
        int sfxInput = 1;
        if (bgm != null) {
            command.addAll(List.of("-stream_loop", "-1", "-i", bgm.toAbsolutePath().toString()));
            sfxInput = 2;
        }
        if (sfxBed != null) {
            command.addAll(List.of("-i", sfxBed.toAbsolutePath().toString()));
        }
        String filter = mixFilter(envelope, voiceGain, bgmGain, bgm != null);
        if (sfxBed != null) {
            filter = SoundCueMixer.mixIntoBus(filter, "[" + sfxInput + ":a]");
        }
        if (subtitles != null) {
            filter = "[0:v]" + SubtitleBurn.videoFilter(subtitles) + "[v];" + filter;
        }
        command.addAll(List.of("-filter_complex", filter));
        command.addAll(List.of("-map", subtitles == null ? "0:v:0" : "[v]", "-map", "[mix]"));
        if (subtitles == null) {
            command.addAll(List.of("-c:v", "copy"));
        } else {
            command.addAll(List.of("-c:v", "libx264", "-preset", "medium", "-crf", "16", "-pix_fmt", "yuv420p"));
        }
        command.addAll(List.of("-c:a", "aac", "-b:a", "160k"));
        command.addAll(List.of("-movflags", "+use_metadata_tags",
            "-metadata", AIGC_TAG + "=" + AIGC_STATEMENT, FINAL_FILE));
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("ffmpeg", command,
            work, PACKAGE_TIMEOUT));
        if (result.exitCode() != 0 || size(work.resolve(FINAL_FILE)) <= 0) {
            // 混音失败不静默降级成无 BGM：退回去等于掩盖一次真实的编码失败
            if (subtitles != null) {
                throw new HeronBusinessException(503, "news_subtitles_burn_failed",
                    "字幕烧录或 AIGC 元数据写入失败：" + safeTail(result.stderr()));
            }
            throw new HeronBusinessException(503, "news_aigc_metadata_failed", "写入 AIGC 元数据失败");
        }
    }

    private static ProductionGate audioMixGate(AudioLoudness.Measurement voice, MixAttempt attempt, Path bgm,
                                     AudioLoudness.Measurement bgmMeasured, double bgmGain,
                                     boolean bgmDropped, boolean withSfx, BgmCatalog.Pick pick) {
        Map<String, Object> measured = new TreeMap<>();
        measured.put("voiceLufs", round2(voice.integratedLufs()));
        measured.put("voiceTruePeakDb", round2(voice.truePeakDb()));
        measured.put("voiceGainDb", round2(attempt.voiceGain()));
        measured.put("finalLufs", round2(attempt.measured().integratedLufs()));
        measured.put("finalTruePeakDb", round2(attempt.measured().truePeakDb()));
        measured.put("targetLufs", AudioLoudness.TARGET_LUFS);
        measured.put("toleranceLufs", AudioLoudness.TOLERANCE_LUFS);
        measured.put("truePeakLimitDb", AudioLoudness.MAX_TRUE_PEAK);
        measured.put("bgmDropped", bgmDropped);
        measured.put("sfxMixed", withSfx);
        measured.put("mixAttempts", attempt.attempts());
        // 选曲留痕：一首配乐凭什么被选中，事后要能逐条复核
        if (pick != null) {
            measured.put("bgmKey", pick.track() == null ? null : pick.track().key());
            measured.put("bgmReason", pick.reason());
            measured.putAll(pick.measured());
        }
        if (bgm != null && !bgmDropped && bgmMeasured != null) {
            measured.put("bgmLufs", round2(bgmMeasured.integratedLufs()));
            measured.put("bgmGainDb", round2(bgmGain));
            measured.put("bgmOffsetLufs", AudioLoudness.BGM_OFFSET_LUFS);
        }
        String reason = bgmDropped
            ? "配乐导致响度超标，去掉配乐重混后达标；配乐是加分项，不为它卡住出片"
            : "旁白与配乐按响度口径对齐，成片整体响度与真峰值均在交付范围内";
        return new ProductionGate("audio_mix", FINAL_FILE + ":loudness", reason, measured);
    }

    static double round2(double value) {
        return Math.round(value * 100) / 100d;
    }

    static String flat(String text) {
        return text == null ? "" : text.replaceAll("[/\\\\]", "-").replaceAll("\\s+", " ").trim();
    }

    static String safeTail(String text) {
        String flat = flat(text);
        return flat.length() > 900 ? flat.substring(flat.length() - 900) : flat;
    }

    static long size(Path file) {
        try {
            return Files.isRegularFile(file) ? Files.size(file) : -1;
        } catch (IOException e) {
            return -1;
        }
    }

    private static void write(Path file, String content) {
        try {
            Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }


    void speak(ProductionRunVo run, Path work, JsonNode script, String voiceKey) {
        if (voiceKey.isBlank()) {
            throw new HeronBusinessException(503, "news_assets_unconfigured", "没有锁定配音音色");
        }
        write(work.resolve("narration.txt"), String.join("\n", NewsNarrationTiming.spoken(script)));
        List<String> args = new ArrayList<>(List.of("-m", "edge_tts", "-f", "narration.txt", "-v", voiceKey,
            "--no-progress",
            "--write-media", COMPOSITION_DIR + "/" + VOICE_FILE,
            "--write-subtitles", COMPOSITION_DIR + "/" + SUBTITLES_FILE));
        String rate = properties.getVoiceRate();
        if (rate != null && !rate.isBlank()) {
            args.add(2, "--rate=" + rate);
        }
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("python", args, work, VOICE_TIMEOUT));
        if (result.exitCode() != 0) {
            throw new HeronBusinessException(503, "news_audio_failed", "配音失败：" + safeTail(result.stderr()));
        }
    }




}
