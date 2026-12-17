package org.dromara.heron.video.pipeline;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.creative.Artifact;
import org.dromara.heron.domain.creative.Fact;
import org.dromara.heron.domain.creative.KnowledgeBrief;
import org.dromara.heron.domain.creative.OutputProfile;
import org.dromara.heron.domain.creative.ShotPlan;
import org.dromara.heron.domain.creative.VoiceScript;
import org.dromara.heron.domain.creative.VoiceTrack;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

import static org.dromara.heron.domain.creative.CreativeContracts.freeze;
import static org.dromara.heron.domain.creative.CreativeContracts.outputProfile;

/**
 * 讲解模式的前置声音：讲解稿 → 逐句实测配音 → 以实测时长重冻结叙事方案。
 *
 * <p>先有声音，再排画面：分镜拿到的是精确句窗，而不是按字数估的时长。实测时长越界时，
 * 按差值换算成「增删约 N 字」回灌讲解稿重写一次；仍越界就拒，原因写明实测值与区间。
 */
@Slf4j
final class CreativeVoiceover {

    /** 讲解稿因实测时长越界最多写几稿（含第一稿）。 */
    static final int DURATION_ATTEMPTS = 2;

    record Result(CreativeDirector.Direction direction, Artifact<VoiceScript> script, Artifact<VoiceTrack> track) { }

    private final CreativeDirector director;
    private final VideoAudioStage audio;
    private final ToDoubleFunction<Path> probeSeconds;

    CreativeVoiceover(CreativeDirector director, VideoAudioStage audio, ToDoubleFunction<Path> probeSeconds) {
        this.director = director;
        this.audio = audio;
        this.probeSeconds = probeSeconds;
    }

    Result prepare(ProductionRunVo run, Path work, CreativeDirector.Direction direction, String voiceKey) {
        OutputProfile profile = outputProfile(direction.creative().body().outputProfileId());
        String feedback = null;
        for (int attempt = 1; ; attempt++) {
            Artifact<VoiceScript> script = director.voiceScript(run, direction, feedback);
            VoiceTrack track = audio.speakTrack(run, work, script.body(), voiceKey, probeSeconds);
            int duration = track.durationMs();
            if (duration >= profile.minDurationMs() && duration <= profile.maxDurationMs()) {
                Artifact<VoiceTrack> frozen = freeze("VoiceTrack", track, script.id(), List.of(script.id()));
                log.info("讲解音轨就绪 version={} lines={} durationMs={}", run.versionId(), track.lines().size(), duration);
                return new Result(director.retime(direction, frozen), script, frozen);
            }
            String reason = "实测成片 " + duration + "ms 超出 " + profile.profileId() + " 的 "
                + profile.minDurationMs() + "–" + profile.maxDurationMs() + "ms";
            if (attempt >= DURATION_ATTEMPTS) {
                throw new HeronBusinessException(409, "voice_track_duration", "讲解稿 " + reason);
            }
            feedback = durationFeedback(script.body(), duration, profile);
            log.warn("讲解稿时长越界，按差值重写一次 version={}：{}", run.versionId(), reason);
        }
    }

    /**
     * 把镜头贴到实测句窗，并改用声音里的真值。
     *
     * <p>切点、字幕、叙事拍与事实引用都不该由模型再抄一遍：让模型同时对齐毫秒、抄字幕和挂引用，
     * 它总会在其中一项上错位，这正是「画面和台词对不上」的根源。这里只保留模型真正该决定的东西——
     * 每镜画什么，其余从句子推导。
     *
     * @param shots     模型产出并已 sanitize 的镜头
     * @param voice     实测音轨
     * @param knowledge 冻结知识；覆盖句都没有事实引用时沿用前文，保证每拍有事实落点
     * @throws HeronBusinessException 镜头起点不是句起点时报出可用的句起点
     */
    static List<ShotPlan> align(List<ShotPlan> shots, VoiceTrack voice, KnowledgeBrief knowledge) {
        String validStarts = voice.lines().stream()
            .map(line -> line.id() + "@" + line.startMs() + "ms").collect(Collectors.joining("、"));
        List<String> carried = knowledge.facts().stream().map(Fact::id).limit(1).toList();
        List<ShotPlan> aligned = new ArrayList<>();
        for (ShotPlan shot : shots) {
            VoiceTrack.Line head = voice.lines().stream()
                .filter(line -> Math.abs(line.startMs() - shot.startMs()) <= VoiceTrack.LINE_TOLERANCE_MS)
                .findFirst()
                .orElseThrow(() -> new HeronBusinessException(409, "voice_cut_off_line",
                    "Storyboard." + shot.shotId() + ": 镜头起点 " + shot.startMs() + "ms 不在句起点上，可用起点：" + validStarts));
            List<VoiceTrack.Line> covered = voice.lines().stream()
                .filter(line -> line.startMs() >= head.startMs() && line.startMs() < shot.endMs())
                .toList();
            List<String> facts = covered.stream().flatMap(line -> line.factRefs().stream()).distinct().toList();
            if (facts.isEmpty()) {
                facts = carried;
                log.warn("镜头 {} 覆盖的句子都没有事实引用，沿用 {}", shot.shotId(), carried);
            } else {
                carried = facts;
            }
            List<String> beats = covered.stream().map(VoiceTrack.Line::beatRef).distinct().toList();
            aligned.add(new ShotPlan(shot.shotId(), head.startMs(), shot.endMs(), shot.narrativePurpose(), facts,
                beats, head.text(), shot.composition(), shot.actions(), shot.cameraMove(), shot.transitionOut(),
                shot.soundCues(), shot.recipeRefs(), shot.assetRefs(), shot.world(), shot.scene(), shot.motifRefs(),
                shot.visualMethod(), shot.visualSpec()));
        }
        return aligned;
    }

    /** 用上一稿的实测语速把时长差换算成字数差；目标取规格区间中点。 */
    static String durationFeedback(VoiceScript script, int durationMs, OutputProfile profile) {
        int chars = Math.max(1, script.totalChars());
        int target = (profile.minDurationMs() + profile.maxDurationMs()) / 2;
        double msPerChar = (double) Math.max(1, durationMs - VoiceTrack.TAIL_MS) / chars;
        int delta = (int) Math.round((target - durationMs) / msPerChar);
        return "上一稿实测成片 " + durationMs + "ms（" + chars + " 字），目标约 " + target + "ms；请"
            + (delta > 0 ? "增加" : "删减") + "约 " + Math.abs(delta) + " 字，保持钩子与结构不变";
    }
}
