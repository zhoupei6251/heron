package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.service.impl.shared.support.ProductionProcessService;
import org.dromara.heron.domain.CreativeContracts.Storyboard;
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
@lombok.extern.slf4j.Slf4j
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
        SoundCue.Plan plan = SoundCue.plan(scenes, narration, script, soundDirectory());
        return SoundCueMixer.render(processes, run, work, plan, narration, timeline.getLast().endMs());
    }

    private Path soundDirectory() {
        Path root = properties.getNewsTemplate();
        return root == null ? Path.of("data/audio/sfx").toAbsolutePath() : root.toAbsolutePath().normalize().getParent()
            .resolve("audio").resolve("sfx");
    }

    List<String> creativeSoundAssets() {
        return java.util.Arrays.stream(SoundCue.Type.values()).filter(type -> Files.isRegularFile(soundDirectory().resolve(type.assetName())))
            .map(SoundCue.Type::assetName).toList();
    }

    /** 音效落点已由导演归一为绝对毫秒：绑动作/拍点的在冻结前解析，混音只读时刻。 */
    SoundCueMixer.Result renderCreativeSound(ProductionRunVo run, Path work, Storyboard board) {
        List<SoundCue.Cue> cues = new ArrayList<>();
        for (var shot : board.shots()) {
            for (var cue : shot.soundCues()) {
                var type = java.util.Arrays.stream(SoundCue.Type.values()).filter(item -> item.assetName().equals(cue.assetRef()))
                    .findFirst().orElseThrow(() -> new HeronBusinessException(409, "creative_sound_invalid", "未知音效：" + cue.assetRef()));
                int at = cue.timeMs() == null ? shot.startMs() : cue.timeMs();
                cues.add(new SoundCue.Cue("sfx" + cues.size(), type, shot.shotId(), at, soundDirectory().resolve(type.assetName())));
            }
        }
        var result = SoundCueMixer.render(processes, run, work, new SoundCue.Plan(cues, List.of()), List.of(), board.shots().getLast().endMs());
        if (result.checks().stream().anyMatch(check -> !"PASS".equals(check.status()))) {
            throw new HeronBusinessException(409, "creative_sound_invalid", "创意时间轴指定的音效未全部渲染");
        }
        return result;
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

    private record MixAttempt(boolean ok, double voiceGain, double bgmGain, AudioLoudness.Measurement measured, int attempts) { }

    record AudioMix(Path finalFile, ProductionGate gate) { }

    AudioMix mixAndTag(ProductionRunVo run, Path work, NewsNarrationTiming.Span closing, Path sfxBed,
                       SubtitleBurn.Prepared subtitles, BgmCatalog.Pick pick, boolean musicMain) {
        // 无旁白时静音轨只用于时长对齐，不能拿 -Inf LUFS 归一化它。
        AudioLoudness.Measurement voice = musicMain ? null : AudioLoudness.measureFile(processes, run, work, RAW_FILE);
        double voiceGain = voice == null ? 0 : AudioLoudness.voiceGain(voice);
        Path bgm = pick.file();
        if (musicMain && bgm == null) {
            throw new HeronBusinessException(409, "creative_music_missing", "无旁白模式必须保留分镜采用的配乐");
        }
        String envelope = bgmEnvelope(closing);
        AudioLoudness.Measurement bgmMeasured = null;
        double bgmGain = 0;
        if (bgm != null) {
            // 配乐连包络一起测：正文与片尾音量不同，只测原始曲目会算错增益
            bgmMeasured = AudioLoudness.measureBgm(processes, run, work, bgm, envelope);
            bgmGain = musicMain ? AudioLoudness.voiceGain(bgmMeasured) : AudioLoudness.bgmGain(bgmMeasured);
        }
        MixAttempt attempt = mixAndMeasure(run, work, RAW_FILE, FINAL_FILE, bgm, envelope, voiceGain, bgmGain, sfxBed, subtitles, musicMain);
        if (!attempt.ok()) {
            // 手动增益在限幅器见顶后不再改变输出；一次 loudnorm 重编码按真值把音轨推到目标。
            attempt = normalizeLoudness(run, work, FINAL_FILE, attempt);
        }
        boolean bgmDropped = false;
        if (!musicMain && !attempt.ok() && bgm != null) {
            // 传统口播稿可回退无配乐；创意模式的配乐不是可丢弃的装饰。
            attempt = mixAndMeasure(run, work, RAW_FILE, FINAL_FILE, null, envelope, voiceGain, 0, sfxBed, subtitles, false);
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
            audioMixGate(voice, attempt, bgm, bgmMeasured, bgmDropped, sfxBed != null, pick));
    }

    /** 开头用同一首已冻结配乐、同一音效床和字幕烧录规则，不让试片与最终表达脱节。 */
    Path mixOpening(ProductionRunVo run, Path work, int durationMs, Path bgm, Path sfxBed,
                    SubtitleBurn.Prepared subtitles) {
        String output = "opening.mp4";
        String envelope = bgmEnvelope(new NewsNarrationTiming.Span("closing-slot", Math.max(0, durationMs - 1200), durationMs, false));
        double gain = AudioLoudness.voiceGain(AudioLoudness.measureBgm(processes, run, work, bgm, envelope));
        var attempt = mixAndMeasure(run, work, "opening-raw.mp4", output, bgm, envelope, 0, gain, sfxBed, subtitles, true);
        if (!attempt.ok()) {
            attempt = normalizeLoudness(run, work, output, attempt);
        }
        if (!attempt.ok()) {
            throw new HeronBusinessException(409, "creative_opening_audio", "开头试听版响度或真峰值未达标");
        }
        return work.resolve(output);
    }

    private MixAttempt mixAndMeasure(ProductionRunVo run, Path work, String input, String output, Path bgm, String envelope,
                                      double voiceGain, double bgmGain, Path sfxBed,
                                      SubtitleBurn.Prepared subtitles, boolean musicMain) {
        for (int attempt = 1; ; attempt++) {
            mixTo(run, work, input, output, bgm, envelope, voiceGain, bgmGain, sfxBed, subtitles);
            var measured = AudioLoudness.measureFile(processes, run, work, output);
            double residual = AudioLoudness.TARGET_LUFS - measured.integratedLufs();
            // LUFS 已进容差但真峰值超顶时，也要为峰值单独让一点增益；只按 LUFS 判断会卡在 -0.06 dB 这种边界。
            double peakExcess = measured.truePeakDb() - AudioLoudness.MAX_TRUE_PEAK;
            // 响度偏低同时峰值见顶：限幅器把增益吃掉了。此时只降增益永远补不回响度，
            // 要给限幅器更多余量（放宽阈值）再提增益，否则会一直卡在容差外。
            boolean limiterBound = peakExcess > -0.15 && residual > 0.05;
            if (!measured.deliveryOk() && attempt < MIX_ATTEMPTS && (peakExcess > 0 || limiterBound)) {
                if (peakExcess > 0) {
                    double trim = Math.min(0.5, peakExcess + 0.05);
                    if (musicMain) {
                        bgmGain -= trim;
                    } else {
                        voiceGain -= trim;
                    }
                } else {
                    // 峰值贴顶但响度不足：增益反向上调，限幅器靠真实峰值重建吸收。
                    double lift = Math.min(0.6, residual);
                    if (musicMain) {
                        bgmGain += lift;
                    } else {
                        voiceGain += lift;
                    }
                }
                continue;
            }
            if (measured.deliveryOk() || attempt == MIX_ATTEMPTS || !Double.isFinite(residual) || Math.abs(residual) < 0.2) {
                return new MixAttempt(measured.deliveryOk(), voiceGain, bgmGain, measured, attempt);
            }
            if (musicMain) {
                bgmGain += residual;
            } else {
                voiceGain += residual;
            }
        }
    }

    /**
     * 兜底归一：只重编码音轨，视频流原样拷贝（字幕与画质不受影响）。
     *
     * <p>为什么需要它：混音链里的限幅器把峰值压在真峰值上限之下，增益调高只会让限幅器压得更狠，
     * 输出电平饱和，手动增益永远补不回响度。loudnorm 按实测值重新归一，才能落到目标区间。
     */
    private MixAttempt normalizeLoudness(ProductionRunVo run, Path work, String output, MixAttempt fallback) {
        Path source = work.resolve(output);
        Path target = work.resolve(output.replace(".mp4", "-loudnorm.mp4"));
        // loudnorm 的 TP 是编码前的：这个素材在 160k AAC 后真峰值抬了约 1.5 dB，
        // 实测 -2.8 出去仍是 -1.46，留 1.7 dB 余量才稳定落在 -1.5 以下。
        String filter = "loudnorm=I=" + fmt(AudioLoudness.TARGET_LUFS) + ":TP=" + fmt(AudioLoudness.MAX_TRUE_PEAK - 1.7)
            + ":LRA=11";
        var result = processes.run(run, new ProductionProcessBo("ffmpeg", List.of("-y", "-loglevel", "error",
            "-i", output, "-map", "0:v:0", "-map", "0:a:0", "-c:v", "copy", "-af", filter,
            "-c:a", "aac", "-b:a", "160k",
            // AIGC 声明在容器标签里；重编码音轨时丢了它，发布闸会直接拒绝。
            "-movflags", "+use_metadata_tags", "-metadata", AIGC_TAG + "=" + AIGC_STATEMENT,
            target.getFileName().toString()), work,
            java.time.Duration.ofSeconds(600)));
        if (result.exitCode() != 0 || !java.nio.file.Files.isRegularFile(target)) {
            log.warn("响度归一未完成，保留混音结果：{}", output);
            return fallback;
        }
        AudioLoudness.Measurement measured;
        try {
            measured = AudioLoudness.measureFile(processes, run, work, target.getFileName().toString());
        } catch (RuntimeException e) {
            log.warn("响度归一的成品无法测量，保留混音结果：{}", e.toString());
            return fallback;
        }
        if (!measured.deliveryOk()) {
            log.warn("响度归一后仍未达标：{} LUFS / {} dBTP", fmt(measured.integratedLufs()), fmt(measured.truePeakDb()));
            return fallback;
        }
        try {
            java.nio.file.Files.move(target, source, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (java.io.IOException e) {
            log.warn("响度归一成品无法替换正式音轨：{}", e.toString());
            return fallback;
        }
        log.info("响度归一通过：{} LUFS / {} dBTP", fmt(measured.integratedLufs()), fmt(measured.truePeakDb()));
        return new MixAttempt(true, fallback.voiceGain(), fallback.bgmGain(), measured, fallback.attempts() + 1);
    }

    public void mixTo(ProductionRunVo run, Path work, Path bgm, String envelope,
               double voiceGain, double bgmGain, Path sfxBed) {
        mixTo(run, work, bgm, envelope, voiceGain, bgmGain, sfxBed, null);
    }

    public void mixTo(ProductionRunVo run, Path work, Path bgm, String envelope,
               double voiceGain, double bgmGain, Path sfxBed, SubtitleBurn.Prepared subtitles) {
        mixTo(run, work, RAW_FILE, FINAL_FILE, bgm, envelope, voiceGain, bgmGain, sfxBed, subtitles);
    }

    private void mixTo(ProductionRunVo run, Path work, String input, String output, Path bgm, String envelope,
                       double voiceGain, double bgmGain, Path sfxBed, SubtitleBurn.Prepared subtitles) {
        List<String> command = new ArrayList<>();
        command.addAll(List.of("-y", "-loglevel", "error", "-i", input));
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
            "-metadata", AIGC_TAG + "=" + AIGC_STATEMENT, output));
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("ffmpeg", command,
            work, PACKAGE_TIMEOUT));
        if (result.exitCode() != 0 || size(work.resolve(output)) <= 0) {
            // 混音失败不静默降级成无 BGM：退回去等于掩盖一次真实的编码失败
            if (subtitles != null) {
                throw new HeronBusinessException(503, "news_subtitles_burn_failed",
                    "字幕烧录或 AIGC 元数据写入失败：" + safeTail(result.stderr()));
            }
            throw new HeronBusinessException(503, "news_aigc_metadata_failed", "写入 AIGC 元数据失败");
        }
    }

    private static ProductionGate audioMixGate(AudioLoudness.Measurement voice, MixAttempt attempt, Path bgm,
                                     AudioLoudness.Measurement bgmMeasured, boolean bgmDropped, boolean withSfx,
                                     BgmCatalog.Pick pick) {
        Map<String, Object> measured = new TreeMap<>();
        measured.put("voiceEnabled", voice != null);
        if (voice != null) {
            measured.put("voiceLufs", round2(voice.integratedLufs()));
            measured.put("voiceTruePeakDb", round2(voice.truePeakDb()));
        }
        measured.put("voiceGainDb", round2(attempt.voiceGain()));
        measured.put("finalLufs", round2(attempt.measured().integratedLufs()));
        measured.put("finalTruePeakDb", round2(attempt.measured().truePeakDb()));
        measured.put("targetLufs", AudioLoudness.TARGET_LUFS);
        measured.put("toleranceLufs", AudioLoudness.TOLERANCE_LUFS);
        measured.put("truePeakLimitDb", AudioLoudness.MAX_TRUE_PEAK);
        measured.put("bgmDropped", bgmDropped);
        measured.put("sfxMixed", withSfx);
        measured.put("mixAttempts", attempt.attempts());
        if (pick != null) {
            pick.measured().forEach((key, value) -> {
                if (value instanceof Number || value instanceof Boolean) {
                    measured.put(key, value);
                }
            });
        }
        if (bgm != null && !bgmDropped && bgmMeasured != null) {
            measured.put("bgmLufs", round2(bgmMeasured.integratedLufs()));
            measured.put("bgmGainDb", round2(attempt.bgmGain()));
            measured.put("bgmOffsetLufs", voice == null ? 0 : AudioLoudness.BGM_OFFSET_LUFS);
        }
        String reason = bgmDropped
            ? "配乐导致响度超标，去掉配乐重混后达标；配乐是加分项，不为它卡住出片"
            : "成片整体响度与真峰值均在交付范围内";
        if (pick != null) {
            reason += "；选曲：" + flat((pick.track() == null ? "" : pick.track().key() + "。") + pick.reason());
        }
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


    /** 创意线的旁白例外：只合成音轨，不覆盖分镜字幕（字幕以分镜时间轴为准）。 */
    void speakLines(ProductionRunVo run, Path work, List<String> lines, String voiceKey) {
        if (voiceKey == null || voiceKey.isBlank()) {
            throw new HeronBusinessException(503, "news_assets_unconfigured", "没有锁定配音音色");
        }
        write(work.resolve("narration.txt"), String.join("\n", lines));
        List<String> args = new ArrayList<>(List.of("-m", "edge_tts", "-f", "narration.txt", "-v", voiceKey,
            "--no-progress", "--write-media", COMPOSITION_DIR + "/" + VOICE_FILE));
        String rate = properties.getVoiceRate();
        if (rate != null && !rate.isBlank()) {
            args.add(2, "--rate=" + rate);
        }
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("python", args, work, VOICE_TIMEOUT));
        if (result.exitCode() != 0) {
            throw new HeronBusinessException(503, "news_audio_failed", "配音失败：" + safeTail(result.stderr()));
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
