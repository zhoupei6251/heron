package org.dromara.heron.domain.creative;

import org.dromara.heron.domain.HeronBusinessException;

import java.util.ArrayList;
import java.util.List;

/**
 * 讲解模式的实测音轨：逐句配音的真实时长加句后停顿，平铺成首尾相接的句窗。
 *
 * <p>分镜只能把镜头起点放在句起点上，字幕直接取句子原文；时刻均为成片坐标系内的整数毫秒。
 * 句窗来自逐句实测，不从整段配音的字幕 cue 按字数比例猜。
 *
 * @param voiceKey 配音音色
 * @param rate     语速参数（edge-tts 形如 +12%），空表示服务端默认
 * @param file     音轨文件名（composition 目录下）
 * @param totalMs  最后一句连同句后停顿的结束时刻
 * @param lines    逐句窗口，按时间升序且首尾相接
 */
public record VoiceTrack(String voiceKey, String rate, String file, int totalMs, List<Line> lines) {

    /** 末句之后留给回扣画面与配乐收尾的时间。 */
    public static final int TAIL_MS = 1500;
    /** 句后停顿缺省值：不写停顿也要换气。 */
    public static final int DEFAULT_PAUSE_MS = 150;
    /** 镜头起点与句起点的容差：一帧（30fps）。 */
    public static final int LINE_TOLERANCE_MS = 34;
    /** 拼接后整轨实测与逐句累加允许的最大偏差。 */
    public static final int MAX_DRIFT_MS = 200;

    /**
     * 一句的窗口。
     *
     * @param beatRef  这句属于哪个叙事拍，分镜据此推导 storyBeatRefs
     * @param factRefs 这句依据的事实，分镜据此推导 evidenceRefs
     * @param startMs     开口时刻
     * @param speechEndMs 语音结束时刻，字幕在这里消失
     * @param endMs       句后停顿结束时刻，等于下一句的 startMs
     */
    public record Line(String id, String text, String beatRef, List<String> factRefs,
                       int startMs, int speechEndMs, int endMs) {
        public Line {
            factRefs = factRefs == null ? List.of() : List.copyOf(factRefs);
        }
    }

    public VoiceTrack {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    /** 成片时长：语音结束后留 {@link #TAIL_MS}。 */
    public int durationMs() {
        return totalMs + TAIL_MS;
    }

    /** 该时刻是否落在某一句的起点（一帧容差内）。 */
    public boolean startsLine(int timeMs) {
        return lines.stream().anyMatch(line -> Math.abs(line.startMs() - timeMs) <= LINE_TOLERANCE_MS);
    }

    /** 句后停顿：未写取缺省值。 */
    public static int pauseOf(VoiceLine line) {
        return line.pauseAfterMs() == null ? DEFAULT_PAUSE_MS : line.pauseAfterMs();
    }

    /**
     * 按逐句实测时长与句后停顿平铺句窗；纯计算，不碰文件。
     *
     * @param speechMs 与讲解稿逐句对应的实测语音时长（毫秒，必须为正）
     */
    public static VoiceTrack layout(String voiceKey, String rate, String file, List<VoiceLine> script,
                                    List<Integer> speechMs) {
        if (script == null || script.isEmpty() || speechMs == null || speechMs.size() != script.size()) {
            throw new HeronBusinessException(409, "voice_track_invalid", "逐句配音数量与讲解稿句数不一致");
        }
        List<Line> lines = new ArrayList<>();
        int at = 0;
        for (int i = 0; i < script.size(); i++) {
            VoiceLine line = script.get(i);
            Integer speech = speechMs.get(i);
            if (speech == null || speech <= 0) {
                throw new HeronBusinessException(409, "voice_track_invalid",
                    "讲解稿 " + line.id() + " 的配音实测时长为空或非正");
            }
            int speechEnd = at + speech;
            int end = speechEnd + pauseOf(line);
            lines.add(new Line(line.id(), line.text().strip(), line.beatRef(), line.factRefs(), at, speechEnd, end));
            at = end;
        }
        return new VoiceTrack(voiceKey, rate, file, at, lines);
    }
}
