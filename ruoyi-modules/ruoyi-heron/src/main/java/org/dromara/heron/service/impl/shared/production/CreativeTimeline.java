package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.service.contract.NewsNarrationTiming.Span;
import org.dromara.heron.service.impl.knowledge.KnowledgePack;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.dromara.heron.domain.CreativeContracts.*;

/** 将已校验的创意时间轴接到现有字幕、混音与成片画布。 */
final class CreativeTimeline {

    private CreativeTimeline() { }

    static KnowledgeBrief knowledge(JsonNode script, JsonNode frozen, JsonNode dataset, KnowledgePack pack) {
        String title = script.path("title").asString("");
        List<Evidence> evidence = new ArrayList<>();
        List<Fact> facts = new ArrayList<>();
        if (pack != null) {
            for (var entry : pack.require(NewsProductionPipeline.selecteds(frozen))) {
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
        StringBuilder result = new StringBuilder("WEBVTT\n");
        for (ShotPlan shot : board.shots()) {
            result.append('\n').append(NewsCompositionStage.vttTime(shot.startMs() / 1000.0)).append(" --> ")
                .append(NewsCompositionStage.vttTime(shot.endMs() / 1000.0)).append('\n').append(shot.caption()).append('\n');
        }
        return result.toString();
    }

    static String html(List<ShotPlan> shots, int durationMs) {
        StringBuilder clips = new StringBuilder();
        for (ShotPlan shot : shots) {
            if (!shot.shotId().matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}")) {
                throw new HeronBusinessException(409, "creative_contract_invalid", "不安全的镜头标识");
            }
            if (shot.startMs() >= durationMs) {
                break;
            }
            clips.append("""
                <video id="clip-%s" class="clip" src="shots/%s.mp4" data-start="%s" data-duration="%s" data-track-index="1" muted></video>
                """.formatted(shot.shotId(), shot.shotId(), sec(shot.startMs()), sec(Math.min(shot.endMs(), durationMs) - shot.startMs())));
        }
        return """
            <!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><title>Heron</title>
            <link rel="stylesheet" href="tokens.css"><script src="vendor/gsap.min.js"></script>
            <style>html,body{margin:0} #root{position:relative;width:100%%;height:100%%;overflow:hidden;background:var(--bg)}
            video{position:absolute;inset:0;width:100%%;height:100%%;object-fit:cover}
            #aigc-badge{position:absolute;z-index:10;top:64px;right:84px;padding:8px 14px;background:#171719;color:#fff;font:27px sans-serif}</style>
            </head><body><main id="root" data-composition-id="heron-creative" data-width="1080" data-height="1920" data-duration="%s">
            %s
            <div id="aigc-badge">内容由 AI 生成</div>
            <audio id="silent-bus" class="clip" src="narration.mp3" data-start="0" data-duration="%s" data-track-index="2"></audio>
            </main><script>window.__timelines=window.__timelines||{};window.__timelines['heron-creative']=gsap.timeline({paused:true});</script>
            </body></html>
            """.formatted(sec(durationMs), clips, sec(durationMs));
    }

    private static String sec(int milliseconds) {
        return String.format(Locale.ROOT, "%.3f", milliseconds / 1000.0);
    }
}
