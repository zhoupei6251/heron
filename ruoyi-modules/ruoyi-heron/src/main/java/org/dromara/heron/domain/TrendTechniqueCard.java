package org.dromara.heron.domain;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 从一条爆款拆解中归纳出的技法卡。
 *
 * <p>由 {@link #parse(String)} 从模型输出解析并校验，字段上限见各解析分支。
 *
 * @param hookType         钩子类型
 * @param firstShotSeconds 首镜时长（秒），必须非负
 * @param avgShotSeconds   平均镜头时长（秒），必须大于 0
 * @param cutRhythm        剪辑节奏描述
 * @param textStyle        文字风格描述
 * @param motionTypes      运动类型列表
 * @param infoDensity      信息密度描述
 * @param reusablePoints   可复用要点
 * @param heronTemplateFit 与 Heron 模板的适配说明
 */
public record TrendTechniqueCard(
    String hookType,
    double firstShotSeconds,
    double avgShotSeconds,
    String cutRhythm,
    String textStyle,
    List<String> motionTypes,
    String infoDensity,
    List<String> reusablePoints,
    String heronTemplateFit) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * 从模型输出中解析技法卡：截取首个左花括号到最后一个右花括号之间的 JSON 对象并逐字段校验。
     *
     * @param text 模型原始输出，允许前后带说明文字
     * @return 解析并校验通过的技法卡
     * @throws IllegalArgumentException 输出为空、不是 JSON 对象、字段缺失/越界，或时长非法
     */
    public static TrendTechniqueCard parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("技法卡输出为空");
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("技法卡不是 JSON 对象");
        }
        JsonNode root;
        try {
            root = JSON.readTree(text.substring(start, end + 1));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("技法卡 JSON 无法解析", e);
        }
        double first = number(root, "firstShotSeconds");
        double average = number(root, "avgShotSeconds");
        if (first < 0 || average <= 0) {
            throw new IllegalArgumentException("firstShotSeconds 必须非负，avgShotSeconds 必须大于 0");
        }
        return new TrendTechniqueCard(
            text(root, "hookType", 120),
            first,
            average,
            text(root, "cutRhythm", 200),
            text(root, "textStyle", 200),
            strings(root, "motionTypes", 20, 120),
            text(root, "infoDensity", 120),
            strings(root, "reusablePoints", 20, 500),
            text(root, "heronTemplateFit", 1000));
    }

    /** 转成有序 Map，键顺序与契约一致。 */
    public Map<String, Object> toMap() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("hookType", hookType);
        values.put("firstShotSeconds", firstShotSeconds);
        values.put("avgShotSeconds", avgShotSeconds);
        values.put("cutRhythm", cutRhythm);
        values.put("textStyle", textStyle);
        values.put("motionTypes", motionTypes);
        values.put("infoDensity", infoDensity);
        values.put("reusablePoints", reusablePoints);
        values.put("heronTemplateFit", heronTemplateFit);
        return values;
    }

    /** 落库/落文件的规范化 JSON，与 {@link #toMap()} 同口径。 */
    public String json() {
        return JSON.writeValueAsString(toMap());
    }

    private static String text(JsonNode root, String field, int max) {
        JsonNode value = root.path(field);
        if (!value.isString() || value.asString().isBlank()) {
            throw new IllegalArgumentException("技法卡缺少 " + field);
        }
        String text = value.asString().strip();
        if (text.length() > max) {
            throw new IllegalArgumentException("技法卡字段 " + field + " 超过 " + max + " 字");
        }
        return text;
    }

    private static double number(JsonNode root, String field) {
        JsonNode value = root.path(field);
        if (!value.isNumber() || !Double.isFinite(value.asDouble())) {
            throw new IllegalArgumentException("技法卡缺少合法数字 " + field);
        }
        return value.asDouble();
    }

    private static List<String> strings(JsonNode root, String field, int maxItems, int maxLength) {
        JsonNode value = root.path(field);
        if (!value.isArray() || value.isEmpty() || value.size() > maxItems) {
            throw new IllegalArgumentException("技法卡 " + field + " 必须是 1 到 " + maxItems + " 项的数组");
        }
        List<String> result = new ArrayList<>();
        for (JsonNode item : value) {
            if (!item.isString() || item.asString().isBlank() || item.asString().length() > maxLength) {
                throw new IllegalArgumentException("技法卡 " + field + " 含非法项");
            }
            result.add(item.asString().strip());
        }
        return List.copyOf(result);
    }
}
