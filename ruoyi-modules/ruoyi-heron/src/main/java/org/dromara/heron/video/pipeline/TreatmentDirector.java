package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.director.ProfileRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.kernel.support.ModelJson;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 整片创意规划：叙事观点 → 视觉世界 → 分镜。
 *
 * <p>三段都是单次结构化 LLM 调用（纯推理无工具需求，不套 ReAct），Java 只做契约校验与硬边界：
 * 镜头数上限、每镜旁白窗、词汇闭集、Profile 锚定。任何一段不合法即抛——
 * 规划失败不该靠静默回退到固定画面蒙混，那是把导演权又收回了 Java。
 *
 * <p>失败回退：调用方拿不到 Treatment 时沿用确定性 storyboard（Agent 仍是自由度，不是可用性依赖）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TreatmentDirector {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonMapper VISUAL_JSON = JsonMapper.builder().build();
    private static final int MAX_SHOTS = 8;
    private static final int MIN_SHOTS = 3;
    private static final int MAX_TEXT = 80;
    private static final List<String> TREATMENTS = List.of(
        "hook", "chart", "image", "statement", "detail", "reveal", "contrast", "close");
    private static final List<String> SYNC_MODES = List.of("line", "beat", "none");
    /**
     * 叙事母版：这条片按什么结构讲（vibe-knowledge 六母版思想的 Heron 词汇）。
     * 可选不强制——数据线的既有规划不选也合法；选了就要真的按那个结构安排体验弧。
     */
    private static final List<String> STORY_TEMPLATES = List.of(
        "riddle", "dilemma", "pain_point", "single_thread", "quest", "montage");

    private final OpenAiModelClient model;

    /** 是否配置了模型名；false 时调用方跳过整片规划，直接走确定性 storyboard。 */
    public boolean enabled() {
        return model.modelName() != null && !model.modelName().isBlank();
    }

    /** 一次规划的全部产物：narrative / visual / storyboard 逐段落盘 data/render/&lt;jobId&gt;/。 */
    public record Treatment(String narrative, String visual, List<Map<String, Object>> shots) {

        /** 叙事母版（可空）：这条片按什么结构讲，镜头任务卡按母版措辞创作指令。 */
        public String storyTemplate() {
            try {
                return VISUAL_JSON.readTree(this.narrative).path("storyTemplate").asString("");
            } catch (RuntimeException e) {
                return "";
            }
        }

        public boolean vibe() {
            return flag("vibe");
        }

        public boolean noNarration() {
            return flag("noNarration");
        }

        private boolean flag(String key) {
            try {
                JsonNode visual = VISUAL_JSON.readTree(this.visual);
                return visual.path(key).asBoolean(false);
            } catch (RuntimeException e) {
                return false;
            }
        }
    }

    /**
     * 整片三段一次调用产出：故事观点、视觉世界、逐镜设计。
     *
     * <p>一次而不是三次：叙事和视觉本来就要互相咬合，拆三次调用会让视觉
     * 拿不到叙事刚定下的观点。模型一次给全，Java 分段校验。
     */
    public Treatment plan(ProductionRunVo run, String scriptJson, String datasetJson, ProfileRegistry.Profile profile,
                          ProductionBizType line, String storyAngle) {
        JsonNode script = JSON.readTree(scriptJson);
        var input = JSON.createObjectNode().put("line", line.name()).put("shotCount", script.path("scenes").size() + 1);
        input.putObject("profile").put("id", profile.id()).put("width", profile.width()).put("height", profile.height());
        input.set("script", script);
        if (datasetJson != null) {
            input.set("dataset", JSON.readTree(datasetJson));
        }
        if (storyAngle != null && !storyAngle.isBlank()) {
            input.put("storyAngle", storyAngle);
        }
        return parse(model.chat(run, "treatment", SYSTEM, input.toString()));
    }

    CreativeDirector creativeDirector() {
        return new CreativeDirector(model);
    }

    private static final String SYSTEM = resource("/prompt/video/treatment/treatment.md");

    public Treatment parseForTest(String reply) {
        return parse(reply);
    }

    private Treatment parse(String reply) {
        JsonNode node;
        try {
            node = JSON.readTree(ModelJson.unwrap(reply));
        } catch (RuntimeException e) {
            throw invalid("导演规划输出不是 JSON");
        }
        JsonNode narrative = node.path("narrative");
        JsonNode visual = node.path("visual");
        JsonNode shots = node.path("shots");
        if (!narrative.isObject() || !visual.isObject() || !shots.isArray()
            || shots.size() < MIN_SHOTS || shots.size() > MAX_SHOTS) {
            throw invalid("导演规划缺 narrative/visual/shots，或镜头数不在 " + MIN_SHOTS + "-" + MAX_SHOTS);
        }
        requireText(narrative.path("thesis"), "核心观点", 60);
        requireText(narrative.path("arc"), "体验弧", 160);
        requireText(narrative.path("hook"), "钩子设计", 100);
        // 母版可选：不选合法（数据线旧规划不受影响），选了必须是闭集词汇
        String storyTemplate = narrative.path("storyTemplate").asString("");
        if (!storyTemplate.isEmpty() && !STORY_TEMPLATES.contains(storyTemplate)) {
            throw invalid("叙事母版不在词汇闭集：" + storyTemplate);
        }
        requireText(visual.path("motif"), "视觉母题", 80);
        if (!visual.path("lensNotes").isArray() || visual.path("lensNotes").size() > 3) {
            throw invalid("镜头语言要点缺失或超过 3 条");
        }
        requireText(visual.path("motionDiscipline"), "运动纪律", 100);
        List<Map<String, Object>> parsed = new ArrayList<>();
        for (JsonNode shot : shots) {
            String id = shot.path("shotId").asString("");
            String treatment = shot.path("treatment").asString("");
            String syncMode = shot.path("syncMode").asString("line");
            if (!id.matches("s[1-9][0-9]{0,2}") || !TREATMENTS.contains(treatment)
                || !SYNC_MODES.contains(syncMode)) {
                throw invalid("镜头 " + id + " 的 id/treatment/syncMode 非法：" + treatment + "/" + syncMode);
            }
            requireText(shot.path("storyPurpose"), id + " 的画面目的", 60);
            requireText(shot.path("visualIntent"), id + " 的视觉意图", 120);
            List<String> techniques = new ArrayList<>();
            for (JsonNode technique : shot.path("techniques")) {
                techniques.add(technique.asString(""));
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("shotId", id);
            item.put("storyPurpose", shot.path("storyPurpose").asString());
            item.put("visualIntent", shot.path("visualIntent").asString());
            item.put("treatment", treatment);
            item.put("narrationText", shot.path("narrationText").asString());
            item.put("techniques", List.copyOf(techniques));
            item.put("syncMode", syncMode);
            parsed.add(item);
        }
        return new Treatment(narrative.toString(), visual.toString(), parsed);
    }

    private static boolean requireText(JsonNode node, String what, int max) {
        String text = node.asString("");
        if (text.isBlank() || text.length() > max) {
            throw invalid(what + " 缺失或超过 " + max + " 字");
        }
        return true;
    }

    private static HeronBusinessException invalid(String reason) {
        return new HeronBusinessException(409, "treatment_invalid", "导演规划不合法：" + reason);
    }

    /** 读取类路径提示词；缺失或不可读属于打包错误，直接失败，不静默降级。 */
    private static String resource(String path) {
        try (InputStream stream = TreatmentDirector.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("缺少提示词资源 " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("提示词资源不可读 " + path, e);
        }
    }
}
