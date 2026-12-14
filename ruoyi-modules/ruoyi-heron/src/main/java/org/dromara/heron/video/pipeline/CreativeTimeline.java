package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.creative.*;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.video.media.VideoNarrationTiming.Span;
import org.dromara.heron.video.evidence.knowledge.KnowledgePack;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 将已校验的创意时间轴接到现有字幕、混音与成片画布。 */
final class CreativeTimeline {

    private CreativeTimeline() { }

    static KnowledgeBrief knowledge(JsonNode script, JsonNode frozen, JsonNode dataset, KnowledgePack pack) {
        String title = script.path("title").asString("");
        List<Evidence> evidence = new ArrayList<>();
        List<Fact> facts = new ArrayList<>();
        if (pack != null) {
            for (var entry : pack.require(VideoProductionPipeline.selecteds(frozen))) {
                String id = "e" + (evidence.size() + 1);
                evidence.add(new Evidence(id, pack.originUrl() + "@" + pack.pinnedCommit() + "#" + entry.entryId(),
                    entry.sourceText().isBlank() ? entry.plain() : entry.sourceText()));
                facts.add(new Fact("f" + (facts.size() + 1), entry.plain(), List.of(id)));
            }
        } else if (dataset != null && !dataset.path("facts").isEmpty()) {
            evidence.add(new Evidence("e1", "dataset/1:" + dataset.path("source_key").asString("") + "#facts", dataset.path("facts").toString()));
        } else {
            for (JsonNode item : frozen.path("evidence").path("items")) {
                String quote = item.path("summary").asString("");
                String url = item.path("sourceUrl").asString("");
                String fingerprint = item.path("contentSha256").asString("");
                if (url.isBlank() && item.path("manual").asBoolean(false) && fingerprint.matches("[0-9a-f]{64}")) {
                    url = "manual:" + fingerprint;
                }
                if (!quote.isBlank() && !url.isBlank()) {
                    evidence.add(new Evidence("e" + (evidence.size() + 1), url, quote));
                }
            }
        }
        if (pack == null) {
            for (JsonNode scene : script.path("scenes")) {
                String statement = scene.path("lead").asString("") + "。" + scene.path("body").asString("");
                facts.add(new Fact("f" + (facts.size() + 1), statement, evidence.stream().map(Evidence::id).toList()));
            }
        }
        return new KnowledgeBrief(title, title, script.path("closing").asString(title), facts, evidence, List.of());
    }

    static List<Span> spans(Storyboard board) {
        var shots = board.shots();
        return java.util.stream.IntStream.range(0, shots.size()).mapToObj(i -> {
            ShotPlan shot = shots.get(i);
            return new Span(i == shots.size() - 1 ? "closing-slot" : shot.shotId(), shot.startMs(), shot.endMs(), false);
        }).toList();
    }

    static String vtt(Storyboard board) {
        return vtt(board, null);
    }

    /**
     * 字幕轨：讲解模式按句出字，一条 cue 就是一句台词，语音结束即消失（句后停顿不留字幕）；
     * 无旁白时退回按镜出字。
     */
    static String vtt(Storyboard board, VoiceTrack voice) {
        StringBuilder result = new StringBuilder("WEBVTT\n");
        if (voice != null) {
            for (VoiceTrack.Line line : voice.lines()) {
                result.append('\n').append(VideoCompositionStage.vttTime(line.startMs() / 1000.0)).append(" --> ")
                    .append(VideoCompositionStage.vttTime(line.speechEndMs() / 1000.0)).append('\n')
                    .append(line.text()).append('\n');
            }
            return result.toString();
        }
        for (ShotPlan shot : board.shots()) {
            result.append('\n').append(VideoCompositionStage.vttTime(shot.startMs() / 1000.0)).append(" --> ")
                .append(VideoCompositionStage.vttTime(shot.endMs() / 1000.0)).append('\n').append(shot.caption()).append('\n');
        }
        return result.toString();
    }

    static String html(List<ShotPlan> shots, int durationMs) {
        StringBuilder clips = new StringBuilder();
        StringBuilder animation = new StringBuilder();
        for (int i = 0; i < shots.size(); i++) {
            ShotPlan shot = shots.get(i);
            if (!shot.shotId().matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}")) {
                throw new HeronBusinessException(409, "creative_contract_invalid", "不安全的镜头标识");
            }
            if (shot.startMs() >= durationMs) {
                break;
            }
            clips.append("""
                <video id="clip-%s" class="clip" src="shots/%s.mp4" data-start="%s" data-duration="%s" data-track-index="1" muted></video>
                """.formatted(shot.shotId(), shot.shotId(), sec(shot.startMs()), sec(Math.min(shot.endMs(), durationMs) - shot.startMs())));
            if (i + 1 < shots.size() && softTransition(shot)) {
                ShotPlan next = shots.get(i + 1);
                int half = Math.min(200, Math.min(shot.endMs() - shot.startMs(), next.endMs() - next.startMs()) / 4);
                if (half >= 67 && shot.endMs() + half <= durationMs) {
                    appendTransition(clips, animation, shot, half);
                }
            }
        }
        return """
            <!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><title>Heron</title>
            <link rel="stylesheet" href="tokens.css"><script src="vendor/gsap.min.js"></script>
            <style>html,body{margin:0} #root{position:relative;width:100%%;height:100%%;overflow:hidden;background:var(--bg)}
            video{position:absolute;inset:0;width:100%%;height:100%%;object-fit:cover}
            .transition{position:absolute;inset:0;z-index:5;pointer-events:none;opacity:0;background:#131822}
            #aigc-badge{position:absolute;z-index:10;top:64px;right:84px;padding:8px 14px;background:#171719;color:#fff;font:27px sans-serif}</style>
            </head><body><main id="root" data-composition-id="heron-creative" data-width="1080" data-height="1920" data-duration="%s">
            %s
            <div id="aigc-badge">内容由 AI 生成</div>
            <audio id="silent-bus" class="clip" src="narration.mp3" data-start="0" data-duration="%s" data-track-index="2"></audio>
            </main><script>window.__timelines=window.__timelines||{};
            var tl=gsap.timeline({paused:true});
            %s
            window.__timelines['heron-creative']=tl;</script></body></html>
            """.formatted(sec(durationMs), clips, sec(durationMs), animation);
    }

    /** FFmpeg 的场景突变检测只适用于硬切，软转场在既定边界用遮罩执行。 */
    static List<Long> hardCuts(List<ShotPlan> shots) {
        return java.util.stream.IntStream.range(1, shots.size())
            .filter(i -> !softTransition(shots.get(i - 1)))
            .mapToObj(i -> (long) shots.get(i).startMs()).toList();
    }

    /** 历史分镜使用自由文本。只有可执行的枚举值才走软转场。 */
    static boolean softTransition(ShotPlan shot) {
        return "wipe".equals(shot.transitionOut()) || "dip".equals(shot.transitionOut());
    }

    /** 用遮罩跨越原切点，保留音乐、字幕与视频片段各自的时间窗。 */
    private static void appendTransition(StringBuilder clips, StringBuilder animation, ShotPlan shot, int half) {
        String id = "transition-" + shot.shotId();
        clips.append("<div id=\"").append(id).append("\" class=\"transition\"></div>\n");
        String selector = "document.getElementById('" + id + "')";
        String start = sec(shot.endMs() - half);
        if ("wipe".equals(shot.transitionOut())) {
            animation.append("tl.fromTo(%s,{xPercent:-100,opacity:1},{xPercent:100,opacity:1,duration:%s,ease:'none',immediateRender:false},%s);%n"
                .formatted(selector, sec(half * 2), start));
        } else {
            animation.append("tl.to(%s,{opacity:1,duration:%s,ease:'sine.inOut'},%s);%n"
                .formatted(selector, sec(half), start));
            animation.append("tl.to(%s,{opacity:0,duration:%s,ease:'sine.inOut'},%s);%n"
                .formatted(selector, sec(half), sec(shot.endMs())));
        }
    }

    private static String sec(int milliseconds) {
        return String.format(Locale.ROOT, "%.3f", milliseconds / 1000.0);
    }
}
