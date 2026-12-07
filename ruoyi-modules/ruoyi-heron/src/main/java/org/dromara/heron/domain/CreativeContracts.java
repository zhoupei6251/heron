package org.dromara.heron.domain;

import cn.hutool.crypto.digest.DigestUtil;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** 创意产物的不可变边界；所有时刻均为成片坐标系内的整数毫秒。 */
@Slf4j
public final class CreativeContracts {

    public static final String VIBE_MODE = "vibe-knowledge/1";
    /** 开场审片只取这一段，分镜必须在同一个截止点前演完开场动作。 */
    public static final int OPENING_MS = 12_000;
    /** 给可见动作展开和取样留出的最短时间。 */
    public static final int ACTION_EVIDENCE_MS = 400;
    private static final int SCHEMA_VERSION = 1;
    /** 字幕阅读口径：0.6 秒入场 + 每秒 6 字；导演提示词与镜头任务卡共用同一套数。 */
    private static final int CAPTION_LEAD_MS = 600;
    private static final double CAPTION_CHARS_PER_SECOND = 6;
    /** 分镜切点与音乐拍点的容差；超过它就不算卡在拍上。 */
    private static final int CUT_TOLERANCE_MS = 120;
    /** 换场与小节线的容差：一帧（30fps ≈ 33.3ms，向上取 34ms）。 */
    private static final int DOWNBEAT_TOLERANCE_MS = 34;
    /** 字幕里的四位年份；前后不能紧邻数字，避免把更长的数字串截成年份。 */
    private static final java.util.regex.Pattern YEAR = java.util.regex.Pattern.compile("(?<!\\d)((?:19|20)\\d{2})(?!\\d)");
    /** 分镜 actions 中标了悬置/等待：审片豁免与契约对齐用。 */
    private static final java.util.regex.Pattern WAIT_BEAT =
        java.util.regex.Pattern.compile(".*(等待|停住|悬置|屏息|等待选择|题目悬置|轻微呼吸).*");
    /** 入场/就位只建立画面，不算开场知识动作的“结果证据”。 */
    private static final java.util.regex.Pattern SETUP_ACTION =
        java.util.regex.Pattern.compile(".*(入场|就位|入画|主体出现|画面建立).*");
    /** 与等待段不宜叠在同镜的主变化动词；「翻倍发生的条件」是解释句，不是可见变化。 */
    private static final java.util.regex.Pattern MAJOR_CHANGE =
        java.util.regex.Pattern.compile(".*(生长|堆叠|长成|翻倍(?!的?(?:条件|原因|发生))|对折|折起|冲出|层数|加厚).*");
    /** 蒙太奇式复述（重放/扫过/回放）：复述已有变化，不是新的知识变化，不参与悬置后主变化判定。 */
    private static final java.util.regex.Pattern REPLAY_MONTAGE =
        java.util.regex.Pattern.compile(".*(重放|回放|扫过|快进|闪回|重现|重演).*");
    /** 并排比分镜要求两个可比较的主体；composition 只有单一主体却声明并排比时整片退回。 */
    private static final java.util.regex.Pattern SIDE_BY_SIDE =
        java.util.regex.Pattern.compile(".*(并排|左右|对照|两侧|比较).*");
    /** composition 里表示「会动」的动词；含这些词的分句必须在 actions 有动作兑现。 */
    private static final List<String> MOTION_VERBS = List.of("前进", "滚动", "跳动", "翻转", "生长", "攀升", "升起",
        "滑出", "弹出", "加速", "切换", "翻倍", "缩小", "放大", "旋转", "位移", "冲出", "冒出", "亮起", "点亮",
        "飞入", "落下", "增长", "加厚", "减半", "拉长", "缩短", "对折", "折起", "叠高", "推移", "延伸", "收缩");
    /** 百分数与小数：上屏即主张，必须有冻结出处；裸整数不算。 */
    private static final java.util.regex.Pattern NUMBER_CLAIM =
        java.util.regex.Pattern.compile("(?<![\\d.])(\\d+(?:\\.\\d+)?\\s*%|\\d+\\.\\d+)(?![\\d%])");
    private static final java.util.regex.Pattern HEX = java.util.regex.Pattern.compile("#[0-9a-fA-F]{6}\\b");
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();

    private CreativeContracts() { }

    /** 同一内容、冻结输入及父件得到同一个身份，返工不覆盖旧身份。 */
    public record Artifact<T>(String id, int schemaVersion, String type, String inputHash,
                              String outputHash, List<String> parentArtifactIds, T body) {
        public Artifact { parentArtifactIds = List.copyOf(parentArtifactIds); }
    }

    /** 知识真值，不从最终字幕回推。 */
    public record KnowledgeBrief(String topic, String coreQuestion, String coreThesis, List<Fact> facts,
                                    List<Evidence> evidence, List<String> uncertaintyNotes) {
        public KnowledgeBrief {
            facts = List.copyOf(facts);
            evidence = List.copyOf(evidence);
            uncertaintyNotes = List.copyOf(uncertaintyNotes);
        }
    }

    public record Fact(String id, String statement, List<String> evidenceIds) {
        public Fact { evidenceIds = List.copyOf(evidenceIds); }
    }

    public record Evidence(String id, String source, String excerpt) { }

    /** 八种叙事语法白名单：导演必须从其中选一；兑现程度由整片审片按最小承诺抽查，不单独计维度。 */
    public static final Set<String> STORY_GRAMMARS = Set.of("mystery", "dilemma", "mechanism", "story-journey",
        "challenge", "investigation", "comparison", "scale-journey");

    /**
     * 输出规格：交付比例、帧率与时长档的登记表。导演只能选 {@code enabled=true} 的档位；
     * 已登记但未启用的规格（横屏）直接拒绝，等渲染链路真的支持后再打开开关，契约不用改。
     */
    public record OutputProfile(String profileId, int width, int height, int fps, int minDurationMs,
                                int maxDurationMs, boolean enabled) {
        public static final OutputProfile VERTICAL_60_90S =
            new OutputProfile("vertical-60-90s", 1080, 1920, 30, 60_000, 90_000, true);
        public static final OutputProfile LANDSCAPE_16_9 =
            new OutputProfile("landscape-16-9", 1920, 1080, 30, 60_000, 90_000, false);
        public static final Map<String, OutputProfile> REGISTRY = Map.of(
            VERTICAL_60_90S.profileId(), VERTICAL_60_90S, LANDSCAPE_16_9.profileId(), LANDSCAPE_16_9);
    }

    /** 按所选规格解析白名单；{@code null}（旧冻结产物没有该字段）回退默认竖屏档，与 visualMethod 的兼容口径一致。 */
    public static OutputProfile outputProfile(String profileId) {
        if (profileId == null) {
            return OutputProfile.VERTICAL_60_90S;
        }
        OutputProfile profile = OutputProfile.REGISTRY.get(profileId);
        require(profile != null, "OutputProfile: 未登记的输出规格 " + profileId + "，可用：" + OutputProfile.REGISTRY.keySet());
        require(profile.enabled(), "OutputProfile: 输出规格 " + profileId + " 未启用，当前只有 vertical-60-90s 可选");
        return profile;
    }

    /**
     * 前 3 秒的注意力设计。{@code hook} 是给整段叙事的一句话概述，这里必须落到可执行的四件事：
     * 钩子类型、第一帧承诺、好奇缺口、前 3 秒字幕原文，以及五维评分。
     *
     * <p>评分不是审美评价，而是可复核的结构检查：越具体、越直接指向观众、代价越明确、
     * 缺口越清楚、句子越短，观众越可能在划走前停下来。总分低于 {@link #MIN_TOTAL} 在写稿阶段退回。
     */
    public record HookPlan(String type, String firstFramePromise, String curiosityGap, String hookText,
                           HookScore score) {

        /** 钩子类型白名单：类型决定首镜构图和字幕句式，导演不能自造。 */
        public static final List<String> TYPES = List.of("counterintuitive", "number_shock", "identity_callout",
            "conflict", "visual_spectacle");

        /** 单项 0–5 分；总分 25，18 分是进入导演阶段的门槛。 */
        public record HookScore(int specificity, int address, int stakes, int curiosity, int brevity) {
            public int total() {
                return specificity + address + stakes + curiosity + brevity;
            }
        }

        /** 兼容旧调用点；旧产物没有评分时按 0 分处理，由校验层决定是否放行。 */
        public HookPlan(String type, String firstFramePromise, String curiosityGap, String hookText) {
            this(type, firstFramePromise, curiosityGap, hookText, null);
        }

        public int total() {
            return score == null ? 0 : score.total();
        }
    }

    /** 进入导演阶段的最低钩子分；低于它的片子先重写，不烧渲染和审片。 */
    public static final int HOOK_MIN_TOTAL = 18;

    /** 叙事节奏独立于镜头；一个叙事拍可以由多镜共同表达。 */
    public record CreativeBrief(String hook, String misconception, String revelation, String narrativeStrategy,
                                   String visualMetaphor, String endingIdea, int durationMs, List<StoryBeat> storyBeats,
                                   String narrationReason,
                                   @JsonInclude(JsonInclude.Include.NON_NULL) String storyGrammarId,
                                   @JsonInclude(JsonInclude.Include.NON_NULL) String outputProfileId,
                                   @JsonInclude(JsonInclude.Include.NON_NULL) HookPlan hookPlan) {
        public CreativeBrief { storyBeats = List.copyOf(storyBeats); }

        /** 兼容已有 Java 调用点；不为旧产物补造叙事语法或钩子方案。 */
        public CreativeBrief(String hook, String misconception, String revelation, String narrativeStrategy,
                             String visualMetaphor, String endingIdea, int durationMs, List<StoryBeat> storyBeats,
                             String narrationReason, String storyGrammarId, String outputProfileId) {
            this(hook, misconception, revelation, narrativeStrategy, visualMetaphor, endingIdea, durationMs,
                storyBeats, narrationReason, storyGrammarId, outputProfileId, null);
        }

        /** 兼容更早的调用点；旧产物没有叙事语法、输出规格和钩子方案。 */
        public CreativeBrief(String hook, String misconception, String revelation, String narrativeStrategy,
                             String visualMetaphor, String endingIdea, int durationMs, List<StoryBeat> storyBeats,
                             String narrationReason) {
            this(hook, misconception, revelation, narrativeStrategy, visualMetaphor, endingIdea, durationMs,
                storyBeats, narrationReason, null, null, null);
        }

        /** 旁白是例外：必须给出理由才算导演申请。 */
        public boolean voiceRequired() {
            return narrationReason != null && !narrationReason.isBlank();
        }
    }

    /**
     * 一个叙事拍。{@code intensity} 是该拍的视觉强度（0 到 1，可空）：悬念、探索、展开、高潮、沉淀
     * 本来就是拍而不是镜头，镜头已经通过 {@code storyBeatRefs} 引用拍，曲线挂在这里不必动 ShotPlan。
     * 旧冻结产物没有该字段，读回为 null，表示不启用曲线规则。
     *
     * <p>{@code beatType} 是拍型白名单（setup/escalation/turn/climax/resolution/callout）；
     * {@code loopBack} 回指更早一拍的 id（首尾呼应）；{@code shareTrigger} 是本拍触发转发/收藏的钩子文案。
     * 三者都是可选新字段：旧冻结产物读回 null，保持旧判定；只有新 Run 显式带了任一字段，才启用新硬门
     * （见 {@link #validateBeatEndpoints}），不按 schema 版本一刀切。
     */
    public record StoryBeat(String id, String purpose, String audienceEmotion, Double intensity,
                            String beatType, String loopBack, String shareTrigger) {
        public StoryBeat(String id, String purpose, String audienceEmotion) {
            this(id, purpose, audienceEmotion, null);
        }

        public StoryBeat(String id, String purpose, String audienceEmotion, Double intensity) {
            this(id, purpose, audienceEmotion, intensity, null, null, null);
        }

        /** 拍型白名单：导演不能自造拍型。 */
        public static final List<String> BEAT_TYPES =
            List.of("setup", "escalation", "turn", "climax", "resolution", "callout");
    }

    /** 弹药库候选：id 用来引用，一句话摘要让导演选得动——只给 id 时模型等于在猜。 */
    public record RecipeCard(String id, String summary) { }

    /**
     * 一个色彩世界：色板、光源、材质与情绪四件套。
     *
     * <p>全片共用一个色板时，十几个镜头看起来就是同一张底图在换贴纸；世界层让色彩成段，
     * 观众才感觉得到换场。{@code palette} 按背景、前景、强调三个 {@code #RRGGBB} 给。
     */
    public record World(String id, String name, String palette, String lighting, String material, String mood,
                        Long seed) {
        /** 兼容旧冻结产物：没有 seed 时只按色板约束，不改变既有画面。 */
        public World(String id, String name, String palette, String lighting, String material, String mood) {
            this(id, name, palette, lighting, material, mood, null);
        }
    }

    /**
     * 跨镜重复出现的视觉母题：画法固定，只有状态在镜头间变化。
     *
     * @param id      母题标识，分镜的 {@code motifRefs} 引用它
     * @param name    母题名
     * @param drawing 固定画法：形状、材质、比例，不随镜头改变
     * @param states  有序状态（如 悬念→机制），每镜演出其中相邻一段
     * @param seed    固定几何的随机种子；同一母题跨镜复用，保证每次画出来是同一副骨架
     * @param geometry 可查询的几何约束（基线、纵横比、关键锚点），用于跨镜对位
     */
    public record Motif(String id, String name, String drawing, List<String> states, Long seed, String geometry) {
        public Motif {
            states = states == null ? List.of() : List.copyOf(states);
        }

        /** 兼容旧冻结产物：没有 seed/geometry 时按文本画法执行。 */
        public Motif(String id, String name, String drawing, List<String> states) {
            this(id, name, drawing, states, null, null);
        }
    }

    /** 片级视觉方向，不绑定题材或线级皮肤。 */
    public record VisualBible(String artDirection, List<String> visualMotifs, String palette, String typography,
                                 String materials, String lighting, String camera, String motion, String layout,
                                 String continuityRules, List<World> worlds, List<String> recipeRefs,
                                 List<Motif> motifs) {
        public VisualBible {
            visualMotifs = visualMotifs == null ? List.of() : List.copyOf(visualMotifs);
            worlds = worlds == null ? List.of() : List.copyOf(worlds);
            recipeRefs = recipeRefs == null ? List.of() : List.copyOf(recipeRefs);
            // 旧冻结产物没有 motifs 字段，读回为空；空表示不启用母题规则。
            motifs = motifs == null ? List.of() : List.copyOf(motifs);
        }

        /** 只替换母题，其余字段原样保留。 */
        public VisualBible withMotifs(List<Motif> replaced) {
            return new VisualBible(artDirection, visualMotifs, palette, typography, materials, lighting, camera, motion,
                layout, continuityRules, worlds, recipeRefs, replaced);
        }
    }

    /** 测量结果与音乐授权同件冻结；授权范围不可从曲名推断。 */
    public record MusicMap(String musicAssetId, String source, String license, String useScope, double bpm,
                              int durationMs, List<MusicSection> sections, List<BeatAnchor> beatAnchors,
                              List<EnergyPoint> energyCurve, Integer meter, List<Integer> barStartsMs) {
        /** 旧冻结产物没有小节字段：meter 为 null、barStarts 为空，退回只有拍点的模式。 */
        public MusicMap(String musicAssetId, String source, String license, String useScope, double bpm,
                        int durationMs, List<MusicSection> sections, List<BeatAnchor> beatAnchors,
                        List<EnergyPoint> energyCurve) {
            this(musicAssetId, source, license, useScope, bpm, durationMs, sections, beatAnchors, energyCurve, null,
                List.of());
        }

        public MusicMap {
            sections = List.copyOf(sections);
            beatAnchors = List.copyOf(beatAnchors);
            energyCurve = List.copyOf(energyCurve);
            barStartsMs = barStartsMs == null ? List.of() : List.copyOf(barStartsMs);
        }
    }

    public record MusicSection(String label, int startMs, int endMs) { }
    public record BeatAnchor(String id, int timeMs, double strength) { }
    public record EnergyPoint(int timeMs, double energy) { }
    /**
     * 音效落点：{@code timeMs} 直给毫秒；{@code eventRef} 绑定本镜动作下标，与画面同一时刻；
     * {@code beatAnchorRef} 绑拍点。三者至少给一个，解析后时刻落在本镜内。
     */
    public record SoundCuePlan(Integer timeMs, String assetRef, Integer eventRef, String beatAnchorRef) {

        /** 旧冻结产物只有 timeMs 与 assetRef。 */
        public SoundCuePlan(int timeMs, String assetRef) {
            this(timeMs, assetRef, null, null);
        }

        /** 解析后的绝对毫秒；校验与导演归一共用 {@link #resolveEventTime}。 */
        public int resolveMs(List<VisualAction> actions, Map<String, BeatAnchor> anchors, int shotStart, int shotEnd) {
            return resolveEventTime(actions, anchors, shotStart, shotEnd, eventRef, beatAnchorRef, timeMs);
        }
    }

    /** 屏上可核对的主张：字幕数字、年份或配方读数终值，须能追到冻结事实。 */
    public record DisplayClaim(String claimId, String shotId, String kind, String literal,
                             List<String> factRefs, List<String> evidenceIds) {
        public static final String KIND_CAPTION_NUMBER = "caption_number";
        public static final String KIND_CAPTION_YEAR = "caption_year";
        public static final String KIND_CAPTION_QUOTE = "caption_quote";
        public static final String KIND_RECIPE_READOUT = "recipe_readout";

        public DisplayClaim {
            factRefs = factRefs == null ? List.of() : List.copyOf(factRefs);
            evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
        }
    }


    /** 音频例外必须带依据；V1 默认无旁白。 */
    public record VideoSpec(int width, int height, int fps, String audioMode, String narrationReason) {
        public static final VideoSpec VERTICAL_NO_VOICE = new VideoSpec(1080, 1920, 30, "NO_VOICE", null);
    }

    /** 分镜描述意图，镜头代码和成片不写回该契约。 */
    public record Storyboard(VideoSpec videoSpec, List<ShotPlan> shots, List<DisplayClaim> displayClaims) {
        public Storyboard(VideoSpec videoSpec, List<ShotPlan> shots) {
            this(videoSpec, shots, List.of());
        }

        public Storyboard {
            shots = List.copyOf(shots);
            displayClaims = displayClaims == null ? List.of() : List.copyOf(displayClaims);
        }

        public Storyboard withDisplayClaims(List<DisplayClaim> claims) {
            return new Storyboard(videoSpec, shots, claims);
        }
    }

    public record ShotPlan(String shotId, int startMs, int endMs, String narrativePurpose, List<String> evidenceRefs,
                              List<String> storyBeatRefs, String caption, String composition, List<VisualAction> actions,
                              String cameraMove, String transitionOut, List<SoundCuePlan> soundCues,
                              List<String> recipeRefs, List<String> assetRefs, String world, CreativeSceneSpec scene,
                              List<String> motifRefs, String visualMethod) {
        /** 本镜画法：六种讲解画法或停住/回场/合体之一；旧冻结产物没有该字段，保持 null 不判死。 */
        public static final Set<String> VISUAL_METHODS = Set.of(
            "亲自试", "照着句子画", "当场做一遍", "并排比", "摆到一张图上", "只上字", "停住", "回场", "合体");

        /**
         * 画法名归一：错别字、同义写法折回白名单（并排对比 → 并排比、并列比较 → 并排比等）；
         * 无法归一的返回原值，交给硬校验整片退回。
         *
         * @param method 模型给的画法名，可为 null
         * @return 白名单内的画法名；null 或无法归一时原样返回
         */
        public static String normalizeVisualMethod(String method) {
            if (method == null || VISUAL_METHODS.contains(method)) {
                return method;
            }
            String compact = method.replaceAll("[\\s的画法]", "");
            if (compact.contains("并排") || compact.contains("并列") || compact.contains("对比")) {
                return "并排比";
            }
            if (compact.contains("照着句子") || compact.contains("按句子") || compact.contains("照句子")) {
                return "照着句子画";
            }
            if (compact.contains("当场") || compact.contains("做一遍") || compact.contains("演示")) {
                return "当场做一遍";
            }
            if (compact.contains("只上字") || compact.contains("纯文字") || compact.contains("上字")) {
                return "只上字";
            }
            if (compact.contains("停住") || compact.contains("定格") || compact.contains("悬置")) {
                return "停住";
            }
            if (compact.contains("摆到") || compact.contains("一张图")) {
                return "摆到一张图上";
            }
            if (compact.contains("亲自") || compact.contains("尝试")) {
                return "亲自试";
            }
            if (compact.contains("回场")) {
                return "回场";
            }
            if (compact.contains("合体") || compact.contains("合并")) {
                return "合体";
            }
            return method;
        }

        public ShotPlan(String shotId, int startMs, int endMs, String narrativePurpose, List<String> evidenceRefs,
                        List<String> storyBeatRefs, String caption, String composition, List<VisualAction> actions,
                        String cameraMove, String transitionOut, List<SoundCuePlan> soundCues,
                        List<String> recipeRefs, List<String> assetRefs, String world, CreativeSceneSpec scene,
                        List<String> motifRefs) {
            this(shotId, startMs, endMs, narrativePurpose, evidenceRefs, storyBeatRefs, caption, composition, actions,
                cameraMove, transitionOut, soundCues, recipeRefs, assetRefs, world, scene, motifRefs, null);
        }

        public ShotPlan(String shotId, int startMs, int endMs, String narrativePurpose, List<String> evidenceRefs,
                        List<String> storyBeatRefs, String caption, String composition, List<VisualAction> actions,
                        String cameraMove, String transitionOut, List<SoundCuePlan> soundCues,
                        List<String> recipeRefs, List<String> assetRefs, String world) {
            this(shotId, startMs, endMs, narrativePurpose, evidenceRefs, storyBeatRefs, caption, composition, actions,
                cameraMove, transitionOut, soundCues, recipeRefs, assetRefs, world, null, List.of(), null);
        }

        /** 旧 16 参写法（末位场景，无母题引用）保留给既有调用点；母题引用取空。 */
        public ShotPlan(String shotId, int startMs, int endMs, String narrativePurpose, List<String> evidenceRefs,
                        List<String> storyBeatRefs, String caption, String composition, List<VisualAction> actions,
                        String cameraMove, String transitionOut, List<SoundCuePlan> soundCues,
                        List<String> recipeRefs, List<String> assetRefs, String world, CreativeSceneSpec scene) {
            this(shotId, startMs, endMs, narrativePurpose, evidenceRefs, storyBeatRefs, caption, composition, actions,
                cameraMove, transitionOut, soundCues, recipeRefs, assetRefs, world, scene, List.of(), null);
        }

        public ShotPlan {
            evidenceRefs = List.copyOf(evidenceRefs);
            storyBeatRefs = List.copyOf(storyBeatRefs);
            actions = List.copyOf(actions);
            soundCues = List.copyOf(soundCues);
            recipeRefs = List.copyOf(recipeRefs);
            assetRefs = List.copyOf(assetRefs);
            motifRefs = motifRefs == null ? List.of() : List.copyOf(motifRefs);
        }

        /** 只替换声明式场景，其余字段（含母题引用与画法）原样保留。 */
        public ShotPlan withScene(CreativeSceneSpec replaced) {
            return new ShotPlan(shotId, startMs, endMs, narrativePurpose, evidenceRefs, storyBeatRefs, caption, composition,
                actions, cameraMove, transitionOut, soundCues, recipeRefs, assetRefs, world, replaced, motifRefs,
                visualMethod);
        }
    }

    /**
     * 一条画面动作。{@code role} 是节奏角色（{@code enter} / {@code build} / {@code land} / {@code settle} / {@code cut}），
     * 与参考卡的「节奏模板」同一套词汇；旧冻结产物没有该字段，保持 {@code null} 不判死。
     */
    public record VisualAction(int timeMs, String description, String beatAnchorRef, String role) {
        public VisualAction(int timeMs, String description, String beatAnchorRef) {
            this(timeMs, description, beatAnchorRef, null);
        }
    }

    /** 生产结果关联实际交付的源代码指纹，而不是 Agent 的自述。 */
    public record SceneManifest(String shotId, String implementationType, String sourcePath, String compositionId,
                                   List<String> componentIds, List<String> assetIds, String codeHash, int durationMs,
                                   int attempt, String renderStatus) {
        public SceneManifest {
            componentIds = List.copyOf(componentIds);
            assetIds = List.copyOf(assetIds);
        }
    }

    public enum Verdict { PASS, REPAIR, REJECT }

    public record QualityFinding(String code, String severity, String description, String affectedShotId, String evidence) { }

    /** 联系表中的一格及其在成片中的时间码。 */
    public record ReviewFrame(String shotId, long atMs) { }

    /** 质量裁决及可回查的证据。 */
    public record QualityReport(String targetId, String qualityType, Verdict verdict, Double score,
                                List<QualityFinding> findings, List<String> repairTargets,
                                List<ReviewFrame> samples, java.util.Map<String, Integer> dimensions) {
        public QualityReport(String targetId, String qualityType, Verdict verdict, Double score,
                             List<QualityFinding> findings, List<String> repairTargets) {
            this(targetId, qualityType, verdict, score, findings, repairTargets, List.of(), java.util.Map.of());
        }

        public QualityReport {
            findings = List.copyOf(findings);
            repairTargets = List.copyOf(repairTargets);
            samples = samples == null ? List.of() : List.copyOf(samples);
            dimensions = dimensions == null ? java.util.Map.of() : java.util.Map.copyOf(dimensions);
        }
    }

    /** 以规范化 JSON 计算指纹，不依赖属性或 Map 输入顺序。 */
    public static <T> Artifact<T> freeze(String type, T body, String source, List<String> parents) {
        String inputHash = DigestUtil.sha256Hex(source);
        String outputHash = DigestUtil.sha256Hex(JSON.writeValueAsString(body));
        String id = DigestUtil.sha256Hex(JSON.writeValueAsString(List.of(SCHEMA_VERSION, type, inputHash, outputHash, parents)));
        return new Artifact<>(id, SCHEMA_VERSION, type, inputHash, outputHash, parents, body);
    }

    /** 验证持久化件未漂移；业务引用仍须由 validate 检查。 */
    public static boolean intact(Artifact<?> artifact, String source) {
        return artifact.equals(freeze(artifact.type(), artifact.body(), source, artifact.parentArtifactIds()));
    }

    /** 在第一个创意模型调用之前阻止空底稿、无来源事实和悬空引用。 */
    public static void validateKnowledge(KnowledgeBrief knowledge) {
        require(text(knowledge.topic()) && text(knowledge.coreQuestion()) && text(knowledge.coreThesis()), "KnowledgeBrief: 缺少主题或主张");
        var evidence = index(knowledge.evidence(), Evidence::id, "EvidenceLedger");
        evidence.values().forEach(item -> require(text(item.source()) && text(item.excerpt()), "证据无来源或摘录：" + item.id()));
        var facts = index(knowledge.facts(), Fact::id, "KnowledgeBrief.facts");
        facts.values().forEach(fact -> {
            require(text(fact.statement()), "事实为空：" + fact.id());
            refs(fact.evidenceIds(), evidence, "事实证据：" + fact.id());
        });
    }

    /**
     * 钩子方案的可复核检查。导演阶段直接调用它，写稿阶段就退回不合格的开场，而不是渲染完再发现。
     * 只在 {@link #HOOK_MIN_TOTAL} 上卡总分；单项分留给复盘解释，不单独判死。
     */
    public static void validateHookPlan(HookPlan plan) {
        require(plan != null, "HookPlan: 缺少钩子方案");
        require(plan.type() != null && HookPlan.TYPES.contains(plan.type()),
            "HookPlan: type 不在五种钩子类型内（counterintuitive/number_shock/identity_callout/conflict/"
                + "visual_spectacle），当前 " + plan.type());
        require(text(plan.firstFramePromise()), "HookPlan: 缺少第一帧承诺 firstFramePromise");
        require(text(plan.curiosityGap()), "HookPlan: 缺少好奇缺口 curiosityGap");
        require(text(plan.hookText()), "HookPlan: 缺少前 3 秒字幕 hookText");
        require(plan.hookText().length() <= 40, "HookPlan: hookText 超过 40 字，前 3 秒读不完");
        require(plan.score() != null, "HookPlan: 缺少五维评分 score");
        HookPlan.HookScore score = plan.score();
        require(scoreRange(score.specificity()) && scoreRange(score.address()) && scoreRange(score.stakes())
                && scoreRange(score.curiosity()) && scoreRange(score.brevity()),
            "HookPlan: 五维评分必须是 0–5 的整数（specificity/address/stakes/curiosity/brevity）");
        require(score.total() >= HOOK_MIN_TOTAL,
            "HookPlan: 钩子总分 " + score.total() + " 低于门槛 " + HOOK_MIN_TOTAL
                + "/25，请把第一帧承诺写具体、把代价或好奇缺口写清楚，或把句子缩短");
    }

    /** 验证导演输入的引用闭合、字幕与视听时轴边界；外部素材在物化阶段另行验证。 */
    public static void validate(KnowledgeBrief knowledge, CreativeBrief brief, VisualBible visual, MusicMap music,
                                Storyboard storyboard) {
        validateKnowledge(knowledge);
        var facts = index(knowledge.facts(), Fact::id, "KnowledgeBrief.facts");
        // 字幕里的年份必须能在冻结知识里找到出处；只查年份，其他数字仍由证据引用和审片负责。
        List<String> knownTexts = new ArrayList<>(List.of(knowledge.topic(), knowledge.coreQuestion(), knowledge.coreThesis()));
        knowledge.facts().forEach(fact -> knownTexts.add(fact.statement()));
        knowledge.evidence().forEach(item -> {
            knownTexts.add(item.source());
            knownTexts.add(item.excerpt());
        });
        String frozenKnowledge = String.join("\n", knownTexts);
        var story = index(brief.storyBeats(), StoryBeat::id, "CreativeBrief.storyBeats");
        require(text(brief.hook()) && text(brief.revelation()) && text(brief.narrativeStrategy()) && text(brief.visualMetaphor())
            && text(brief.endingIdea()), "CreativeBrief: 缺少开场、揭示、叙事、母题或结尾");
        // 叙事语法：旧冻结产物没有该字段（null）不判死；填了就必须在白名单内。新片由导演侧强制必填。
        require(brief.storyGrammarId() == null || STORY_GRAMMARS.contains(brief.storyGrammarId()),
            "CreativeBrief: storyGrammarId 不在八种叙事语法白名单内（mystery/dilemma/mechanism/story-journey/"
                + "challenge/investigation/comparison/scale-journey），当前 " + brief.storyGrammarId());
        // 钩子方案：旧冻结产物没有该字段（null）不判死；新片由导演侧强制必填。
        if (brief.hookPlan() != null) {
            validateHookPlan(brief.hookPlan());
        }
        OutputProfile profile = outputProfile(brief.outputProfileId());
        story.values().forEach(beat -> require(text(beat.purpose()) && text(beat.audienceEmotion()), "叙事拍为空：" + beat.id()));
        // 曲线形状只告警不拒绝：一次节奏不理想毁掉整条产线不划算，先看真跑里的出现率再决定要不要升级。
        arcWarnings(brief.storyBeats()).forEach(warning -> log.warn("{}", warning));
        // 首尾呼应/转发钩子是新拍字段：旧冻结产物全缺省时保持旧语义；新 Run 带了任一字段才走新硬门。
        validateBeatEndpoints(brief.storyBeats());
        require(text(visual.artDirection()) && !visual.visualMotifs().isEmpty() && visual.visualMotifs().stream().allMatch(CreativeContracts::text)
            && text(visual.palette()) && text(visual.typography()) && text(visual.motion()) && text(visual.layout())
            && text(visual.continuityRules()), "VisualBible: 缺少母题、风格、运动或安全区");
        validateVisual(visual);
        var worlds = index(visual.worlds(), World::id, "VisualBible.worlds");
        int duration = brief.durationMs();
        require(duration >= profile.minDurationMs() && duration <= profile.maxDurationMs(),
            "CreativeBrief: durationMs 超出输出规格 " + profile.profileId() + " 的 "
                + profile.minDurationMs() + "–" + profile.maxDurationMs() + "ms 区间");
        require(duration == music.durationMs(), "MusicMap: 音乐与成片时长不一致");
        require(text(music.musicAssetId()) && text(music.source()) && text(music.license()) && text(music.useScope())
            && Double.isFinite(music.bpm()) && music.bpm() > 0, "MusicMap: 缺少音乐来源、使用范围或实测节拍");
        require(music.meter() == null || music.meter() == 2 || music.meter() == 3 || music.meter() == 4,
            "MusicMap: meter 必须是 2、3 或 4");
        // 小节线只声明 downbeat 时刻；间距由分析端保证，契约不设死间距，避免误杀真实音频。
        int previousBar = 0;
        for (int barStart : music.barStartsMs()) {
            require(barStart > previousBar && barStart < duration,
                "MusicMap: 小节线必须严格升序且落在成片区间内（" + barStart + "ms）");
            previousBar = barStart;
        }
        int sectionEnd = 0;
        for (MusicSection section : music.sections()) {
            require(text(section.label()) && section.startMs() == sectionEnd && section.endMs() > sectionEnd
                && section.endMs() <= duration, "MusicMap: 音乐段落不连续");
            sectionEnd = section.endMs();
        }
        require(sectionEnd == duration, "MusicMap: 音乐段落未覆盖全片");
        var anchors = index(music.beatAnchors(), BeatAnchor::id, "MusicMap.beatAnchors");
        int previous = -1;
        for (BeatAnchor anchor : music.beatAnchors()) {
            require(anchor.timeMs() > previous && anchor.timeMs() < duration && fraction(anchor.strength()), "MusicMap: 拍点次序、范围或强度非法");
            previous = anchor.timeMs();
        }
        previous = -1;
        require(!music.energyCurve().isEmpty() && music.energyCurve().getFirst().timeMs() == 0, "MusicMap: 缺少从 0 开始的能量曲线");
        for (EnergyPoint point : music.energyCurve()) {
            require(point.timeMs() > previous && point.timeMs() < duration && fraction(point.energy()), "MusicMap: 能量曲线超出范围");
            previous = point.timeMs();
        }
        VideoSpec spec = storyboard.videoSpec();
        require(spec != null && spec.width() == profile.width() && spec.height() == profile.height()
                && spec.fps() == profile.fps()
                && ("NO_VOICE".equals(spec.audioMode()) || "VOICE".equals(spec.audioMode()) && text(spec.narrationReason())),
            "Storyboard: 规格与输出档 " + profile.profileId() + " 不符，或旁白例外非法");
        index(storyboard.shots(), ShotPlan::shotId, "Storyboard.shots");
        require(storyboard.shots().size() <= 30, "Storyboard: 镜头数超过预算 30");
        int end = 0;
        boolean cited = false;
        for (ShotPlan shot : storyboard.shots()) {
            String where = "Storyboard." + shot.shotId();
            require(shot.startMs() == end && shot.endMs() > end && shot.endMs() <= duration, where + ": 镜头时间轴断裂或越界");
            // 逐字段报错：合并成一句「内容不完整」时，模型重试也不知道该补哪个字段。
            require(text(shot.narrativePurpose()), where + ": 缺少叙事目的");
            // 新分镜要声明画法；旧冻结产物没有该字段（null）不判死，只校验填了的。
            require(shot.visualMethod() == null || ShotPlan.VISUAL_METHODS.contains(shot.visualMethod()),
                where + ": visualMethod 不在六种画法或停住/回场/合体之内");
            require(worlds.containsKey(shot.world()), where + ": 引用了未声明的色彩世界 " + shot.world());
            require(text(shot.caption()), where + ": 缺少字幕");
            require(shot.caption().length() <= 80 && shot.caption().chars().noneMatch(Character::isISOControl)
                && !shot.caption().contains("-->"), where + ": 字幕超长或含非法字符");
            var year = YEAR.matcher(shot.caption());
            while (year.find()) {
                require(frozenKnowledge.contains(year.group(1)),
                    where + ": 字幕年份 " + year.group(1) + " 未出现在冻结的主题、事实或证据里");
            }
            // 百分数与小数是主张，不是计数：屏上出现就必须在冻结知识里找得到同一数值。
            // 裸整数不在此列——「三步」「第 2 镜」是编排语言，不是事实主张。
            var claim = NUMBER_CLAIM.matcher(shot.caption());
            while (claim.find()) {
                require(frozenKnowledge.contains(claim.group(1).replace(" ", "")),
                    where + ": 字幕数值 " + claim.group(1) + " 未出现在冻结的主题、事实或证据里");
            }
            require(text(shot.composition()), where + ": 缺少构图");
            // 并排比是本镜画法：composition 必须写明左右/并排两个可比较的主体，否则画面只会画出同一样东西重复三次。
            // 判据由导演侧 sanitize 共用：模型漏写时先自动补写前缀，补不上的才在这里退回。
            require(!"并排比".equals(shot.visualMethod()) || describesSideBySide(shot.composition()),
                where + ": visualMethod 并排比要求 composition 写明左右（并排/对照/两侧）两个可比较的主体");
            require(text(shot.cameraMove()), where + ": 缺少运镜");
            require(text(shot.transitionOut()), where + ": 缺少转场");
            require(!shot.actions().isEmpty(), where + ": 缺少动作");
            // 模型重试只看得到这句话：分开报时长与音效，别让模型猜是哪个超限。
            require(shot.endMs() - shot.startMs() >= 1000, where + ": 镜头时长 "
                + (shot.endMs() - shot.startMs()) + "ms 不足 1000ms，请把 endMs 延后或拆分内容");
            require(shot.soundCues().size() <= 2, where + ": 音效 " + shot.soundCues().size()
                + " 条超过上限 2，请删减 soundCues");
            // 无旁白时字幕是唯一叙事通道：读不完的字幕等于没有信息。
            int readMs = CAPTION_LEAD_MS + (int) Math.ceil(shot.caption().length() * 1000.0 / CAPTION_CHARS_PER_SECOND);
            require(shot.endMs() - shot.startMs() >= readMs,
                where + ": 字幕阅读时间不足（" + shot.caption().length() + " 字需 " + readMs + "ms）");
            // 单镜可以只是转场或视觉过渡，不必条条引用事实；但引用必须解析，全片至少要有一条事实落点。
            refsOptional(shot.evidenceRefs(), facts, where + ".evidenceRefs");
            refsOptional(shot.storyBeatRefs(), story, where + ".storyBeatRefs");
            cited |= !shot.evidenceRefs().isEmpty();
            int lastAction = shot.startMs();
            for (VisualAction action : shot.actions()) {
                require(inShot(action.timeMs(), shot) && action.timeMs() >= lastAction && text(action.description()), where + ": 动作无描述、倒序或越界");
                if (action.beatAnchorRef() != null) {
                    BeatAnchor anchor = anchors.get(action.beatAnchorRef());
                    require(anchor != null && inShot(anchor.timeMs(), shot) && Math.abs(anchor.timeMs() - action.timeMs()) <= 34,
                        where + ": 动作与引用的拍点未在一帧内对齐");
                }
                lastAction = action.timeMs();
            }
            validateShotActions(shot, brief.storyGrammarId(), where);
            validateCompositionCoverage(shot, brief.storyGrammarId(), where);
            // 前段必须有可见变化：第一个动作拖到镜头后半段，画面就是一张静止配图加字幕。
            require(shot.actions().getFirst().timeMs() - shot.startMs()
                    <= Math.max(600, (shot.endMs() - shot.startMs()) * 2 / 5),
                where + ": 第一个视觉动作太晚，前半段没有可见变化");
            for (SoundCuePlan cue : shot.soundCues()) {
                require(token(cue.assetRef()), where + ": 音效素材标识不合法");
                require(cue.timeMs() != null || cue.eventRef() != null || cue.beatAnchorRef() != null,
                    where + ": 音效缺少落点（timeMs/eventRef/beatAnchorRef 至少给一个）");
                if (cue.eventRef() != null) {
                    require(cue.eventRef() >= 0 && cue.eventRef() < shot.actions().size(),
                        where + ": 音效绑定了不存在的动作下标 " + cue.eventRef());
                }
                if (cue.beatAnchorRef() != null) {
                    BeatAnchor anchor = anchors.get(cue.beatAnchorRef());
                    require(anchor != null && inShot(anchor.timeMs(), shot),
                        where + ": 音效引用的拍点不在本镜内");
                }
                int at = cue.resolveMs(shot.actions(), anchors, shot.startMs(), shot.endMs());
                require(inShot(at, shot), where + ": 音效越界");
            }
            if (shot.scene() != null) {
                shot.scene().validate(shot);
            }
            end = shot.endMs();
        }
        // 模型重试时只看得到这句话：把末镜结束时刻、目标时长和差值都给它，否则它不知道该改哪一镜、改多少。
        require(end == duration, "Storyboard: 镜头未覆盖全片，末镜 "
            + storyboard.shots().getLast().shotId() + " 的 endMs=" + end + "，必须等于成片时长 " + duration
            + "（还不足 " + (duration - end) + "ms），请把末镜 endMs 改为 " + duration + " 或补一镜接到 " + duration);
        // 每个被引用的叙事拍至少一镜要有事实落点：整片有引用不等于每一拍都讲到了。
        Map<String, List<String>> beatShots = new HashMap<>();
        Map<String, Boolean> beatAnchored = new HashMap<>();
        for (ShotPlan shot : storyboard.shots()) {
            for (String beat : shot.storyBeatRefs()) {
                beatShots.computeIfAbsent(beat, key -> new ArrayList<>()).add(shot.shotId());
                beatAnchored.merge(beat, !shot.evidenceRefs().isEmpty(), (left, right) -> left || right);
            }
        }
        beatShots.forEach((beat, shotIds) -> require(beatAnchored.get(beat),
            "叙事拍 " + beat + " 没有事实落点：引用它的镜头 " + shotIds + " 都没有 evidenceRefs"));
        // 世界要成段：同一世界连续覆盖至少两镜，观众才读到「换场」而不是「换色」。
        // 三镜以下构不成段落，只校验引用合法，不然短片和回归夹具都会被这条卡死。
        if (storyboard.shots().size() >= 4) {
            require(visual.worlds().size() >= 2 && visual.worlds().size() <= 5,
                "VisualBible: 色彩世界要 2–5 个，当前 " + visual.worlds().size());
            java.util.Map<String, Integer> longestRun = new java.util.HashMap<>();
            String running = null;
            int run = 0;
            for (ShotPlan shot : storyboard.shots()) {
                run = shot.world().equals(running) ? run + 1 : 1;
                running = shot.world();
                longestRun.merge(running, run, Math::max);
            }
            longestRun.forEach((id, length) -> require(length >= 2,
                "VisualBible: 世界 " + id + " 只覆盖一个镜头，色彩没有段落感"));
        }
        // 母题只在被声明时启用：旧冻结产物没有 motifs，读到空列表就跳过这套规则。
        if (!visual.motifs().isEmpty()) {
            var motifIndex = index(visual.motifs(), Motif::id, "VisualBible.motifs");
            Map<String, Integer> motifUses = new HashMap<>();
            for (ShotPlan shot : storyboard.shots()) {
                refsOptional(shot.motifRefs(), motifIndex, "Storyboard." + shot.shotId() + ".motifRefs");
                shot.motifRefs().forEach(ref -> motifUses.merge(ref, 1, Integer::sum));
            }
            motifIndex.forEach((id, motif) -> require(motifUses.getOrDefault(id, 0) >= 2,
                "VisualBible.motifs." + id + ": 母题「" + motif.name() + "」只出现在一个镜头，跨镜一致性无从谈起"));
        }
        // 音乐驱动不能只写在案上：至少一半切点要真的落在拍点容差内。
        int cuts = storyboard.shots().size() - 1;
        int aligned = 0;
        for (int i = 1; i < storyboard.shots().size(); i++) {
            int start = storyboard.shots().get(i).startMs();
            if (music.beatAnchors().stream().anyMatch(anchor -> Math.abs(anchor.timeMs() - start) <= CUT_TOLERANCE_MS)) {
                aligned++;
            }
        }
        require(cuts <= 0 || aligned * 2 >= cuts,
            "Storyboard: 过半镜头切点未落在音乐拍点（" + aligned + "/" + cuts + "）");
        // 小节线非空时，每个世界第一次换场都要落在 downbeat 一帧以内；旧件没有小节线就跳过。
        if (!music.barStartsMs().isEmpty()) {
            Map<String, Boolean> seenWorlds = new HashMap<>();
            for (ShotPlan shot : storyboard.shots()) {
                if (seenWorlds.putIfAbsent(shot.world(), Boolean.TRUE) != null || shot.startMs() == 0) {
                    continue; // 世界已经出现过，或首镜本身就是开场，不算换场
                }
                int nearestBar = -1;
                int nearestDrift = Integer.MAX_VALUE;
                for (int barStart : music.barStartsMs()) {
                    int drift = Math.abs(barStart - shot.startMs());
                    if (drift < nearestDrift) {
                        nearestDrift = drift;
                        nearestBar = barStart;
                    }
                }
                require(nearestDrift <= DOWNBEAT_TOLERANCE_MS,
                    "Storyboard." + shot.shotId() + ": 世界 " + shot.world() + " 的首次换场未落在小节线上（startMs="
                        + shot.startMs() + "，最近小节线 " + nearestBar + "ms，偏差 " + nearestDrift + "ms）");
            }
        }
        require(cited, "Storyboard: 全片没有任何事实引用");
        validateDisplayClaims(knowledge, storyboard, defaultRecipeRoot());
    }

    /**
     * 解析音效或动作落点：{@code eventRef} 优先于 {@code beatAnchorRef}，再退回 {@code fallbackMs}；
     * 相对毫秒（小于 {@code shotStart} 且在镜长内）会加 {@code shotStart}。结果钳在本镜 {@code [shotStart, shotEnd)}。
     */
    public static int resolveEventTime(List<VisualAction> actions, Map<String, BeatAnchor> anchors,
                                       int shotStart, int shotEnd, Integer eventRef, String beatAnchorRef,
                                       Integer fallbackMs) {
        int duration = shotEnd - shotStart;
        int time = fallbackMs == null ? shotStart : fallbackMs;
        if (eventRef != null) {
            require(eventRef >= 0 && eventRef < actions.size(),
                "音效绑定了不存在的动作下标 " + eventRef);
            time = actions.get(eventRef).timeMs();
        }
        if (beatAnchorRef != null) {
            BeatAnchor anchor = anchors.get(beatAnchorRef);
            require(anchor != null && inShot(anchor.timeMs(), shotStart, shotEnd),
                "引用的拍点不在本镜内：" + beatAnchorRef);
            time = anchor.timeMs();
        }
        if (eventRef == null && beatAnchorRef == null && time < shotStart && time + duration <= shotEnd) {
            time += shotStart;
        }
        return Math.max(shotStart, Math.min(shotEnd - 1, time));
    }

    private static boolean inShot(int timeMs, int shotStart, int shotEnd) {
        return timeMs >= shotStart && timeMs < shotEnd;
    }

    /**
     * 冻结后主张对账：导演或机抽的 {@link DisplayClaim} 必须能追到 {@link KnowledgeBrief}。
     *
     * @param recipeRoot {@code data/creative-knowledge} 一类根目录，用于读配方 {@code qualityChecks}；不存在则跳过 recipe 硬规则
     */
    public static void validateDisplayClaims(KnowledgeBrief knowledge, Storyboard storyboard, java.nio.file.Path recipeRoot) {
        var facts = index(knowledge.facts(), Fact::id, "KnowledgeBrief.facts");
        var evidence = index(knowledge.evidence(), Evidence::id, "KnowledgeBrief.evidence");
        var shots = index(storyboard.shots(), ShotPlan::shotId, "Storyboard.shots");
        List<String> knownTexts = frozenKnowledgeTexts(knowledge);
        String frozenKnowledge = String.join("\n", knownTexts);
        Map<String, DisplayClaim> claimsById = new HashMap<>();
        for (DisplayClaim claim : storyboard.displayClaims()) {
            String where = "DisplayClaim " + claim.claimId();
            require(token(claim.claimId()), where + ": claimId 非法");
            require(claimsById.putIfAbsent(claim.claimId(), claim) == null, where + ": claimId 重复");
            require(shots.containsKey(claim.shotId()), where + ": 未知镜头 " + claim.shotId());
            require(text(claim.literal()), where + ": literal 为空");
            require(claimKindValid(claim.kind()), where + ": kind 非法 " + claim.kind());
            refsOptional(claim.evidenceIds(), evidence, where + ".evidenceIds");
            refsOptional(claim.factRefs(), facts, where + ".factRefs");
            switch (claim.kind()) {
                case DisplayClaim.KIND_CAPTION_YEAR -> require(frozenKnowledge.contains(yearToken(claim.literal())),
                    where + ": 年份主张未出现在冻结知识里 " + claim.literal());
                case DisplayClaim.KIND_CAPTION_NUMBER -> {
                    require(!claim.factRefs().isEmpty(), where + ": 数字主张缺少 factRefs");
                    require(literalBackedByFacts(claim, facts), where + ": 数字主张与 factRefs 不一致 " + claim.literal());
                }
                case DisplayClaim.KIND_RECIPE_READOUT -> {
                    require(!claim.factRefs().isEmpty(), where + ": 配方读数缺少 factRefs");
                    require(literalBackedByFacts(claim, facts), where + ": 读数与 factRefs 不一致 " + claim.literal());
                }
                case DisplayClaim.KIND_CAPTION_QUOTE -> {
                    if (!claim.factRefs().isEmpty()) {
                        require(literalQuotedInFacts(claim, facts), where + ": 引用与事实不符");
                    }
                }
                default -> { }
            }
        }
        for (ShotPlan shot : storyboard.shots()) {
            if (!shotNeedsRecipeReadout(shot, recipeRoot)) {
                continue;
            }
            boolean bound = storyboard.displayClaims().stream()
                .anyMatch(c -> DisplayClaim.KIND_RECIPE_READOUT.equals(c.kind())
                    && shot.shotId().equals(c.shotId()) && !c.factRefs().isEmpty());
            require(bound, "Storyboard." + shot.shotId() + ": number-counter 终值须有 recipe_readout 且绑定 factRefs");
        }
    }

    /** V1：从字幕机抽年份与百分数/小数主张，供导演未输出 displayClaims 时补齐。 */
    public static List<DisplayClaim> inferDisplayClaims(KnowledgeBrief knowledge, Storyboard storyboard) {
        var facts = index(knowledge.facts(), Fact::id, "KnowledgeBrief.facts");
        List<DisplayClaim> claims = new ArrayList<>();
        int seq = 0;
        for (ShotPlan shot : storyboard.shots()) {
            var year = YEAR.matcher(shot.caption());
            while (year.find()) {
                String literal = year.group(1);
                claims.add(new DisplayClaim("c" + (++seq), shot.shotId(), DisplayClaim.KIND_CAPTION_YEAR, literal,
                    factRefsForYear(literal, facts), List.of()));
            }
            var number = NUMBER_CLAIM.matcher(shot.caption());
            while (number.find()) {
                String literal = number.group(1).replace(" ", "");
                List<String> refs = factRefsForLiteral(literal, facts);
                if (!refs.isEmpty()) {
                    claims.add(new DisplayClaim("c" + (++seq), shot.shotId(), DisplayClaim.KIND_CAPTION_NUMBER, literal,
                        refs, List.of()));
                }
            }
        }
        return List.copyOf(claims);
    }

    private static List<String> frozenKnowledgeTexts(KnowledgeBrief knowledge) {
        List<String> knownTexts = new ArrayList<>(List.of(knowledge.topic(), knowledge.coreQuestion(), knowledge.coreThesis()));
        knowledge.facts().forEach(fact -> knownTexts.add(fact.statement()));
        knowledge.evidence().forEach(item -> {
            knownTexts.add(item.source());
            knownTexts.add(item.excerpt());
        });
        return knownTexts;
    }

    private static java.nio.file.Path defaultRecipeRoot() {
        return java.nio.file.Path.of("data/creative-knowledge").toAbsolutePath().normalize();
    }

    private static boolean claimKindValid(String kind) {
        return DisplayClaim.KIND_CAPTION_NUMBER.equals(kind) || DisplayClaim.KIND_CAPTION_YEAR.equals(kind)
            || DisplayClaim.KIND_CAPTION_QUOTE.equals(kind) || DisplayClaim.KIND_RECIPE_READOUT.equals(kind);
    }

    private static String yearToken(String literal) {
        var m = YEAR.matcher(literal);
        return m.find() ? m.group(1) : literal;
    }

    private static boolean literalBackedByFacts(DisplayClaim claim, Map<String, Fact> facts) {
        String norm = normalizeLiteral(claim.literal());
        for (String ref : claim.factRefs()) {
            Fact fact = facts.get(ref);
            if (fact != null && normalizeLiteral(fact.statement()).contains(norm)) {
                return true;
            }
        }
        return false;
    }

    private static boolean literalQuotedInFacts(DisplayClaim claim, Map<String, Fact> facts) {
        String literal = claim.literal().strip();
        for (String ref : claim.factRefs()) {
            Fact fact = facts.get(ref);
            if (fact != null && fact.statement().contains(literal)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeLiteral(String value) {
        return value == null ? "" : value.replace(" ", "").toLowerCase(java.util.Locale.ROOT);
    }

    private static List<String> factRefsForYear(String year, Map<String, Fact> facts) {
        return facts.entrySet().stream().filter(e -> e.getValue().statement().contains(year)).map(Map.Entry::getKey).toList();
    }

    private static List<String> factRefsForLiteral(String literal, Map<String, Fact> facts) {
        String norm = normalizeLiteral(literal);
        return facts.entrySet().stream().filter(e -> normalizeLiteral(e.getValue().statement()).contains(norm))
            .map(Map.Entry::getKey).toList();
    }

    private static boolean shotNeedsRecipeReadout(ShotPlan shot, java.nio.file.Path recipeRoot) {
        for (String ref : shot.recipeRefs()) {
            if (!ref.startsWith("recipes/")) {
                continue;
            }
            String name = ref.substring("recipes/".length());
            java.nio.file.Path json = recipeRoot.resolve("recipes").resolve(name).resolve("recipe.json");
            if (!java.nio.file.Files.isRegularFile(json)) {
                continue;
            }
            try {
                JsonNode meta = JSON.readTree(java.nio.file.Files.readString(json));
                boolean counter = "number-counter".equals(meta.path("recipeId").asString());
                boolean check = false;
                for (JsonNode item : meta.path("qualityChecks")) {
                    if ("count_reaches_target".equals(item.asString())) {
                        check = true;
                        break;
                    }
                }
                if (counter && check) {
                    return true;
                }
            } catch (Exception e) {
                log.warn("配方元数据只读失败 ref={}：{}", ref, e.getMessage());
            }
        }
        return false;
    }

    /**
     * 情绪曲线体检：按拍序检查强度的形状，返回人读的警告，不抛错。
     *
     * <p>全部拍都没有 {@code intensity}（旧产物，或导演没给）返回空，等于不启用。每条警告写明哪条规则、
     * 哪几拍、为什么，方便从日志直接定位。规则：拍数至少 3；最高点不在第一拍且落在拍序后 40%；
     * 末拍不高于最高点一半（沉淀）；最大减最小至少 0.4（有起伏）。
     *
     * @param beats 叙事拍，顺序即叙事顺序
     * @return 警告列表，曲线健康时为空
     */
    public static List<String> arcWarnings(List<StoryBeat> beats) {
        long given = beats.stream().filter(beat -> beat.intensity() != null).count();
        if (given == 0) {
            return List.of();
        }
        if (given < beats.size()) {
            return List.of("情绪曲线[缺强度]：拍 " + beats.stream().filter(beat -> beat.intensity() == null)
                .map(StoryBeat::id).toList() + " 没有 intensity，曲线画不完整");
        }
        var outOfRange = beats.stream().filter(beat -> !Double.isFinite(beat.intensity())
            || beat.intensity() < 0 || beat.intensity() > 1).map(StoryBeat::id).toList();
        if (!outOfRange.isEmpty()) {
            return List.of("情绪曲线[越界]：拍 " + outOfRange + " 的强度不在 0 到 1 之间");
        }
        int count = beats.size();
        if (count < 3) {
            return List.of("情绪曲线[拍数]：只有 " + count + " 拍，画不出起伏，至少要 3 拍");
        }
        int peak = 0;
        double min = beats.getFirst().intensity();
        for (int i = 1; i < count; i++) {
            peak = beats.get(i).intensity() > beats.get(peak).intensity() ? i : peak;
            min = Math.min(min, beats.get(i).intensity());
        }
        double max = beats.get(peak).intensity();
        StoryBeat peakBeat = beats.get(peak);
        StoryBeat lastBeat = beats.getLast();
        List<String> warnings = new ArrayList<>();
        if (peak == 0) {
            warnings.add("情绪曲线[高潮位置]：最高点在第一拍 " + peakBeat.id() + "，开场就顶格，后面无处可去");
        } else if ((double) peak / (count - 1) < 0.6) {
            warnings.add("情绪曲线[高潮位置]：最高点在第 " + (peak + 1) + "/" + count + " 拍 " + peakBeat.id()
                + "，落在全片前半，高潮应在拍序后 40%");
        }
        if (lastBeat.intensity() > max / 2) {
            warnings.add("情绪曲线[收束]：末拍 " + lastBeat.id() + " 强度 " + lastBeat.intensity()
                + " 高于最高点 " + max + " 的一半，没有沉淀就结束");
        }
        if (max - min < 0.4) {
            warnings.add("情绪曲线[振幅]：最高 " + max + "、最低 " + min + "，起伏不足 0.4，整片强度一个样");
        }
        return List.copyOf(warnings);
    }

    /**
     * 新拍字段（beatType/loopBack/shareTrigger）的硬门，按字段 presence 启用，不按 schema 版本。
     *
     * <p>兼容规则：所有拍的新字段都缺省（null 或空白）= 旧冻结产物，直接返回，判定与改造前一致；
     * 只要有一拍带了任一新字段，就整片启用新门：
     * <ul>
     *   <li>{@code beatType} 非空时必须在 {@link StoryBeat#BEAT_TYPES} 白名单内；</li>
     *   <li>{@code loopBack} 非空时必须回指一个更早出现的拍 id，不能自指或前指；</li>
     *   <li>{@code shareTrigger} 非空时必须是非空白文案，不能只给个空壳字段。</li>
     * </ul>
     *
     * @param beats 叙事拍，顺序即叙事顺序
     */
    public static void validateBeatEndpoints(List<StoryBeat> beats) {
        boolean decorated = beats.stream().anyMatch(beat ->
            text(beat.beatType()) || text(beat.loopBack()) || text(beat.shareTrigger()));
        if (!decorated) {
            return;
        }
        Map<String, Integer> order = new HashMap<>();
        for (int i = 0; i < beats.size(); i++) {
            order.put(beats.get(i).id(), i);
        }
        for (StoryBeat beat : beats) {
            if (text(beat.beatType())) {
                require(StoryBeat.BEAT_TYPES.contains(beat.beatType()),
                    "StoryBeat." + beat.id() + ": beatType 不在白名单 " + StoryBeat.BEAT_TYPES + " 内，当前 " + beat.beatType());
            }
            if (text(beat.loopBack())) {
                Integer target = order.get(beat.loopBack());
                require(target != null && target < order.get(beat.id()),
                    "StoryBeat." + beat.id() + ": loopBack 必须回指更早出现的拍 id，当前指向 " + beat.loopBack());
            }
            if (beat.shareTrigger() != null && !text(beat.shareTrigger())) {
                require(false, "StoryBeat." + beat.id() + ": shareTrigger 不能是空白文案");
            }
        }
    }

    /**
     * 并排比构图判据：文字里能读出左右/并排/对照/两侧之类的对照关系。
     *
     * @param composition 构图文字，可为 null
     * @return true 表示能读出两个可比较主体
     */
    public static boolean describesSideBySide(String composition) {
        return composition != null && SIDE_BY_SIDE.matcher(composition).find();
    }

    /**
     * 新分镜须在开场取样窗口内留出动作证据；旧冻结分镜仍可按实际可见部分回放。
     *
     * <p>开场边界镜（起点已在截止点前不足一个证据窗口）不参与本项：它在 12s 内只剩不到
     * {@link #ACTION_EVIDENCE_MS}，任何动作都必然落在开场后；把它当开场镜只会要求
     * 「动作在镜头开始前发生」。这类镜头交给开场后的正常审片，不再按开场动作判死。
     *
     * <p>跨过截止点的长镜头只要求窗口内至少有一个可见动作结果，不要求整镜所有动作都挤进
     * 12s：真跑 math 里 s4 从 9.3s 开始、第三段动作在 12.8s，前两段已经给了开场证据，
     * 按「所有动作」判会把正常的长镜头每轮打回。
     */
    public static void validateOpeningActions(Storyboard storyboard) {
        for (ShotPlan shot : storyboard.shots()) {
            if (shot.startMs() >= OPENING_MS - ACTION_EVIDENCE_MS) {
                break;
            }
            int latest = Math.min(shot.endMs(), OPENING_MS) - ACTION_EVIDENCE_MS;
            boolean evidenced = false;
            for (VisualAction action : shot.actions()) {
                if (action == shot.actions().getLast() && isHoldAction(action)) {
                    continue;
                }
                // 入场/就位只是把主体放上画面，不是“动作结果”；不能拿它给晚到的知识变化作证。
                if (SETUP_ACTION.matcher(action.description()).find()) {
                    continue;
                }
                if (action.timeMs() <= latest) {
                    evidenced = true;
                    continue;
                }
                require(evidenced, "Storyboard." + shot.shotId() + ": 开场动作「"
                    + action.description() + "」开始于 " + action.timeMs() + "ms，最迟须在 " + latest
                    + "ms 开始以留出 " + ACTION_EVIDENCE_MS + "ms 展示结果；需要晚揭示则移到开场后的镜头");
                break;
            }
        }
    }

    /** 可短暂停留的末段状态，与必须呈现结果的主体动作区分。 */
    public static boolean isHoldAction(VisualAction action) {
        return WAIT_BEAT.matcher(action.description()).matches() && !MAJOR_CHANGE.matcher(action.description()).matches();
    }

    /**
     * 动作表与时间线口径：悬置/等待之后不得再排主变化；mystery 开场镜 actions 条数上限。
     * Golden math/psychology 真跑里「等待选择」与审片「要持续动」矛盾的契约侧收口。
     */
    private static void validateShotActions(ShotPlan shot, String storyGrammar, String where) {
        if ("mystery".equals(storyGrammar) && "s1".equals(shot.shotId()) && shot.startMs() == 0) {
            require(shot.actions().size() <= 3,
                where + ": mystery 开场镜 actions 超过 3 项，应合并为入场、一次提问动作、可选悬置");
        }
        for (VisualAction wait : shot.actions()) {
            if (!WAIT_BEAT.matcher(wait.description()).matches()) {
                continue;
            }
            int waitAt = wait.timeMs();
            for (VisualAction other : shot.actions()) {
                if (other == wait) {
                    continue;
                }
                if (REPLAY_MONTAGE.matcher(other.description()).matches()) {
                    continue;
                }
                if (MAJOR_CHANGE.matcher(other.description()).matches() && other.timeMs() >= waitAt) {
                    require(false, where + ": 已声明「" + wait.description() + "」（" + waitAt
                        + "ms）后，不得再写主变化「" + other.description() + "」（" + other.timeMs() + "ms）");
                }
            }
        }
    }

    /**
     * composition 里承诺会动的元素必须在 actions 有动作兑现：s3 类缺口让审片要求画面做计划里没有的动作，
     * 镜头怎么补都过不了。旧冻结产物（无 storyGrammarId）跳过，避免恢复旧计划被新规则判死。
     */
    private static void validateCompositionCoverage(ShotPlan shot, String storyGrammar, String where) {
        if (storyGrammar == null) {
            return;
        }
        for (String clause : shot.composition().split("[，。、；：,;]")) {
            String head = uncoveredMotionHead(clause, shot.actions());
            require(head == null, where + ": composition 承诺「" + head + "」会动，但 actions 没有对应动作"
                + "——把该元素的动作写进 actions，或从 composition 删掉这个承诺");
        }
    }

    /**
     * composition 里承诺了动作、但 actions 没有兑现的分句：删掉分句，把整片退回重排降为自动修复。
     * 全部分句都被删时返回原文——真无动作的构图交给契约兜底，而不是清成空串。
     *
     * @param composition 镜头构图
     * @param actions     该镜动作
     * @return 去掉未兑现分句后的构图；没有可修的分句时原样返回
     */
    public static String stripUncoveredMotion(String composition, List<VisualAction> actions) {
        if (composition == null || composition.isBlank()) {
            return composition;
        }
        List<String> kept = new java.util.ArrayList<>();
        for (String clause : composition.split("[，。、；：,;]")) {
            if (clause.isBlank() || uncoveredMotionHead(clause, actions) == null) {
                if (!clause.isBlank()) {
                    kept.add(clause.strip());
                }
            }
        }
        return kept.isEmpty() ? composition : String.join("，", kept);
    }

    /**
     * 该分句承诺的动作在 actions 里找不到兑现证据时返回元素线索（head），否则返回 null。
     * null 也包括「不是动作承诺」的分句：无动作动词、否定词开头、布局留白、天空 establishing。
     */
    private static String uncoveredMotionHead(String clause, List<VisualAction> actions) {
        int verb = -1;
        String verbWord = null;
        for (String candidate : MOTION_VERBS) {
            int at = clause.indexOf(candidate);
            if (at >= 0 && (verb < 0 || at < verb)) {
                verb = at;
                verbWord = candidate;
            }
        }
        if (verb < 0) {
            return null;
        }
        // 否定/停驻式描述（「纸柱尚未堆叠」「读数带停住不再增长」）是静态铺垫，不是动作承诺。
        String beforeVerb = clause.substring(0, verb);
        if (beforeVerb.endsWith("尚未") || beforeVerb.endsWith("还没") || beforeVerb.endsWith("没有")
            || beforeVerb.endsWith("未") || beforeVerb.endsWith("不") || beforeVerb.contains("停住")
            || beforeVerb.contains("停止") || beforeVerb.contains("不再") || beforeVerb.contains("静止")
            || beforeVerb.contains("保持")) {
            return null;
        }
        // 构图留白（「右侧留出对折空间」）是布局说明；对折/加厚出现在此只描述静态态，不算动作承诺。
        if (beforeVerb.contains("留出") || clause.contains("落位空间") || clause.contains("留白")) {
            return null;
        }
        // 天空/大底establishing 分句里的「亮起/落下」等子串误匹配（如「天空下」），不算本镜动作承诺。
        if ((clause.startsWith("浅灰天空") || clause.startsWith("深灰天空") || clause.startsWith("夜空"))
            && verb > 0) {
            return null;
        }
        // 动词在分句开头（「翻倍台阶已叠成矮塔」「生长出层叠」）：主语是动词之后的名词短语，
        // 或延续上一分句的主语——取动词后 2 字作为元素线索核对 actions。
        String head;
        if (verb == 0) {
            head = clause.length() > verbWord.length() + 2
                ? clause.substring(verbWord.length(), verbWord.length() + 2) : clause;
        } else {
            head = clause.substring(0, verb)
                .split("(在|从|向|往|至|到|由|被|把|让|和|与)", 2)[0].strip();
        }
        if (head.length() < 2) {
            return null;
        }
        String front = head.substring(0, 2);
        String back = head.substring(head.length() - 2);
        boolean covered = actions.stream().anyMatch(action -> action.description() != null
            && (action.description().contains(head) || action.description().contains(front)
                || action.description().contains(back)));
        return covered ? null : head;
    }

    private static boolean inShot(int time, ShotPlan shot) {
        return time >= shot.startMs() && time < shot.endMs();
    }

    private static <T> Map<String, T> index(List<T> values, Function<T, String> id, String where) {
        require(!values.isEmpty(), where + ": 列表为空");
        Map<String, T> index = new HashMap<>();
        for (T value : values) {
            String key = id.apply(value);
            require(token(key) && index.putIfAbsent(key, value) == null, where + ": 非法或重复标识 " + key);
        }
        return index;
    }

    private static void refsOptional(List<String> refs, Map<String, ?> index, String where) {
        for (String ref : refs) {
            require(index.containsKey(ref), where + ": 未知引用 " + ref);
        }
    }

    private static void refs(List<String> refs, Map<String, ?> index, String where) {
        require(!refs.isEmpty(), where + ": 缺少引用");
        for (String ref : refs) {
            require(index.containsKey(ref), where + ": 未知引用 " + ref);
        }
    }

    /**
     * 只看视觉圣经自身的体检：世界字段齐全，且前景/强调色与底色的对比度够用。
     *
     * <p>世界由导演自由配色，模型很容易给出「深底 + 深蓝前景」这种组合（实测出现过 #05070A 配 #3A4A5A）。
     * 这样的世界一定过不了渲染期的 contrast_aa_failure，要到六个镜头的返工预算烧完才暴露；
     * 在计划阶段按 WCAG 判掉，一次重试就能改回来。
     *
     * @param visual 视觉圣经
     */
    public static void validateVisual(VisualBible visual) {
        var worlds = index(visual.worlds(), World::id, "VisualBible.worlds");
        for (World world : visual.worlds()) {
            require(text(world.name()) && text(world.lighting()) && text(world.material()) && text(world.mood())
                && hexColors(world.palette()) == 3,
                "VisualBible.worlds." + world.id() + ": 世界缺少名称、光、材质、情绪，或色板不是三个 #RRGGBB");
            var colors = HEX.matcher(world.palette()).results().limit(3)
                .map(result -> Integer.parseInt(result.group().substring(1), 16)).toList();
            require(contrast(colors.get(0), colors.get(1)) >= 4.5,
                "VisualBible.worlds." + world.id() + ": 前景与底色对比度不足 4.5:1，画面上的字会读不清");
            require(contrast(colors.get(0), colors.get(2)) >= 3.0,
                "VisualBible.worlds." + world.id() + ": 强调色与底色对比度不足 3:1，强调会糊进背景");
        }
        // 母题的画法就是分镜要复刻的样板：画法或状态序列缺失，注入给镜头的约束就是空话。
        for (Motif motif : visual.motifs()) {
            require(text(motif.id()) && text(motif.name()) && text(motif.drawing()) && !motif.states().isEmpty(),
                "VisualBible.motifs." + motif.id() + ": 母题缺少名称、画法或状态序列");
        }
    }

    /** WCAG 相对亮度。 */
    private static double luminance(int rgb) {
        double[] channel = new double[3];
        for (int i = 0; i < 3; i++) {
            double value = ((rgb >> (16 - i * 8)) & 0xff) / 255.0;
            channel[i] = value <= 0.03928 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * channel[0] + 0.7152 * channel[1] + 0.0722 * channel[2];
    }

    /** 两个 #RRGGBB 的 WCAG 对比度；给配色修正用。 */
    public static double contrastHex(String first, String second) {
        return contrast(Integer.parseInt(first.substring(1), 16), Integer.parseInt(second.substring(1), 16));
    }

    /** WCAG 对比度，1:1 到 21:1。 */
    private static double contrast(int first, int second) {
        double a = luminance(first);
        double b = luminance(second);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    private static boolean text(String value) { return value != null && !value.isBlank(); }
    private static boolean scoreRange(int value) { return value >= 0 && value <= 5; }
    private static boolean fraction(double value) { return value >= 0 && value <= 1; }
    private static boolean token(String value) { return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}"); }

    /** 色板里能数出几个 {@code #RRGGBB}；三个才算给了背景、前景、强调。 */
    private static int hexColors(String palette) {
        return palette == null ? 0 : (int) HEX.matcher(palette).results().count();
    }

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
    public static String readableCaption(String caption, int durationMs) {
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
    public static String fitCaptionToShot(String caption, int durationMs) {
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
    public static List<ShotPlan> mergeShortShots(List<ShotPlan> shots) {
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
                    previous.scene(), previous.motifRefs(), previous.visualMethod()));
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
    static List<ShotPlan> rechainTimeline(List<ShotPlan> shots) {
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
            shot.world(), shot.scene(), shot.motifRefs(), shot.visualMethod());
    }

    private static ShotPlan extendEnd(ShotPlan shot, int endMs) {
        return new ShotPlan(shot.shotId(), shot.startMs(), endMs, shot.narrativePurpose(),
            shot.evidenceRefs(), shot.storyBeatRefs(), shot.caption(), shot.composition(), shot.actions(),
            shot.cameraMove(), shot.transitionOut(), shot.soundCues(), shot.recipeRefs(), shot.assetRefs(),
            shot.world(), shot.scene(), shot.motifRefs(), shot.visualMethod());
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
            shot.visualMethod()));
        return true;
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new HeronBusinessException(409, "creative_contract_invalid", message);
        }
    }
}
