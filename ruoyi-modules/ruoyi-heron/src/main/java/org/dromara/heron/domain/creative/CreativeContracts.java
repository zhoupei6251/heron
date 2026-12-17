package org.dromara.heron.domain.creative;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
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

import static org.dromara.heron.domain.creative.CreativeShotTiming.CAPTION_CHARS_PER_SECOND;
import static org.dromara.heron.domain.creative.CreativeShotTiming.CAPTION_LEAD_MS;

/** 创意产物的不可变边界；所有时刻均为成片坐标系内的整数毫秒。 */
@Slf4j
public final class CreativeContracts {

    public static final String VIBE_MODE = "vibe-knowledge/1";
    /** 开场审片只取这一段，分镜必须在同一个截止点前演完开场动作。 */
    public static final int OPENING_MS = 12_000;
    /** 给可见动作展开和取样留出的最短时间。 */
    public static final int ACTION_EVIDENCE_MS = 400;
    private static final int SCHEMA_VERSION = 1;
    /** 分镜切点与音乐拍点的容差；超过它就不算卡在拍上。 */
    private static final int CUT_TOLERANCE_MS = 120;
    /** 换场与小节线的容差：一帧（30fps ≈ 33.3ms，向上取 34ms）。 */
    private static final int DOWNBEAT_TOLERANCE_MS = 34;
    /** 字幕里的四位年份；前后不能紧邻数字，避免把更长的数字串截成年份。 */
    private static final java.util.regex.Pattern YEAR = java.util.regex.Pattern.compile("(?<!\\d)((?:19|20)\\d{2})(?!\\d)");
    /** 百分数与小数：上屏即主张，必须有冻结出处；裸整数不算。 */
    private static final java.util.regex.Pattern NUMBER_CLAIM =
        java.util.regex.Pattern.compile("(?<![\\d.])(\\d+(?:\\.\\d+)?\\s*%|\\d+\\.\\d+)(?![\\d%])");
    private static final java.util.regex.Pattern HEX = java.util.regex.Pattern.compile("#[0-9a-fA-F]{6}\\b");
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();

    /** 八种叙事语法白名单：导演必须从其中选一；兑现程度由整片审片按最小承诺抽查，不单独计维度。 */
    public static final Set<String> STORY_GRAMMARS = Set.of("mystery", "dilemma", "mechanism", "story-journey",
        "challenge", "investigation", "comparison", "scale-journey");
    /** 进入导演阶段的最低钩子分；低于它的片子先重写，不烧渲染和审片。 */
    public static final int HOOK_MIN_TOTAL = 18;

    private CreativeContracts() { }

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
        HookScore score = plan.score();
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
        validate(knowledge, brief, visual, music, storyboard, null);
    }

    /**
     * 同上，另带实测音轨。
     *
     * <p>讲解模式下切点由声音决定：字幕就是语气句原文，长度已被讲解稿契约限制；镜头贴句切，
     * 不会正好落在音乐拍点或小节线上。所以两条音乐驱动硬校验在这里不适用，改为要求镜头起点落在句起点上。
     */
    public static void validate(KnowledgeBrief knowledge, CreativeBrief brief, VisualBible visual, MusicMap music,
                                Storyboard storyboard, VoiceTrack voice) {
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
            if (voice != null) {
                require(voice.startsLine(shot.startMs()),
                    where + ": 讲解模式的镜头起点必须落在句起点上（" + shot.startMs() + "ms）");
            }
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
            // 无旁白时字幕是唯一叙事通道：读不完的字幕等于没有信息。讲解模式的字幕跟着语音走，不受此限。
            if (voice == null) {
                int readMs = CAPTION_LEAD_MS + (int) Math.ceil(shot.caption().length() * 1000.0 / CAPTION_CHARS_PER_SECOND);
                require(shot.endMs() - shot.startMs() >= readMs,
                    where + ": 字幕阅读时间不足（" + shot.caption().length() + " 字需 " + readMs + "ms）");
            }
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
            CreativeActionRules.validateShotActions(shot, brief.storyGrammarId(), where);
            CreativeActionRules.validateCompositionCoverage(shot, brief.storyGrammarId(), where);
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
        // 音乐驱动不能只写在案上；讲解模式的切点由配音决定，这两项让位给句起点。
        if (voice == null) {
            validateMusicAlignment(music, storyboard);
        }
        require(cited, "Storyboard: 全片没有任何事实引用");
        validateDisplayClaims(knowledge, storyboard, defaultRecipeRoot());
    }

    /**
     * 文本里的年份、百分数、小数，只要没有原样出现在冻结知识里就返回一份清单。
     *
     * <p>讲解稿和分镜字幕共用同一口径：上屏或念出来的数就是主张，必须能在冻结知识里找到。
     *
     * @return 未冻结的数值；空表示全部有出处
     */
    public static List<String> unfrozenClaims(KnowledgeBrief knowledge, String text) {
        String frozen = String.join("\n", frozenKnowledgeTexts(knowledge));
        List<String> missing = new ArrayList<>();
        var year = YEAR.matcher(text == null ? "" : text);
        while (year.find()) {
            if (!frozen.contains(year.group(1))) {
                missing.add(year.group(1));
            }
        }
        var claim = NUMBER_CLAIM.matcher(text == null ? "" : text);
        while (claim.find()) {
            if (!frozen.contains(claim.group(1).replace(" ", ""))) {
                missing.add(claim.group(1));
            }
        }
        return List.copyOf(missing);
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

    /** 旧版：从字幕机抽年份与百分数/小数主张，供导演未输出 displayClaims 时补齐。 */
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

    /** 判断构图是否描述了可比较的两个主体。 */
    public static boolean describesSideBySide(String composition) {
        return CreativeActionRules.describesSideBySide(composition);
    }

    /** 检查开场取样窗口内是否留有动作证据。 */
    public static void validateOpeningActions(Storyboard storyboard) {
        CreativeActionRules.validateOpeningActions(storyboard);
    }

    /** 判断动作是否仅为末段停留。 */
    public static boolean isHoldAction(VisualAction action) {
        return CreativeActionRules.isHoldAction(action);
    }

    /** 移除构图中没有动作兑现的分句，全部移除时保留原文。 */
    public static String stripUncoveredMotion(String composition, List<VisualAction> actions) {
        return CreativeActionRules.stripUncoveredMotion(composition, actions);
    }

    /** 音乐驱动不能只写在案上：至少一半切点落在拍点容差内，每个世界的首次换场落在小节线上。 */
    private static void validateMusicAlignment(MusicMap music, Storyboard storyboard) {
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
        if (music.barStartsMs().isEmpty()) {
            return;
        }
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

    /** 按镜头阅读预算截短字幕，优先在标点处断开。 */
    public static String readableCaption(String caption, int durationMs) {
        return CreativeShotTiming.readableCaption(caption, durationMs);
    }

    /** 把短镜头的字幕压到可读长度。 */
    public static String fitCaptionToShot(String caption, int durationMs) {
        return CreativeShotTiming.fitCaptionToShot(caption, durationMs);
    }

    /** 合并不足一秒的镜头并接齐时间轴。 */
    public static List<ShotPlan> mergeShortShots(List<ShotPlan> shots) {
        return CreativeShotTiming.mergeShortShots(shots);
    }

    static void require(boolean ok, String message) {
        if (!ok) {
            throw new HeronBusinessException(409, "creative_contract_invalid", message);
        }
    }
}
