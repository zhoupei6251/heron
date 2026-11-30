package org.dromara.heron.domain;

import cn.hutool.crypto.digest.DigestUtil;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** 创意产物的不可变边界；所有时刻均为成片坐标系内的整数毫秒。 */
public final class CreativeContracts {

    public static final String VIBE_MODE = "vibe-knowledge/1";
    private static final int SCHEMA_VERSION = 1;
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

    /** 叙事节奏独立于镜头；一个叙事拍可以由多镜共同表达。 */
    public record CreativeBrief(String hook, String misconception, String revelation, String narrativeStrategy,
                                   String visualMetaphor, String endingIdea, int durationMs, List<StoryBeat> storyBeats,
                                   String narrationReason) {
        public CreativeBrief { storyBeats = List.copyOf(storyBeats); }

        /** 旁白是例外：必须给出理由才算导演申请。 */
        public boolean voiceRequired() {
            return narrationReason != null && !narrationReason.isBlank();
        }
    }

    public record StoryBeat(String id, String purpose, String audienceEmotion) { }

    /** 片级视觉方向，不绑定题材或线级皮肤。 */
    public record VisualBible(String artDirection, List<String> visualMotifs, String palette, String typography,
                                 String materials, String lighting, String camera, String motion, String layout,
                                 String continuityRules) {
        public VisualBible { visualMotifs = List.copyOf(visualMotifs); }
    }

    /** 测量结果与音乐授权同件冻结；授权范围不可从曲名推断。 */
    public record MusicMap(String musicAssetId, String source, String license, String useScope, double bpm,
                              int durationMs, List<MusicSection> sections, List<BeatAnchor> beatAnchors,
                              List<EnergyPoint> energyCurve) {
        public MusicMap {
            sections = List.copyOf(sections);
            beatAnchors = List.copyOf(beatAnchors);
            energyCurve = List.copyOf(energyCurve);
        }
    }

    public record MusicSection(String label, int startMs, int endMs) { }
    public record BeatAnchor(String id, int timeMs, double strength) { }
    public record EnergyPoint(int timeMs, double energy) { }
    public record SoundCuePlan(int timeMs, String assetRef) { }

    /** 音频例外必须带依据；V1 默认无旁白。 */
    public record VideoSpec(int width, int height, int fps, String audioMode, String narrationReason) {
        public static final VideoSpec VERTICAL_NO_VOICE = new VideoSpec(1080, 1920, 30, "NO_VOICE", null);
    }

    /** 分镜描述意图，镜头代码和成片不写回该契约。 */
    public record Storyboard(VideoSpec videoSpec, List<ShotPlan> shots) {
        public Storyboard { shots = List.copyOf(shots); }
    }

    public record ShotPlan(String shotId, int startMs, int endMs, String narrativePurpose, List<String> evidenceRefs,
                              List<String> storyBeatRefs, String caption, String composition, List<VisualAction> actions,
                              String cameraMove, String transitionOut, List<SoundCuePlan> soundCues,
                              List<String> recipeRefs, List<String> assetRefs) {
        public ShotPlan {
            evidenceRefs = List.copyOf(evidenceRefs);
            storyBeatRefs = List.copyOf(storyBeatRefs);
            actions = List.copyOf(actions);
            soundCues = List.copyOf(soundCues);
            recipeRefs = List.copyOf(recipeRefs);
            assetRefs = List.copyOf(assetRefs);
        }
    }

    public record VisualAction(int timeMs, String description, String beatAnchorRef) { }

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

    /** 质量裁决与问题位置，不能把分数直接当成发布许可。 */
    public record QualityReport(String targetId, String qualityType, Verdict verdict, Double score,
                                   List<QualityFinding> findings, List<String> repairTargets) {
        public QualityReport {
            findings = List.copyOf(findings);
            repairTargets = List.copyOf(repairTargets);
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

    /** 验证导演输入的引用闭合、字幕与视听时轴边界；外部素材在物化阶段另行验证。 */
    public static void validate(KnowledgeBrief knowledge, CreativeBrief brief, VisualBible visual, MusicMap music,
                                Storyboard storyboard) {
        validateKnowledge(knowledge);
        var facts = index(knowledge.facts(), Fact::id, "KnowledgeBrief.facts");
        var story = index(brief.storyBeats(), StoryBeat::id, "CreativeBrief.storyBeats");
        require(text(brief.hook()) && text(brief.revelation()) && text(brief.narrativeStrategy()) && text(brief.visualMetaphor())
            && text(brief.endingIdea()), "CreativeBrief: 缺少开场、揭示、叙事、母题或结尾");
        story.values().forEach(beat -> require(text(beat.purpose()) && text(beat.audienceEmotion()), "叙事拍为空：" + beat.id()));
        require(text(visual.artDirection()) && !visual.visualMotifs().isEmpty() && visual.visualMotifs().stream().allMatch(CreativeContracts::text)
            && text(visual.palette()) && text(visual.typography()) && text(visual.motion()) && text(visual.layout())
            && text(visual.continuityRules()), "VisualBible: 缺少母题、风格、运动或安全区");
        int duration = brief.durationMs();
        require(duration >= 60_000 && duration <= 90_000 && duration == music.durationMs(), "MusicMap: 音乐与成片时长不一致或不在 60–90 秒");
        require(text(music.musicAssetId()) && text(music.source()) && text(music.license()) && text(music.useScope())
            && Double.isFinite(music.bpm()) && music.bpm() > 0, "MusicMap: 缺少音乐来源、使用范围或实测节拍");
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
        require(spec != null && spec.width() == 1080 && spec.height() == 1920 && spec.fps() == 30
            && ("NO_VOICE".equals(spec.audioMode()) || "VOICE".equals(spec.audioMode()) && text(spec.narrationReason())),
            "Storyboard: 规格或旁白例外非法");
        index(storyboard.shots(), ShotPlan::shotId, "Storyboard.shots");
        require(storyboard.shots().size() <= 30, "Storyboard: 镜头数超过预算 30");
        int end = 0;
        boolean cited = false;
        for (ShotPlan shot : storyboard.shots()) {
            String where = "Storyboard." + shot.shotId();
            require(shot.startMs() == end && shot.endMs() > end && shot.endMs() <= duration, where + ": 镜头时间轴断裂或越界");
            require(text(shot.narrativePurpose()) && text(shot.caption()) && shot.caption().length() <= 80
                && shot.caption().chars().noneMatch(Character::isISOControl) && !shot.caption().contains("-->")
                && text(shot.composition()) && text(shot.cameraMove()) && text(shot.transitionOut()) && !shot.actions().isEmpty(), where + ": 镜头内容不完整或字幕非法");
            require(shot.endMs() - shot.startMs() >= 1000 && shot.soundCues().size() <= 2, where + ": 镜头过短或音效超限");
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
            for (SoundCuePlan cue : shot.soundCues()) {
                require(inShot(cue.timeMs(), shot) && token(cue.assetRef()), where + ": 音效越界或素材标识不合法");
            }
            end = shot.endMs();
        }
        require(end == duration, "Storyboard: 镜头未覆盖全片");
        require(cited, "Storyboard: 全片没有任何事实引用");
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

    private static boolean text(String value) { return value != null && !value.isBlank(); }
    private static boolean fraction(double value) { return value >= 0 && value <= 1; }
    private static boolean token(String value) { return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}"); }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new HeronBusinessException(409, "creative_contract_invalid", message);
        }
    }
}
