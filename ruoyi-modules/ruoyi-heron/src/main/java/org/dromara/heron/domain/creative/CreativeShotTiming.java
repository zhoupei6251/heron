package org.dromara.heron.domain.creative;

import java.util.ArrayList;
import java.util.List;

/** 按镜头时长计算字幕预算并修复短镜头的时间轴。 */
final class CreativeShotTiming {

    /** 字幕阅读口径：0.6 秒入场 + 每秒 6 字；导演提示词与镜头任务卡共用同一套数。 */
    static final int CAPTION_LEAD_MS = 600;
    static final double CAPTION_CHARS_PER_SECOND = 6;

    private CreativeShotTiming() { }

    /**
     * 把字幕截到镜头读得完的长度：优先在标点处断开，没有标点才硬截。
     *
     * <p>模型经常把长句塞进短镜头，重试一次仍犯同样的错，整片就此失败——一句字幕超长不该毁掉整条产线。
     * 读速低于四字的镜头属于时间轴本身不合理，原样交回硬校验，不在这里掩盖。
     *
     * @param caption    原始字幕
     * @param durationMs 镜头时长
     * @return 截短后的字幕；预算不足或本来就够短时原样返回
     */
    static String readableCaption(String caption, int durationMs) {
        if (caption == null) {
            return null;
        }
        int budget = (int) Math.floor((durationMs - CAPTION_LEAD_MS) * CAPTION_CHARS_PER_SECOND / 1000.0);
        // 与 validate 的 ceil 对齐：floor 预算在边界上会多算 1 字，按 ceil 读速就差 1ms 被判超。
        while (budget >= 4
            && CAPTION_LEAD_MS + (int) Math.ceil(budget * 1000.0 / CAPTION_CHARS_PER_SECOND) > durationMs) {
            budget--;
        }
        if (budget < 4 || caption.length() <= budget) {
            return caption;
        }
        // 只在前 budget 个字符里找标点：cut+1 必须 ≤ budget，否则截完仍超读预算（重跑 13 的 19 字差 5ms 即此）。
        int cut = -1;
        for (int i = 0; i < Math.min(budget, caption.length()); i++) {
            if ("，。、；：！？,;:!?".indexOf(caption.charAt(i)) >= 0) {
                cut = i;
            }
        }
        return caption.substring(0, cut >= 3 ? cut + 1 : budget).strip();
    }

    /**
     * 镜头装不下字幕时把字幕截到该镜头时长读得完的字数。
     *
     * <p>与 {@link #readableCaption} 的差别：那个是「字幕相对镜头偏长」时的标点截短（预算 ≥4 字才截），
     * 这个是「镜头偏短」时压到预算下限也要装进镜头；时长不足 1000ms 的镜头由调用方合并，不靠截字幕解决。
     *
     * @param caption    原字幕
     * @param durationMs 镜头时长
     * @return 装得下镜头时长的字幕；镜头 ≥1000ms 时返回原句交由正常预算截短
     */
    static String fitCaptionToShot(String caption, int durationMs) {
        if (caption == null || durationMs >= 1000) {
            return caption;
        }
        int budget = Math.max(2, (int) Math.floor((durationMs - CAPTION_LEAD_MS) * CAPTION_CHARS_PER_SECOND / 1000.0));
        if (caption.length() <= budget) {
            return caption;
        }
        return caption.substring(0, budget).strip();
    }

    /**
     * 把不足 1000ms 的镜头并进邻居：非首镜并入前一镜（延伸其 endMs），首镜并入后一镜（提前其 startMs）。
     * 时间轴保持连续；被并入镜的内容以保留镜为准——短镜多为误切片段，留着反而拖垮字幕预算。
     *
     * @param shots 已按时间排序、首镜 startMs=0 的镜头序列
     * @return 不含过短镜头的序列；输入为空时原样返回
     */
    static List<ShotPlan> mergeShortShots(List<ShotPlan> shots) {
        if (shots == null || shots.isEmpty()) {
            return shots;
        }
        var merged = new ArrayList<ShotPlan>();
        for (ShotPlan shot : shots) {
            if (shot.endMs() - shot.startMs() >= 1000) {
                absorbPlaceholder(merged, shot);
                continue;
            }
            if (merged.isEmpty()) {
                // 过短首镜没有前镜可并：先占位保留 startMs=0，下一个镜把它吃掉（提前 startMs）。
                merged.add(shot);
                continue;
            }
            ShotPlan previous = merged.getLast();
            if (previous.endMs() - previous.startMs() < 1000) {
                absorbPlaceholder(merged, shot);
            } else if (previous.endMs() == shot.startMs()) {
                merged.set(merged.size() - 1, new ShotPlan(previous.shotId(), previous.startMs(), shot.endMs(),
                    previous.narrativePurpose(), previous.evidenceRefs(), previous.storyBeatRefs(), previous.caption(),
                    previous.composition(), previous.actions(), previous.cameraMove(), previous.transitionOut(),
                    previous.soundCues(), previous.recipeRefs(), previous.assetRefs(), previous.world(),
                    previous.scene(), previous.motifRefs(), previous.visualMethod(), previous.visualSpec()));
            }
            // 过短镜不在接缝上：丢弃该镜，末尾 rechainTimeline 接齐时间轴。
        }
        // 时间轴断裂是机械问题：模型给的间隙也在这里接齐（间隙并进前镜、切点保持原 startMs），
        // 别把「补 500ms 空档」交给分镜重排——重试常修好一处又冒一处。
        return rechainTimeline(List.copyOf(merged));
    }

    /**
     * 吞掉过短镜或间隙碎片后接齐时间轴：镜头之间的间隙并进前镜（延伸其 endMs），后续镜头保持原时间——
     * 总时长不变，末镜 endMs 仍能对齐全片 duration。首镜若不从 0 开始则前移到 0。
     */
    private static List<ShotPlan> rechainTimeline(List<ShotPlan> shots) {
        if (shots == null || shots.isEmpty()) {
            return shots;
        }
        var rechained = new ArrayList<ShotPlan>();
        for (ShotPlan shot : shots) {
            int duration = shot.endMs() - shot.startMs();
            if (duration <= 0) {
                continue;
            }
            if (rechained.isEmpty()) {
                rechained.add(startAtZero(shot));
                continue;
            }
            ShotPlan previous = rechained.getLast();
            if (shot.startMs() > previous.endMs()) {
                rechained.set(rechained.size() - 1, extendEnd(previous, shot.startMs()));
            }
            rechained.add(shot);
        }
        return List.copyOf(rechained);
    }

    private static ShotPlan startAtZero(ShotPlan shot) {
        if (shot.startMs() == 0) {
            return shot;
        }
        return new ShotPlan(shot.shotId(), 0, shot.endMs() - shot.startMs(), shot.narrativePurpose(),
            shot.evidenceRefs(), shot.storyBeatRefs(), shot.caption(), shot.composition(), shot.actions(),
            shot.cameraMove(), shot.transitionOut(), shot.soundCues(), shot.recipeRefs(), shot.assetRefs(),
            shot.world(), shot.scene(), shot.motifRefs(), shot.visualMethod(), shot.visualSpec());
    }

    private static ShotPlan extendEnd(ShotPlan shot, int endMs) {
        return new ShotPlan(shot.shotId(), shot.startMs(), endMs, shot.narrativePurpose(),
            shot.evidenceRefs(), shot.storyBeatRefs(), shot.caption(), shot.composition(), shot.actions(),
            shot.cameraMove(), shot.transitionOut(), shot.soundCues(), shot.recipeRefs(), shot.assetRefs(),
            shot.world(), shot.scene(), shot.motifRefs(), shot.visualMethod(), shot.visualSpec());
    }

    /**
     * 吸收占位的过短首镜：本镜 startMs 提前到占位镜的 startMs（保住时间轴从 0 开始），其余字段用本镜的。
     * 末尾无占位时什么也不做。
     */
    private static boolean absorbPlaceholder(ArrayList<ShotPlan> merged, ShotPlan shot) {
        if (merged.isEmpty()) {
            merged.add(shot);
            return false;
        }
        ShotPlan previous = merged.getLast();
        if (previous.endMs() - previous.startMs() >= 1000) {
            merged.add(shot);
            return false;
        }
        merged.set(merged.size() - 1, new ShotPlan(shot.shotId(), previous.startMs(), shot.endMs(),
            shot.narrativePurpose(), shot.evidenceRefs(), shot.storyBeatRefs(), shot.caption(),
            shot.composition(), shot.actions(), shot.cameraMove(), shot.transitionOut(), shot.soundCues(),
            shot.recipeRefs(), shot.assetRefs(), shot.world(), shot.scene(), shot.motifRefs(),
            shot.visualMethod(), shot.visualSpec()));
        return true;
    }
}
