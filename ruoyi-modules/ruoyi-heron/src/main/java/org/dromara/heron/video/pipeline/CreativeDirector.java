package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.creative.*;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.support.ModelJson;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.dromara.heron.video.director.VoiceScriptContract;
import org.dromara.heron.video.quality.QualityCriteria;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.dromara.heron.domain.creative.CreativeContracts.*;

/** 叙事、视觉与分镜的计费规划；对外只交付已冻结、可复核的契约。 */
@Slf4j
final class CreativeDirector {

    static final String MODE = VIBE_MODE;
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private static final String NARRATIVE = resource("/prompt/video/creative/narrative.md");
    private static final String VISUAL = resource("/prompt/video/creative/visual.md");
    private static final String STORYBOARD_TEMPLATE = resource("/prompt/video/creative/storyboard.md");
    private static final String STORYBOARD_REPAIR = resource("/prompt/video/creative/storyboard-repair.md");
    private static final String SCENE_PLAN = resource("/prompt/video/creative/scene-plan.md");
    private static final String SCENE_RULES = resource("/prompt/video/creative/scene-rules.md");
    private static final String VOICEOVER = resource("/prompt/video/creative/voiceover.md");
    /** 镜头验收单：分镜、声明式场景、镜头导演与审片共用，生成侧与审片看同一张单。 */
    private static final String SHOT_ACCEPTANCE = resource("/prompt/video/contracts/shot-acceptance.md");
    /** 完整场景提示词：固定规则 + 由注册表生成的组件段落 + 镜头验收单，登记即对模型可见。 */
    static String scenePlan() {
        return SCENE_PLAN + CreativeSceneSpec.componentPrompt() + "\n" + SCENE_RULES
            + "\n\n---\n\n" + SHOT_ACCEPTANCE;
    }

    private final OpenAiModelClient model;

    CreativeDirector(OpenAiModelClient model) {
        this.model = model;
    }


    /** 计划修复已迁至 {@link CreativePlanRepair}；门面保留原入口，待调用方迁完后移除。 */
    static List<ShotPlan> fillMissingEvidence(List<ShotPlan> shots, List<String> facts) {
        return CreativePlanRepair.fillMissingEvidence(shots, facts);
    }

    /** 计划修复已迁至 {@link CreativePlanRepair}；门面保留原入口，待调用方迁完后移除。 */
    static VisualBible readableWorlds(VisualBible visual) {
        return CreativePlanRepair.readableWorlds(visual);
    }

    record Direction(Artifact<KnowledgeBrief> knowledge, Artifact<CreativeBrief> creative) { }

    record Plan(Direction direction, Artifact<VisualBible> visual, Artifact<MusicMap> music, Artifact<Storyboard> storyboard) { }

    /** 事实先于第一次模型调用冻结，不能把模型产出的句子反写成证据。 */
    Direction brief(ProductionRunVo run, KnowledgeBrief knowledge) {
        return brief(run, knowledge, null, List.of());
    }

    /** 兼容既有调用：不带参考卡货架，方向候选的参考卡组合留空。 */
    Direction brief(ProductionRunVo run, KnowledgeBrief knowledge, String narrationMode) {
        return brief(run, knowledge, narrationMode, List.of());
    }

    /**
     * @param narrationMode 音轨表达方式；非空时随输入告诉叙事模型这条片是讲解、纯配乐，还是由它按题材选（auto），
     *                      讲解的钩子与节拍要按「说出来」设计，而不是按「看字幕」设计
     * @param recipes       参考卡货架摘要；非空时随输入给叙事模型，方向候选的参考卡组合才选得动真实卡 id
     */
    Direction brief(ProductionRunVo run, KnowledgeBrief knowledge, String narrationMode, List<RecipeCard> recipes) {
        validateKnowledge(knowledge);
        var frozen = freeze("KnowledgeBrief", knowledge, run.inputJson(), List.of());
        var root = JSON.readTree(run.inputJson());
        var hints = root.path("productionBrief").path("expressionHints");
        boolean hasHints = hints.isObject() && !hints.isEmpty();
        Map<String, Object> wrapped = new java.util.LinkedHashMap<>();
        wrapped.put("knowledge", knowledge);
        // 编辑意图：人工给的主题角度或自动线编辑的一句话判断。叙事的变化句与钩子要落在它上面，
        // 而不是从素材里另挑一个有趣的点。只有冻结输入里真有意图时才写键，旧输入逐字节不变。
        Map<String, String> editorial = editorialIntent(root.path("editorial"));
        if (!editorial.isEmpty()) {
            wrapped.put("editorial", editorial);
        }
        if (hasHints) {
            wrapped.put("expressionHints", hints);
        }
        if (narrationMode != null && !narrationMode.isBlank()) {
            wrapped.put("narrationMode", narrationMode);
        }
        if (recipes != null && !recipes.isEmpty()) {
            wrapped.put("recipeCards", recipes);
        }
        String narrativeInput = wrapped.size() > 1
            ? JSON.writeValueAsString(wrapped)
            : JSON.writeValueAsString(knowledge);
        String input = narrativeInput;
        // 叙事方案是下游一切冻结产物的起点；真跑里模型偶发漏字段（2026-12-02 数学题材第二次真跑即命中），
        // 与视觉/分镜一致：带错误回灌重试一次，不让一次 JSON 残缺报废整条题材。
        CreativeBrief brief = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                brief = parse("creative-narrative", model.chat(run, "creative-narrative", NARRATIVE, input), CreativeBrief.class);
                boolean complete = java.util.stream.Stream.of(brief.hook(), brief.revelation(), brief.narrativeStrategy(),
                    brief.visualMetaphor(), brief.endingIdea(), brief.storyGrammarId()).allMatch(value -> value != null && !value.isBlank());
                if (!complete || !STORY_GRAMMARS.contains(brief.storyGrammarId()) || brief.storyBeats().isEmpty()) {
                    throw new HeronBusinessException(409, "creative_contract_invalid",
                        "creative-narrative：缺少开场、揭示、叙事策略、母题、结尾或叙事拍，或 storyGrammarId 不在白名单内");
                }
                // 钩子是新片的硬要求：没有可执行的前 3 秒设计，后面的镜头再精致也留不住人。
                validateHookPlan(brief.hookPlan());
                // 视觉方向候选先过校验：不足或雷同按同一重试回路回灌原因，修不回具名拒绝。
                validateVisualDirections(brief.visualDirections());
                if (brief.outputProfileId() == null) {
                    throw new HeronBusinessException(409, "creative_contract_invalid", "creative-narrative：缺少 outputProfileId");
                }
                OutputProfile profile = outputProfile(brief.outputProfileId());
                if (brief.durationMs() < profile.minDurationMs() || brief.durationMs() > profile.maxDurationMs()) {
                    throw new HeronBusinessException(409, "creative_contract_invalid",
                        "creative-narrative：durationMs 必须在 " + profile.minDurationMs() + "–" + profile.maxDurationMs() + "ms");
                }
                break;
            } catch (HeronBusinessException e) {
                if (attempt == 2) {
                    throw e;
                }
                log.warn("叙事方案未过校验，带错误重试一次：{}", e.getMessage());
                input = narrativeInput + "\n上一次叙事方案未过校验，必须修正：" + e.getMessage();
            }
        }
        if (brief == null) {
            throw new HeronBusinessException(409, "creative_contract_invalid", "creative-narrative：两次尝试都没有产出叙事方案");
        }
        return new Direction(frozen, freeze("CreativeBrief", brief, modelInput(NARRATIVE, input), List.of(frozen.id())));
    }

    /** 取冻结输入里的编辑意图与策划角度；都为空时返回空表。 */
    static Map<String, String> editorialIntent(tools.jackson.databind.JsonNode editorial) {
        Map<String, String> values = new java.util.LinkedHashMap<>();
        String intent = editorial.path("editorialIntent").asString("").strip();
        String angle = editorial.path("storyAngle").asString("").strip();
        if (!intent.isEmpty()) {
            values.put("intent", intent);
        }
        if (!angle.isEmpty() && !angle.equals(intent)) {
            values.put("storyAngle", angle);
        }
        return values;
    }

    /** 方向静态自评的闭集键：QualityCriteria 10 条判据 + 镜头验收单 A1–A6。 */
    private static final List<String> DIRECTION_ACCEPTANCE = List.of("A1", "A2", "A3", "A4", "A5", "A6");
    private static final List<String> DIRECTION_SCORE_KEYS = java.util.stream.Stream.concat(
        QualityCriteria.IDS.stream(), DIRECTION_ACCEPTANCE.stream()).toList();
    private static final int MIN_DIRECTIONS = 2;
    private static final int MAX_DIRECTIONS = 3;

    /**
     * 导演必须给出 2–3 个实质不同的视觉方向候选：字段齐全、16 项静态自评完整、流派/母题/色彩世界两两不同。
     *
     * <p>不足或雷同抛 {@code creative_contract_invalid}，由 {@link #brief} 的既有重试把原因回灌重写一次；
     * 两次都不行就具名拒绝，不退回单方向旧拍法。
     *
     * @param directions 叙事方案给出的方向候选
     * @throws HeronBusinessException 409 {@code creative_contract_invalid}
     */
    static void validateVisualDirections(List<VisualDirection> directions) {
        if (directions == null || directions.size() < MIN_DIRECTIONS || directions.size() > MAX_DIRECTIONS) {
            throw new HeronBusinessException(409, "creative_contract_invalid",
                "creative-narrative：visualDirections 需要 " + MIN_DIRECTIONS + "–" + MAX_DIRECTIONS + " 个视觉方向候选");
        }
        var ids = new HashSet<String>();
        var schools = new HashSet<String>();
        var motifs = new HashSet<String>();
        var worlds = new HashSet<String>();
        for (VisualDirection direction : directions) {
            if (direction == null || direction.id() == null || !direction.id().matches("[a-z][0-9]{1,2}")) {
                throw new HeronBusinessException(409, "creative_contract_invalid",
                    "creative-narrative：视觉方向缺少合法 id（如 d1、d2、d3）");
            }
            if (!ids.add(direction.id())) {
                throw invalidDirection(direction.id(), "id 与前面的候选重复");
            }
            requireDirectionText(direction, direction.school(), "school 流派", 40);
            requireDirectionText(direction, direction.motif(), "motif 视觉母题", 80);
            requireDirectionText(direction, direction.world(), "world 色彩世界", 120);
            requireDirectionText(direction, direction.experienceArc(), "experienceArc 体验弧", 80);
            requireDirectionText(direction, direction.evidenceFit(), "evidenceFit 证据对应", 160);
            if (direction.recipeRefs().size() > 5) {
                throw invalidDirection(direction.id(), "recipeRefs 最多 5 张参考卡");
            }
            for (String ref : direction.recipeRefs()) {
                if (ref == null || ref.isBlank() || ref.length() > 120) {
                    throw invalidDirection(direction.id(), "recipeRefs 含空项或超长卡 id");
                }
            }
            validateDirectionScores(direction);
            if (!schools.add(directionKey(direction.school()))
                || !motifs.add(directionKey(direction.motif()))
                || !worlds.add(directionKey(direction.world()))) {
                throw invalidDirection(direction.id(), "与前面的候选雷同：school、motif、world 必须两两不同（分属不同流派）");
            }
        }
    }

    private static void requireDirectionText(VisualDirection direction, String value, String field, int max) {
        if (value == null || value.isBlank() || value.length() > max) {
            throw invalidDirection(direction.id(), field + " 缺失或超过 " + max + " 字");
        }
    }

    private static void validateDirectionScores(VisualDirection direction) {
        var scores = direction.scores();
        if (scores == null || !scores.keySet().equals(new HashSet<>(DIRECTION_SCORE_KEYS))) {
            throw invalidDirection(direction.id(), "scores 必须恰好覆盖 16 项静态自评键：" + DIRECTION_SCORE_KEYS);
        }
        for (var entry : scores.entrySet()) {
            Integer score = entry.getValue();
            if (score == null || score < 0 || score > 5) {
                throw invalidDirection(direction.id(), "scores." + entry.getKey() + " 必须是 0–5 的整数");
            }
        }
    }

    private static String directionKey(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    private static HeronBusinessException invalidDirection(String id, String why) {
        return new HeronBusinessException(409, "creative_contract_invalid",
            "creative-narrative：视觉方向 " + id + " " + why);
    }

    /**
     * 按 16 项静态自评总分自动择一：最高分胜，同分取声明顺序靠前者，无人值守也确定可复现。
     *
     * @return 择优结果；旧冻结产物没有候选（空列表）时返回 null，按旧输入照常送审视觉圣经
     */
    static DirectionChoice chooseVisualDirection(List<VisualDirection> directions) {
        if (directions == null || directions.isEmpty()) {
            return null;
        }
        VisualDirection selected = directions.getFirst();
        int best = directionTotal(selected);
        for (int i = 1; i < directions.size(); i++) {
            int total = directionTotal(directions.get(i));
            if (total > best) {
                selected = directions.get(i);
                best = total;
            }
        }
        var rejected = new ArrayList<DirectionChoice.RejectedDirection>();
        for (VisualDirection candidate : directions) {
            if (candidate.id().equals(selected.id())) {
                continue;
            }
            int total = directionTotal(candidate);
            String reason = total == best
                ? "静态自评 " + total + " 分，与选中方向同分，按声明顺序取前者"
                : "静态自评 " + total + " 分，低于选中方向 " + best + " 分";
            rejected.add(new DirectionChoice.RejectedDirection(candidate.id(), candidate.school(), reason));
        }
        return new DirectionChoice(selected, rejected);
    }

    /** 方向静态自评总分：16 项各 0–5 分等权相加。 */
    static int directionTotal(VisualDirection direction) {
        int total = 0;
        for (Integer score : direction.scores().values()) {
            total += score == null ? 0 : score;
        }
        return total;
    }

    /**
     * 讲解模式的第一份契约：讲解稿。先冻结台词，再配音、再排画面。
     *
     * @param feedback 上一稿的实测时长反馈，首稿为 null
     */
    Artifact<VoiceScript> voiceScript(ProductionRunVo run, Direction direction, String feedback) {
        var knowledge = direction.knowledge();
        var creative = direction.creative();
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("knowledge", knowledge.body());
        payload.put("creative", creative.body());
        if (feedback != null && !feedback.isBlank()) {
            payload.put("feedback", feedback);
        }
        String original = JSON.writeValueAsString(payload);
        String query = original;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                VoiceScript script = parse("creative-voiceover", model.chat(run, "creative-voiceover", VOICEOVER, query),
                    VoiceScript.class);
                VoiceScriptContract.validate(knowledge.body(), creative.body(), script);
                return freeze("VoiceScript", script, modelInput(VOICEOVER, query), List.of(creative.id()));
            } catch (HeronBusinessException e) {
                if (attempt == 2) {
                    throw e;
                }
                log.warn("讲解稿未过校验，带错误重试一次：{}", e.getMessage());
                query = original + "\n上一稿未过校验，必须修正：" + e.getMessage();
            }
        }
        throw new HeronBusinessException(409, "creative_contract_invalid", "creative-voiceover：两次尝试都没有产出合格讲解稿");
    }

    /**
     * 以配音实测时长重冻结叙事方案：成片长度由声音决定，而不是模型估的字数。
     *
     * <p>旁白开关随之打开——讲解模式的画面是给这句台词配的，不再是无旁白短片。
     */
    Direction retime(Direction direction, Artifact<VoiceTrack> track) {
        CreativeBrief brief = direction.creative().body();
        String reason = brief.voiceRequired() ? brief.narrationReason()
            : "讲解模式：逐句口播承载叙事，画面只演句意";
        CreativeBrief retimed = new CreativeBrief(brief.hook(), brief.misconception(), brief.revelation(),
            brief.narrativeStrategy(), brief.visualMetaphor(), brief.endingIdea(), track.body().durationMs(),
            brief.storyBeats(), reason, brief.storyGrammarId(), brief.outputProfileId(), brief.hookPlan(),
            brief.visualDirections());
        log.info("叙事方案按配音实测重冻结 durationMs={}（原 {}）", track.body().durationMs(), brief.durationMs());
        return new Direction(direction.knowledge(),
            freeze("CreativeBrief", retimed, direction.creative().inputHash(), direction.creative().parentArtifactIds()));
    }

    /** 叙事之后只生成视觉圣经；单独成阶段，便于 DAG 在视觉失败时只重跑这一节点。 */
    Artifact<VisualBible> visual(ProductionRunVo run, Direction direction, List<RecipeCard> recipes) {
        return visual(run, direction, recipes, null);
    }

    /** 视觉圣经；Run 绑定的角色/场景/道具/风格资产随输入交给视觉导演。 */
    Artifact<VisualBible> visual(ProductionRunVo run, Direction direction, List<RecipeCard> recipes,
                                 JsonNode boundAssets) {
        var knowledge = direction.knowledge();
        var creative = direction.creative();
        // 导演给出的 2–3 个视觉方向先按 16 项静态自评自动择一；选中方向与落选理由随输入冻结给视觉模型。
        DirectionChoice directionChoice = chooseVisualDirection(creative.body().visualDirections());
        // 候选卡带摘要一起给导演：192 张卡只给 id，等于让它猜哪张和题材有关。
        Map<String, Object> input = new java.util.LinkedHashMap<>();
        input.put("knowledge", knowledge.body());
        input.put("creative", creative.body());
        input.put("recipeCards", recipes);
        if (directionChoice != null) {
            input.put("visualDirection", directionChoice.selected());
            input.put("rejectedDirections", directionChoice.rejected());
        }
        if (boundAssets != null && !boundAssets.isEmpty()) {
            input.put("boundAssets", boundAssets);
        }
        String visualInput = JSON.writeValueAsString(input);
        // 世界色板由模型自由给，深底配深色前景这类组合在渲染期才发现，要烧掉六个镜头的返工预算；
        // 计划阶段就按对比度判掉，带错误重试一次即可改回来。
        VisualBible visual = null;
        String visualQuery = visualInput;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                visual = CreativePlanRepair.readableWorlds(CreativePlanRepair.keepKnownCards(parse("creative-visual",
                    model.chat(run, "creative-visual", VISUAL, visualQuery), VisualBible.class), recipes));
                validateVisual(visual);
                // 新计划的母题是硬要求：没有它就没有跨镜一致性的锚，空母题等于回到第五轮的漂移老路。
                if (visual.motifs().isEmpty()) {
                    throw new HeronBusinessException(409, "creative_contract_invalid", "creative-visual：视觉设定缺少母题"
                        + "（motifs），必须声明至少一个画法固定、跨镜复用的母题");
                }
                break;
            } catch (HeronBusinessException e) {
                if (attempt == 2) {
                    throw e;
                }
                log.warn("视觉圣经未过校验，带错误重试一次：{}", e.getMessage());
                visualQuery = visualInput + "\n上一次视觉设定未过校验，必须修正：" + e.getMessage();
            }
        }
        if (visual == null) {
            throw new HeronBusinessException(409, "creative_contract_invalid", "creative-visual：两次尝试都没有产出视觉圣经");
        }
        // 择优结果随视觉圣经冻结：事后能回答「选了哪个方向、另外几个为什么落选」。
        if (directionChoice != null) {
            visual = visual.withDirectionChoice(directionChoice);
        }
        return freeze("VisualBible", visual, modelInput(VISUAL, visualQuery), List.of(creative.id()));
    }

    /** 音乐输入指纹必须来自物化后同一首曲目；可用资产列表由 Java 提供。 */
    Artifact<MusicMap> music(ProductionRunVo run, Direction direction, MusicMap music, String musicFingerprint) {
        return freeze("MusicMap", music, musicFingerprint, List.of(direction.creative().id()));
    }

    /** 分镜只消费冻结的世界设定和实测音乐，不改变它们。 */
    Artifact<Storyboard> storyboard(ProductionRunVo run, Direction direction, Artifact<VisualBible> visualArtifact,
                                    Artifact<MusicMap> musicArtifact, List<RecipeCard> recipes, List<String> assets) {
        return storyboard(run, direction, visualArtifact, musicArtifact, recipes, assets, null);
    }

    /** 讲解模式的分镜：切点已经由配音实测锁定，只让模型决定每镜画什么。 */
    Artifact<Storyboard> storyboard(ProductionRunVo run, Direction direction, Artifact<VisualBible> visualArtifact,
                                    Artifact<MusicMap> musicArtifact, List<RecipeCard> recipes, List<String> assets,
                                    VoiceTrack voice) {
        var knowledge = direction.knowledge();
        var creative = direction.creative();
        var visual = visualArtifact.body();
        var music = musicArtifact.body();
        // 分镜只能引用本片选定的那几张卡，引用面从 192 张收敛成 3–5 张。
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("knowledge", knowledge.body());
        payload.put("creative", creative.body());
        payload.put("visual", visual);
        payload.put("music", music);
        payload.put("recipeRefs", visual.recipeRefs());
        payload.put("assetRefs", assets);
        if (voice != null) {
            payload.put("voice", voiceInput(voice));
        }
        String storyboardInput = JSON.writeValueAsString(payload);
        // 旁白只由导演在叙事方案里写明理由时开启；输出规格由叙事方案决定，当前只有竖屏档启用。
        OutputProfile profile = outputProfile(creative.body().outputProfileId());
        VideoSpec spec = voice != null || creative.body().voiceRequired()
            ? new VideoSpec(profile.width(), profile.height(), profile.fps(), "VOICE", creative.body().narrationReason())
            : new VideoSpec(profile.width(), profile.height(), profile.fps(), "NO_VOICE", null);
        // 字幕阅读时间和切点卡拍是硬校验；模型第一次算错时把具体原因回灌重排一次，不整片直接报废。
        String input = storyboardInput;
        Storyboard storyboard = null;
        List<ShotPlan> lastShots = null;
        // 整片结构闸给四次机会：分镜字段多，一次重试常只修好一个错又冒出新错（真跑里 3 次用尽于画法→并排比→音效连环）。
        for (int attempt = 1; attempt <= 4; attempt++) {
            try {
                String response = model.chat(run, "creative-storyboard", storyboard(), input);
                log.info("分镜模型返回 version={} chars={}", run.versionId(), response.length());
                ShotPlan[] shots = parse("creative-storyboard", response, ShotPlan[].class);
                List<ShotPlan> cleaned = CreativePlanRepair.fillMissingEvidence(
                    CreativePlanRepair.sanitize(shots, recipes, assets, music),
                    knowledge.body().facts().stream().map(Fact::id).toList());
                lastShots = cleaned;
                storyboard = assemble(knowledge.body(), creative.body(), visual, music, spec, cleaned, voice);
                break;
            } catch (HeronBusinessException e) {
                if (attempt == 4) {
                    throw e;
                }
                log.warn("分镜未过契约校验，带错误重试：{}", e.getMessage());
                // 最小修复面：只让模型重写被点名镜头及其相邻镜头，其余镜头冻结，合并后整体再校验。
                // 全量重排时模型会顺手改坏没被点名的镜头（真跑里四次重试次次新错）。
                if (lastShots != null) {
                    try {
                        List<ShotPlan> repaired = CreativePlanRepair.fillMissingEvidence(
                            repairWindow(run, lastShots, e.getMessage(), recipes, assets, music),
                            knowledge.body().facts().stream().map(Fact::id).toList());
                        if (repaired != null) {
                            storyboard = assemble(knowledge.body(), creative.body(), visual, music, spec, repaired, voice);
                            break;
                        }
                    } catch (RuntimeException retryFailure) {
                        log.warn("最小修复面未过校验，退回全量重排：{}", retryFailure.getMessage());
                        storyboard = null;
                    }
                }
                input = storyboardInput + "\n上一次分镜未过校验，必须修正：" + e.getMessage();
            }
        }
        if (storyboard == null) {
            throw new HeronBusinessException(409, "creative_contract_invalid", "分镜重试未完成");
        }
        String sceneInputs = "";
        if (run.bizType() == org.dromara.heron.domain.enums.ProductionBizType.vibe_video) {
            var planned = scenes(run, visual, storyboard);
            storyboard = planned.storyboard();
            sceneInputs = planned.input();
        }
        return freeze("Storyboard", storyboard,
            modelInput(storyboard(), input) + sceneInputs, List.of(creative.id(), visualArtifact.id(), musicArtifact.id()));
    }

    /**
     * 组装并校验分镜。讲解模式下先把镜头贴到实测句窗：镜头起点必须是句起点，
     * 字幕直接取该句原文，叙事拍与事实引用由覆盖到的句子推导，模型不必再抄一遍。
     */
    private Storyboard assemble(KnowledgeBrief knowledge, CreativeBrief brief, VisualBible visual, MusicMap music,
                                VideoSpec spec, List<ShotPlan> shots, VoiceTrack voice) {
        List<ShotPlan> aligned = voice == null ? shots : CreativeVoiceover.align(shots, voice, knowledge);
        Storyboard board = new Storyboard(spec, aligned, CreativePlanRepair.displayClaimsForKnowledge(knowledge, aligned));
        validate(knowledge, brief, visual, music, board, voice);
        validateOpeningActions(board);
        return board;
    }

    /** 给分镜的结构化句窗：起点已定，只让它决定每镜画什么。 */
    private static Map<String, Object> voiceInput(VoiceTrack voice) {
        List<Map<String, Object>> lines = voice.lines().stream()
            .map(line -> Map.<String, Object>of("id", line.id(), "text", line.text(),
                "startMs", line.startMs(), "speechEndMs", line.speechEndMs(), "endMs", line.endMs()))
            .toList();
        return Map.of(
            "durationMs", voice.durationMs(),
            "rule", "每个镜头的 startMs 必须等于某一句的 startMs，相邻镜头首尾相接，末镜 endMs 等于 durationMs；"
                + "单镜至少 1500ms，一句太短就把相邻两句并进同一镜；一镜至少覆盖一整句。"
                + "caption、storyBeatRefs、evidenceRefs 不用写，由覆盖的句子推导。",
            "lines", lines);
    }

    /** 兼容旧调用：按叙事 → 视觉 → 音乐 → 分镜顺序合成一份 Plan。 */
    Plan plan(ProductionRunVo run, Direction direction, MusicMap music, List<RecipeCard> recipes) {
        return plan(run, direction, music, music.musicAssetId(), recipes, List.of());
    }

    /** 兼容旧调用：按叙事 → 视觉 → 音乐 → 分镜顺序合成一份 Plan。 */
    Plan plan(ProductionRunVo run, Direction direction, MusicMap music, String musicFingerprint,
              List<RecipeCard> recipes, List<String> assets) {
        var visualArtifact = visual(run, direction, recipes);
        var musicArtifact = music(run, direction, music, musicFingerprint);
        var storyboardArtifact = storyboard(run, direction, visualArtifact, musicArtifact, recipes, assets);
        return new Plan(direction, visualArtifact, musicArtifact, storyboardArtifact);
    }

    private record ScenePlan(Storyboard storyboard, String input) { }
    record SceneDraft(String shotId, CreativeSceneSpec scene) { }

    /**
     * 最小修复面：契约错误按 {@code Storyboard.<shotId>: ...} 定位镜头，取该镜及其前后邻居组成窗口，
     * 只让模型重写窗口内镜头；返回合并后的完整分镜（窗口外镜头逐字冻结）。
     *
     * @return 合并后的分镜镜头；错误没有点名镜头、模型没返回窗口内任何镜头时为 null（退回全量重排）
     */
    private List<ShotPlan> repairWindow(ProductionRunVo run, List<ShotPlan> current, String error,
                                        List<RecipeCard> cards, List<String> assets, MusicMap music) {
        var matcher = java.util.regex.Pattern.compile("Storyboard\\.([A-Za-z0-9_-]+):").matcher(error);
        var named = new java.util.HashSet<String>();
        while (matcher.find()) {
            named.add(matcher.group(1));
        }
        if (named.isEmpty()) {
            return null;
        }
        var indexes = new java.util.TreeSet<Integer>();
        for (int i = 0; i < current.size(); i++) {
            if (named.contains(current.get(i).shotId())) {
                indexes.add(Math.max(0, i - 1));
                indexes.add(i);
                indexes.add(Math.min(current.size() - 1, i + 1));
            }
        }
        if (indexes.isEmpty()) {
            return null;
        }
        int first = indexes.getFirst();
        int last = indexes.getLast();
        int start = first == 0 ? 0 : current.get(first - 1).endMs();
        int end = last + 1 == current.size() ? music.durationMs() : current.get(last + 1).startMs();
        String query = JSON.writeValueAsString(Map.of(
            "error", error, "targetShotIds", named.stream().sorted().toList(),
            "shots", current.subList(first, last + 1), "windowStartMs", start, "windowEndMs", end,
            "beatAnchors", music.beatAnchors().stream().filter(a -> a.timeMs() >= start && a.timeMs() <= end).toList(),
            "barStartsMs", music.barStartsMs().stream().filter(t -> t >= start && t <= end).toList()));
        ShotPlan[] repaired = parse("creative-storyboard-repair",
            model.chat(run, "creative-storyboard-repair", STORYBOARD_REPAIR, query), ShotPlan[].class);
        var byId = new java.util.LinkedHashMap<String, ShotPlan>();
        for (ShotPlan shot : repaired) {
            if (named.contains(shot.shotId())) {
                byId.put(shot.shotId(), shot);
            }
        }
        if (!byId.keySet().equals(named)) {
            return null;
        }
        var merged = new java.util.ArrayList<ShotPlan>();
        for (ShotPlan shot : current) {
            merged.add(byId.getOrDefault(shot.shotId(), shot));
        }
        // 窗口改了 startMs/endMs 后，窗外镜的接缝/字幕预算也要重算：整表再走一遍 sanitize。
        List<ShotPlan> resanitized = CreativePlanRepair.sanitize(merged.toArray(ShotPlan[]::new), cards, assets, music);
        log.info("分镜最小修复面：重写 {}，冻结其余 {} 镜", byId.keySet(), current.size() - byId.size());
        return resanitized;
    }

    /**
     * 以独立结构化调用生成镜头，避免长分镜在同一回复里省略场景字段。
     *
     * <p>所有可用镜头都先尝试声明式：手写 HTML 的失败率高，动不动就是“静态配图 + 字幕”。
     * 声明不成立或审片不过时，该镜才退回镜头 Agent。
     */
    private ScenePlan scenes(ProductionRunVo run, VisualBible visual, Storyboard storyboard) {
        var selected = storyboard.shots().stream()
            .filter(shot -> shot.assetRefs().isEmpty() && shot.scene() == null).toList();
        var compiled = new java.util.LinkedHashMap<String, ShotPlan>();
        var inputs = new StringBuilder();
        for (int from = 0; from < selected.size(); from += 5) {
            var batch = selected.subList(from, Math.min(from + 5, selected.size()));
            String original = sceneInput(visual, batch).toString();
            String query = original;
            for (int attempt = 1; attempt <= 2; attempt++) {
                try {
                    var drafts = parseScenes(model.chat(run, "creative-scene-plan", scenePlan(), query));
                    compiled.putAll(bindScenes(batch, drafts));
                    inputs.append(modelInput(scenePlan(), query));
                    break;
                } catch (HeronBusinessException error) {
                    if (attempt == 2) {
                        // 本批放弃声明式场景，相关镜头由镜头 Agent 写 HTML；不阻断整片。
                        log.warn("声明式场景规划失败，本批退回镜头 Agent version={}：{}", run.versionId(), error.getMessage());
                    } else {
                        log.warn("声明式场景带错误重试 version={}：{}", run.versionId(), error.getMessage());
                        query = original + "\n修复上一轮错误：" + error.getMessage();
                    }
                }
            }
        }
        log.info("声明式场景分镜 version={} drafted={} total={}", run.versionId(), compiled.size(), storyboard.shots().size());
        return new ScenePlan(new Storyboard(storyboard.videoSpec(), storyboard.shots().stream()
            .map(shot -> compiled.getOrDefault(shot.shotId(), shot)).toList(), storyboard.displayClaims()), inputs.toString());
    }

    /**
     * 返工声明式镜头时重新出场景，而不是回落手写 HTML：组件（天平）只有留在同一套声明里，
     * 梁、吊臂、盘和砝码的画法才跨镜一致。返工失败才退回镜头 Agent。
     */
    ShotPlan repairScene(ProductionRunVo run, VisualBible visual, ShotPlan shot, String feedback) {
        String query = sceneInput(visual, List.of(shot)).put("feedback", feedback).toString();
        try {
            var drafts = parseScenes(model.chat(run, "creative-scene-plan", scenePlan(), query));
            var bound = bindScenes(List.of(shot), drafts, true).get(shot.shotId());
            if (bound != null) {
                log.info("声明式场景返工 version={} shot={}", run.versionId(), shot.shotId());
            }
            return bound;
        } catch (HeronBusinessException e) {
            log.warn("声明式场景返工未成立，改走镜头 Agent version={} shot={}：{}", run.versionId(), shot.shotId(),
                e.getMessage());
            return null;
        }
    }

    /** 分镜带的是母题 ID；拍摄与返工都只需要本批实际引用的母题定义。 */
    private static tools.jackson.databind.node.ObjectNode sceneInput(VisualBible visual, List<ShotPlan> shots) {
        var refs = shots.stream().flatMap(shot -> shot.motifRefs().stream()).collect(java.util.stream.Collectors.toSet());
        var input = JSON.createObjectNode();
        input.set("worlds", JSON.valueToTree(visual.worlds()));
        input.set("motifs", JSON.valueToTree(visual.motifs().stream().filter(motif -> refs.contains(motif.id())).toList()));
        input.set("shots", JSON.valueToTree(shots));
        return input;
    }

    /**
     * 声明式场景是加速与稳定手段，不是交付前置条件：单镜声明不成立就退回镜头 Agent 写 HTML，
     * 不能因为模型写错一个 id 让整片失败。
     */
    static Map<String, ShotPlan> bindScenes(List<ShotPlan> shots, SceneDraft[] drafts) {
        return bindScenes(shots, drafts, false);
    }

    /**
     * @param keepProjection 返工置 true：投影维度以原镜为准，草稿只改画面不改维度。
     *                       {@code CreativeSceneSpec} 的紧凑构造器会把缺失的 depth 折成 {@code "2d"}，
     *                       所以「模型没写」和「模型写了 2d」在类型里已经不可分，只能在入口显式声明意图。
     */
    static Map<String, ShotPlan> bindScenes(List<ShotPlan> shots, SceneDraft[] drafts, boolean keepProjection) {
        var expected = shots.stream().collect(java.util.stream.Collectors.toMap(ShotPlan::shotId, shot -> shot));
        var bound = new java.util.LinkedHashMap<String, ShotPlan>();
        for (var draft : drafts) {
            var original = draft == null ? null : expected.get(draft.shotId());
            if (original == null || draft.scene() == null || bound.containsKey(draft.shotId())) {
                log.warn("声明式场景含未知、重复或空镜头，已跳过：{}", draft == null ? "null" : draft.shotId());
                continue;
            }
            try {
                var typed = draft.scene();
                var originalScene = original.scene();
                // 返工不该换投影维度：三维镜退回二维后画面仍能过闸，没人会发现球面变成了平面。
                var base = keepProjection && originalScene != null && !originalScene.depth().equals(typed.depth())
                    ? new CreativeSceneSpec(typed.light(), typed.entities(),
                        typed.actions(), originalScene.depth())
                    : typed;
                var scene = base.normalized().fitted(original);
                scene.validate(original);
                bound.put(draft.shotId(), original.withScene(scene));
            } catch (HeronBusinessException e) {
                log.warn("声明式场景不成立，该镜退回镜头 Agent shot={}：{}", draft.shotId(), e.getMessage());
            }
        }
        return bound;
    }


    /** 把数组或对象压成一段可读文字；契约要求字符串的字段都用它归一。 */
    static String flatten(JsonNode node) {
        if (node == null || node.isNull()) {
            return "";
        }
        if (node.isTextual()) {
            return node.asString();
        }
        if (node.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode item : node) {
                String part = flatten(item);
                if (!part.isBlank()) {
                    parts.add(part);
                }
            }
            return String.join("、", parts);
        }
        if (node.isObject()) {
            List<String> parts = new ArrayList<>();
            for (var entry : node.properties()) {
                String part = flatten(entry.getValue());
                if (!part.isBlank()) {
                    parts.add(entry.getKey() + "=" + part);
                }
            }
            return String.join("；", parts);
        }
        return node.asString();
    }

    /** 契约里本该是一段文字、但模型常写成数组的字段名。 */
    private static final java.util.Set<String> TEXT_FIELDS = java.util.Set.of("palette", "continuityRules", "motion",
        "camera", "layout", "lighting", "materials", "typography", "artDirection", "narrativeStrategy", "visualMetaphor",
        "endingIdea", "misconception", "revelation", "hook", "name", "material", "mood");

    /** 递归把文字字段的数组/对象写法合并成一段文字；世界嵌套在数组里也必须扫到。 */
    private static void flattenTextFields(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isArray()) {
            node.forEach(CreativeDirector::flattenTextFields);
            return;
        }
        if (!node.isObject()) {
            return;
        }
        var object = (tools.jackson.databind.node.ObjectNode) node;
        for (String field : TEXT_FIELDS) {
            JsonNode value = object.path(field);
            if (value.isArray() || value.isObject()) {
                object.put(field, flatten(value));
            }
        }
        List<JsonNode> children = new ArrayList<>();
        object.forEach(children::add);
        children.forEach(CreativeDirector::flattenTextFields);
    }

    private static final java.util.Set<String> ENTITY_FIELDS =
        java.util.Set.of("id", "shape", "x", "y", "width", "height", "tone", "material");
    private static final java.util.Set<String> ACTION_FIELDS =
        java.util.Set.of("motion", "target", "event", "durationMs", "amount");

    /**
     * 场景计划先按固定 schema 归一化再反序列化：模型常多写字段、把枚举写成小写、
     * 数字写成字符串，严格映射会整批失败，等于这一批镜头全部退回自由创作。
     */
    static SceneDraft[] parseScenes(String response) {
        try {
            JsonNode tree = JSON.readTree(ModelJson.firstValue(ModelJson.unwrap(response)));
            if (tree != null && tree.isObject()) {
                for (String key : List.of("shots", "scenes", "items", "results")) {
                    if (tree.path(key).isArray()) {
                        tree = tree.path(key);
                        break;
                    }
                }
            }
            if (tree == null || !tree.isArray()) {
                throw new HeronBusinessException(409, "creative_contract_invalid", "creative-scene-plan：模型输出不是数组");
            }
            var drafts = JSON.createArrayNode();
            for (JsonNode draft : tree) {
                JsonNode scene = draft.path("scene");
                var value = JSON.createObjectNode();
                String light = scene.path("light").asString("").trim();
                value.put("light", light.isEmpty() ? "SIDE" : light.toUpperCase(java.util.Locale.ROOT));
                var entities = JSON.createArrayNode();
                for (JsonNode entity : scene.path("entities")) {
                    var normalized = fields(entity, ENTITY_FIELDS, "shape", "tone", "material");
                    var balance = entity.path("balance");
                    if (balance.isObject()) {
                        normalized.putObject("balance")
                            .put("leftLoaded", balance.path("leftLoaded").asBoolean(false))
                            .put("rightLoaded", balance.path("rightLoaded").asBoolean(false))
                            .put("tiltDegrees", balance.path("tiltDegrees").asInt(0));
                    }
                    var proportion = entity.path("proportion");
                    if (proportion.isObject()) {
                        normalized.putObject("proportion")
                            .put("segments", proportion.path("segments").asInt(0))
                            .put("filled", proportion.path("filled").asInt(0));
                    }
                    var timeline = entity.path("timeline");
                    if (timeline.isObject()) {
                        normalized.putObject("timeline")
                            .put("nodes", timeline.path("nodes").asInt(0))
                            .put("current", timeline.path("current").asInt(0));
                    }
                    entities.add(normalized);
                }
                value.set("entities", entities);
                var actions = JSON.createArrayNode();
                for (JsonNode action : scene.path("actions")) {
                    actions.add(fields(action, ACTION_FIELDS, "motion"));
                }
                value.set("actions", actions);
                var item = JSON.createObjectNode();
                item.put("shotId", draft.path("shotId").asString(""));
                item.set("scene", value);
                drafts.add(item);
            }
            return JSON.treeToValue(drafts, SceneDraft[].class);
        } catch (HeronBusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "creative_contract_invalid", "creative-scene-plan：模型输出不符合结构化契约", e);
        }
    }

    /** 只保留已知字段；枚举统一大写，空枚举直接省略交给校验跳过，而不是让整批解析失败。 */
    private static tools.jackson.databind.node.ObjectNode fields(JsonNode source, java.util.Set<String> known, String... enums) {
        var node = JSON.createObjectNode();
        for (String field : known) {
            JsonNode value = source.path(field);
            if (value.isMissingNode() || value.isNull()) {
                continue;
            }
            if (List.of(enums).contains(field)) {
                String text = value.asString("").trim();
                if (!text.isEmpty()) {
                    node.put(field, text.toUpperCase(java.util.Locale.ROOT));
                }
                continue;
            }
            if (value.isNumber()) {
                node.put(field, value.asInt());
            } else {
                node.put(field, value.asString(""));
            }
        }
        return node;
    }

    private String modelInput(String prompt, String input) {
        return JSON.writeValueAsString(List.of(model.modelName(), prompt, input));
    }

    private static <T> T parse(String stage, String response, Class<T> type) {
        try {
            JsonNode tree = JSON.readTree(ModelJson.firstValue(ModelJson.unwrap(response)));
            // 模型常把本该是一段文字的字段写成字符串数组（色板、连续性规则等）；
            // 契约只认一段文字，这里把等价写法统一合并，不让格式差异毁掉整条片。
            // 递归是必须的：色彩世界的 palette 在嵌套数组里，只扫顶层会漏掉。
            flattenTextFields(tree);
            // 分镜与场景常被包成 {"shots":[...]} / {"scenes":[...]}；契约要求裸数组，取内层再校验。
            if (tree != null && tree.isObject() && type.isArray()) {
                for (String key : List.of("shots", "scenes", "items", "results")) {
                    if (tree.path(key).isArray()) {
                        tree = tree.path(key);
                        break;
                    }
                }
            }
            if (type == ShotPlan[].class) {
                normalizeShotVisualSpecs(tree);
            }
            T value = JSON.treeToValue(tree, type);
            if (value != null) {
                return value;
            }
        } catch (RuntimeException e) {
            String cause = e.getCause() == null ? e.getMessage() : e.getCause().getMessage();
            String detail = cause == null ? "" : cause.replaceAll("\\s+", " ").trim();
            if (detail.length() > 180) {
                detail = detail.substring(0, 180);
            }
            if (!detail.isBlank()) {
                log.warn("{} 输出解析失败：{}", stage, detail);
            }
            throw new HeronBusinessException(409, "creative_contract_invalid",
                stage + "：模型输出不符合结构化契约" + (detail.isBlank() ? "" : "（" + detail + "）"), e);
        }
        throw new HeronBusinessException(409, "creative_contract_invalid", stage + "：模型输出为空");
    }

    /** 镜头可选静态视觉资产的扁平字段别名；归一后只保留嵌套 visualSpec。 */
    private static final List<String> FLAT_VISUAL_FIELDS = List.of("visualKind", "visual_kind", "visualTheme",
        "visual_theme", "visualTitle", "visual_title", "visualSubtitle", "visual_subtitle", "visualAspect",
        "visual_aspect", "visualData", "visual_data", "visualSeed", "visual_seed");

    /**
     * 镜头可选静态视觉资产的入口归一：模型写嵌套 {@code visualSpec} 或扁平 {@code visualKind/visualTitle/visualData}
     * 都折成 {@code VisualSpec} 的 JSON 形态；不合法或缺失时丢弃该声明，不影响分镜其余字段。
     *
     * @param tree 已解包的分镜 JSON 数组，可为 null 或非数组
     */
    static void normalizeShotVisualSpecs(JsonNode tree) {
        if (tree == null || !tree.isArray()) {
            return;
        }
        for (JsonNode shot : tree) {
            if (!(shot instanceof tools.jackson.databind.node.ObjectNode object)) {
                continue;
            }
            String shotId = object.path("shotId").asString("");
            JsonNode raw = object.get("visualSpec");
            tools.jackson.databind.node.ObjectNode spec = null;
            if (raw != null && !raw.isNull() && !raw.isMissingNode()) {
                if (raw.isObject()) {
                    spec = normalizeVisualSpec(raw);
                } else if (raw.isTextual() && !raw.asString("").isBlank()) {
                    try {
                        JsonNode parsed = JSON.readTree(raw.asString());
                        if (parsed != null && parsed.isObject()) {
                            spec = normalizeVisualSpec(parsed);
                        } else {
                            log.warn("分镜 {} 的 visualSpec 不是对象，忽略该静态视觉声明", shotId);
                        }
                    } catch (RuntimeException e) {
                        log.warn("分镜 {} 的 visualSpec 无法解析，忽略该静态视觉声明：{}", shotId, e.getMessage());
                    }
                } else {
                    log.warn("分镜 {} 的 visualSpec 形态非法，忽略该静态视觉声明", shotId);
                }
            }
            if (spec == null) {
                spec = flatVisualSpec(object);
            }
            for (String field : FLAT_VISUAL_FIELDS) {
                object.remove(field);
            }
            if (spec != null) {
                object.set("visualSpec", spec);
            } else {
                object.remove("visualSpec");
            }
        }
    }

    private static tools.jackson.databind.node.ObjectNode flatVisualSpec(tools.jackson.databind.node.ObjectNode object) {
        JsonNode kind = value(object, "visualKind", "visual_kind");
        if (kind == null) {
            return null;
        }
        var raw = JSON.createObjectNode();
        raw.set("kind", kind);
        copyIfPresent(object, raw, "theme", "visualTheme", "visual_theme");
        copyIfPresent(object, raw, "title", "visualTitle", "visual_title");
        copyIfPresent(object, raw, "subtitle", "visualSubtitle", "visual_subtitle");
        copyIfPresent(object, raw, "aspect", "visualAspect", "visual_aspect");
        copyIfPresent(object, raw, "data", "visualData", "visual_data");
        copyIfPresent(object, raw, "seed", "visualSeed", "visual_seed");
        return normalizeVisualSpec(raw);
    }

    /** 只保留 VisualSpec 的已知字段，补默认主题与竖屏画幅，并把数值/缺失项归一成字符串。 */
    private static tools.jackson.databind.node.ObjectNode normalizeVisualSpec(JsonNode raw) {
        var out = JSON.createObjectNode();
        String theme = text(raw, "theme", "visualTheme", "visual_theme").toLowerCase(Locale.ROOT);
        String aspect = text(raw, "aspect", "visualAspect", "visual_aspect");
        out.put("kind", text(raw, "kind", "visualKind", "visual_kind").toLowerCase(Locale.ROOT));
        out.put("theme", theme.isBlank() ? "flat-editorial" : theme);
        out.put("aspect", aspect.isBlank() ? "9:16" : aspect);
        out.put("title", text(raw, "title", "visualTitle", "visual_title"));
        out.put("subtitle", text(raw, "subtitle", "visualSubtitle", "visual_subtitle"));
        var data = JSON.createArrayNode();
        JsonNode items = value(raw, "data", "visualData", "visual_data");
        if (items != null && items.isArray()) {
            for (JsonNode item : items) {
                if (!item.isObject()) {
                    continue;
                }
                var datum = JSON.createObjectNode();
                datum.put("key", text(item, "key"));
                datum.put("label", text(item, "label"));
                datum.put("value", textValue(value(item, "value", "val")));
                datum.put("unit", text(item, "unit"));
                datum.put("ref", text(item, "ref"));
                data.add(datum);
            }
        }
        out.set("data", data);
        JsonNode seed = value(raw, "seed", "visualSeed", "visual_seed");
        long seedValue = 0L;
        if (seed != null) {
            if (seed.isNumber()) {
                seedValue = seed.asLong();
            } else {
                try {
                    seedValue = Long.parseLong(seed.asString("").trim());
                } catch (NumberFormatException ignored) {
                    // 非数字 seed 按默认 0 处理；渲染确定性由 specHash 与固定 seed 共同保证。
                }
            }
        }
        out.put("seed", seedValue);
        return out;
    }

    private static void copyIfPresent(JsonNode source, tools.jackson.databind.node.ObjectNode target, String key,
                                      String... aliases) {
        JsonNode found = value(source, aliases);
        if (found != null) {
            target.set(key, found);
        }
    }

    private static JsonNode value(JsonNode source, String... fields) {
        for (String field : fields) {
            JsonNode value = source.get(field);
            if (value != null && !value.isNull() && !value.isMissingNode()) {
                return value;
            }
        }
        return null;
    }

    private static String text(JsonNode source, String... fields) {
        for (String field : fields) {
            JsonNode value = source.get(field);
            if (value != null && !value.isNull() && !value.isMissingNode()) {
                String text = value.asString("").trim();
                if (!text.isEmpty()) {
                    return text;
                }
            }
        }
        return "";
    }

    private static String textValue(JsonNode value) {
        if (value == null || value.isNull()) {
            return "";
        }
        return value.isNumber() ? value.asString() : value.asString("").trim();
    }

    /** 分镜模板按 Java 计算的开场阈值渲染，再附镜头验收单；阈值只在这里注入，不让模型自己推算。 */
    static String storyboard() {
        return STORYBOARD_TEMPLATE.replace("{{opening_ms}}", Integer.toString(OPENING_MS))
            .replace("{{action_evidence_ms}}", Integer.toString(ACTION_EVIDENCE_MS))
            + "\n\n---\n\n" + SHOT_ACCEPTANCE;
    }

    /** 读取类路径提示词；缺失或不可读属于打包错误，直接失败，不静默降级。 */
    private static String resource(String path) {
        try (InputStream stream = CreativeDirector.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("缺少提示词资源 " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("提示词资源不可读 " + path, e);
        }
    }
}
