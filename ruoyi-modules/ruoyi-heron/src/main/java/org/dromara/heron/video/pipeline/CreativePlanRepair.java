package org.dromara.heron.video.pipeline;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.creative.*;

import java.util.ArrayList;
import java.util.List;

import static org.dromara.heron.domain.creative.CreativeContracts.*;

/** 把模型产出的叙事/视觉/分镜修成契约可校验的形态：配色对比、字幕预算、动作与音效归一、事实继承。 */
@Slf4j
final class CreativePlanRepair {

    private CreativePlanRepair() { }

    /**
     * 强调色与底色对比不足时，把强调色往前景或反方向推到刚好达标。
     *
     * <p>这是“配色写法”问题不是创作意图：观众要的是能看见的强调，不是某个具体色号。
     * 自动修正比整片退回重画便宜得多，也避免同一次生成反复撞同一个配色。
     */
    static VisualBible readableWorlds(VisualBible visual) {
        var worlds = new java.util.ArrayList<World>();
        for (World world : visual.worlds()) {
            worlds.add(readable(world));
        }
        return new VisualBible(visual.artDirection(), visual.visualMotifs(), visual.palette(), visual.typography(),
            visual.materials(), visual.lighting(), visual.camera(), visual.motion(), visual.layout(),
            visual.continuityRules(), worlds, visual.recipeRefs(), visual.motifs(), visual.directionChoice());
    }

    private static World readable(World world) {
        String palette = world.palette() == null ? "" : world.palette();
        var colors = java.util.regex.Pattern.compile("#[0-9a-fA-F]{6}\\b").matcher(palette)
            .results().limit(3).map(java.util.regex.MatchResult::group).toList();
        if (colors.size() != 3 || contrast(colors.get(0), colors.get(2)) >= 3.0) {
            return world;
        }
        String accent = colors.get(2);
        String fixed = accent;
        while (contrast(colors.get(0), fixed) < 3.0) {
            String moved = push(fixed, colors.get(1));
            if (moved == null) {
                break;
            }
            fixed = moved;
        }
        if (fixed.equalsIgnoreCase(accent)) {
            return world;
        }
        // 只替换强调色那一段，保留导演原本的写法（分隔符、顺序、大小写风格）。
        int at = palette.lastIndexOf(accent);
        String rewritten = palette.substring(0, at) + fixed + palette.substring(at + accent.length());
        log.warn("世界 {} 强调色对比不足，已调整：{} → {}", world.id(), accent, fixed);
        return new World(world.id(), world.name(), rewritten, world.lighting(), world.material(), world.mood(),
            world.seed());
    }

    /** 把颜色往目标色推两成；已经是目标色就返回 null，交给校验报错。 */
    private static String push(String from, String toward) {
        int a = Integer.parseInt(from.substring(1), 16);
        int b = Integer.parseInt(toward.substring(1), 16);
        int r = (int) Math.round(((a >> 16 & 0xff) * 0.8) + ((b >> 16 & 0xff) * 0.2));
        int g = (int) Math.round(((a >> 8 & 0xff) * 0.8) + ((b >> 8 & 0xff) * 0.2));
        int bl = (int) Math.round(((a & 0xff) * 0.8) + ((b & 0xff) * 0.2));
        String next = String.format("#%02x%02x%02x", r, g, bl);
        return next.equalsIgnoreCase(from) ? null : next;
    }

    private static double contrast(String first, String second) {
        return CreativeContracts.contrastHex(first, second);
    }

    /** 候选清单之外的卡 id 一律丢弃：留着它，镜头 Agent 会去读一个不存在的文件。 */
    static VisualBible keepKnownCards(VisualBible visual, List<RecipeCard> recipes) {
        if (recipes.isEmpty() || visual.recipeRefs().isEmpty()) {
            return visual;
        }
        var known = recipes.stream().map(RecipeCard::id).collect(java.util.stream.Collectors.toSet());
        var kept = visual.recipeRefs().stream().filter(known::contains).toList();
        if (kept.size() == visual.recipeRefs().size()) {
            return visual;
        }
        log.warn("视觉圣经丢弃 {} 个不存在的参考卡：{}", visual.recipeRefs().size() - kept.size(), visual.recipeRefs());
        return new VisualBible(visual.artDirection(), visual.visualMotifs(), visual.palette(), visual.typography(),
            visual.materials(), visual.lighting(), visual.camera(), visual.motion(), visual.layout(),
            visual.continuityRules(), visual.worlds(), kept, visual.motifs(), visual.directionChoice());
    }

    /**
     * 技法与素材只是可选提示：模型点到未冻结的 id 就丢弃并留日志，不因此报废整条片；
     * 事实与叙事拍引用仍然严格（validate 内校验），那是内容真值。
     */
    /**
     * 缺 evidenceRefs 的镜头继承前一镜的事实引用（首镜用第一条冻结事实）：模型偶发漏字段，
     * 不该让整片在「叙事拍没有事实落点」上反复重排——事实仍是知识底稿里的，不新增。
     */
    static List<ShotPlan> fillMissingEvidence(List<ShotPlan> shots, List<String> facts) {
        if (facts == null || facts.isEmpty() || shots == null || shots.isEmpty()) {
            return shots;
        }
        var filled = new ArrayList<ShotPlan>();
        List<String> inherited = List.of(facts.getFirst());
        for (ShotPlan shot : shots) {
            List<String> refs = shot.evidenceRefs();
            if (refs == null || refs.isEmpty()) {
                if (!shot.storyBeatRefs().isEmpty()) {
                    log.warn("分镜 {} 缺事实引用，继承 {} 的事实 {}", shot.shotId(),
                        inherited.equals(List.of(facts.getFirst())) ? "首条" : "前镜", inherited);
                    refs = inherited;
                } else {
                    refs = List.of();
                }
            } else {
                inherited = refs;
            }
            filled.add(refs == shot.evidenceRefs() ? shot
                : new ShotPlan(shot.shotId(), shot.startMs(), shot.endMs(), shot.narrativePurpose(), refs,
                    shot.storyBeatRefs(), shot.caption(), shot.composition(), shot.actions(), shot.cameraMove(),
                    shot.transitionOut(), shot.soundCues(), shot.recipeRefs(), shot.assetRefs(), shot.world(),
                    shot.scene(), shot.motifRefs(), shot.visualMethod(), shot.visualSpec()));
        }
        return List.copyOf(filled);
    }

    static List<ShotPlan> sanitize(ShotPlan[] shots, List<RecipeCard> cards, List<String> assets,
                                           MusicMap music) {
        List<String> recipes = cards.stream().map(RecipeCard::id).toList();
        List<ShotPlan> sanitized = new ArrayList<>();
        for (ShotPlan shot : mergeShortShots(java.util.Arrays.asList(shots))) {
            List<String> keptRecipes = shot.recipeRefs().stream().filter(recipes::contains).toList();
            List<String> keptAssets = shot.assetRefs().stream().filter(assets::contains).toList();
            List<SoundCuePlan> legalCues = shot.soundCues().stream().filter(cue -> assets.contains(cue.assetRef()))
                .sorted(java.util.Comparator.comparingInt(cue -> cue.timeMs() == null ? Integer.MAX_VALUE : cue.timeMs()))
                .toList();
            List<SoundCuePlan> keptCues = legalCues.stream().limit(2).toList();
            int dropped = shot.recipeRefs().size() - keptRecipes.size() + shot.assetRefs().size() - keptAssets.size()
                + shot.soundCues().size() - legalCues.size();
            if (dropped > 0) {
                log.warn("分镜 {} 丢弃 {} 个未冻结的技法/素材引用", shot.shotId(), dropped);
            }
            if (legalCues.size() > keptCues.size()) {
                log.warn("分镜 {} soundCues 超过 2 条，已保留最早 {} 条", shot.shotId(), keptCues.size());
            }
            // 一句字幕超长不该毁掉整条产线：按标点截到读得完，截完仍过短才交给硬校验。
            // 镜头本身太短（<1000ms）时先把字幕压到装得下的字数，再走正常预算截短。
            String caption = fitCaptionToShot(shot.caption(), shot.endMs() - shot.startMs());
            caption = readableCaption(caption, shot.endMs() - shot.startMs());
            if (!java.util.Objects.equals(caption, shot.caption())) {
                log.warn("分镜 {} 字幕超出阅读预算，已截短：{} → {}", shot.shotId(), shot.caption(), caption);
            }
            List<VisualAction> actions = normalizeActions(shot, music);
            // 画法名归一：模型写「并排对比」这类变体不该让整片重排。
            String method = ShotPlan.normalizeVisualMethod(shot.visualMethod());
            if (!java.util.Objects.equals(method, shot.visualMethod())) {
                log.warn("分镜 {} 画法名归一：{} → {}", shot.shotId(), shot.visualMethod(), method);
            }
            // 并排比漏写左右对照：自动补前缀而不是退回整片重排——真跑里模型每次都在同一处犯同一个错。
            String compositionText = shot.composition();
            if ("并排比".equals(shot.visualMethod()) && !describesSideBySide(compositionText)) {
                compositionText = "左右并排对照：" + (compositionText == null || compositionText.isBlank()
                    ? "两个可比较主体" : compositionText);
                log.warn("分镜 {} 并排比构图缺少对照词，已补写左右对照前缀", shot.shotId());
            }
            // composition 承诺了 actions 没兑现的动作：删掉那个分句，而不是让整片退回重排。
            String withoutUncovered = stripUncoveredMotion(compositionText, actions);
            if (!java.util.Objects.equals(withoutUncovered, compositionText)) {
                log.warn("分镜 {} composition 有 actions 未兑现的动作分句，已删除：{} → {}",
                    shot.shotId(), compositionText, withoutUncovered);
                compositionText = withoutUncovered;
            }
            ShotPlan trimmed = new ShotPlan(shot.shotId(), shot.startMs(), shot.endMs(), shot.narrativePurpose(),
                shot.evidenceRefs(), shot.storyBeatRefs(), caption, compositionText, actions,
                shot.cameraMove(), shot.transitionOut(), normalizeCues(shot, keptCues, music, actions),
                keptRecipes, keptAssets, shot.world(), shot.scene(), shot.motifRefs(), method, shot.visualSpec());
            int duration = shot.endMs() - shot.startMs();
            int latest = Math.max(600, duration * 2 / 5);
            if (actions.isEmpty() || actions.getFirst().timeMs() - shot.startMs() > latest) {
                // 首个动作太晚会把前半段变成静止配图。补一个不带知识主张的起势动作，
                // 比让分镜整片报废或让模型反复重排更稳。
                var early = new ArrayList<VisualAction>();
                early.add(new VisualAction(shot.startMs() + Math.min(300, duration / 10), "开场就位：主体与光先入画",
                    null, "enter"));
                early.addAll(actions);
                actions = early;
                log.warn("分镜 {} 首个动作过晚，已补开场就位动作", shot.shotId());
                trimmed = new ShotPlan(trimmed.shotId(), trimmed.startMs(), trimmed.endMs(), trimmed.narrativePurpose(),
                    trimmed.evidenceRefs(), trimmed.storyBeatRefs(), trimmed.caption(), trimmed.composition(), actions,
                    trimmed.cameraMove(), trimmed.transitionOut(), normalizeCues(shot, keptCues, music, actions),
                    trimmed.recipeRefs(), trimmed.assetRefs(), trimmed.world(), trimmed.scene(), trimmed.motifRefs(),
                    method, trimmed.visualSpec());
            }
            sanitized.add(trimmed);
        }
        return sanitized;
    }

    static List<DisplayClaim> displayClaimsForKnowledge(KnowledgeBrief knowledge, List<ShotPlan> shots) {
        return inferDisplayClaims(knowledge, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots));
    }

    /**
     * 动作时刻归一：模型常犯三种写法差异——用镜头相对秒、把动作放到镜头末尾、照抄拍点但差几毫秒。
     * 这些都是格式问题，不是创作意图；按拍点吸附、按镜头窗裁剪后仍过严格校验，不降低事实约束。
     */
    private static List<VisualAction> normalizeActions(ShotPlan shot, MusicMap music) {
        java.util.Map<String, Integer> anchors = new java.util.HashMap<>();
        for (BeatAnchor anchor : music.beatAnchors()) {
            anchors.put(anchor.id(), anchor.timeMs());
        }
        int duration = shot.endMs() - shot.startMs();
        List<VisualAction> actions = new ArrayList<>();
        for (VisualAction action : shot.actions()) {
            int time = action.timeMs();
            if (time < shot.startMs() && time + duration <= shot.endMs()) {
                time += shot.startMs();
            }
            String ref = action.beatAnchorRef();
            Integer anchor = ref == null ? null : anchors.get(ref);
            if (anchor != null && anchor >= shot.startMs() && anchor < shot.endMs()) {
                time = anchor;
            } else {
                // 拍点不在本镜头内（或 id 不存在）就不能保留引用，否则校验必然失败。
                ref = null;
            }
            actions.add(new VisualAction(Math.max(shot.startMs(), Math.min(shot.endMs() - 1, time)),
                action.description(), ref, action.role() == null
                    ? rhythmRole(time, shot.startMs(), shot.endMs()) : action.role()));
        }
        actions.sort(java.util.Comparator.comparingInt(VisualAction::timeMs));
        return List.copyOf(actions);
    }

    /**
     * 归一化时刻 → 节奏角色。切点 0.15 / 0.60 / 0.85 来自 15 套 mg demo 的真实落点统计
     * （见 {@code reference-cards/heron-recipes/rhythm-templates.md}），不是拍脑袋定的。
     * 已经有了角色的动作不覆盖：那是上游明确声明的意图。
     */
    private static String rhythmRole(int timeMs, int startMs, int endMs) {
        double at = (double) (timeMs - startMs) / Math.max(1, endMs - startMs);
        if (at < 0.15) {
            return "enter";
        }
        if (at < 0.60) {
            return "build";
        }
        return at < 0.85 ? "land" : "settle";
    }

    /**
     * 音效时刻归一：绑动作的取该动作时刻（与画面同一事件），绑拍点的取拍点，
     * 其余按相对写法换算并裁进镜头窗。明确要求同步的坏引用直接拒，不静默丢弃。
     *
     * <p>解析后不再保留 {@code eventRef}：动作列表会按时刻重排，下标已不可靠；
     * 对齐结果由绝对毫秒承载。
     */
    private static List<SoundCuePlan> normalizeCues(ShotPlan shot, List<SoundCuePlan> cues, MusicMap music,
                                                    List<VisualAction> actions) {
        java.util.Map<String, BeatAnchor> anchors = new java.util.HashMap<>();
        for (BeatAnchor anchor : music.beatAnchors()) {
            anchors.put(anchor.id(), anchor);
        }
        List<SoundCuePlan> normalized = new ArrayList<>();
        for (SoundCuePlan cue : cues) {
            if (cue.eventRef() != null || cue.beatAnchorRef() != null) {
                int time = resolveEventTime(actions, anchors, shot.startMs(), shot.endMs(),
                    cue.eventRef(), cue.beatAnchorRef(), cue.timeMs());
                normalized.add(new SoundCuePlan(time, cue.assetRef(), null, null));
            } else {
                int time = resolveEventTime(actions, anchors, shot.startMs(), shot.endMs(),
                    null, null, cue.timeMs());
                normalized.add(new SoundCuePlan(time, cue.assetRef(), null, null));
            }
        }
        return List.copyOf(normalized);
    }
}
