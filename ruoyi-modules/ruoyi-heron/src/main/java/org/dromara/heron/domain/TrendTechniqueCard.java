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
 * <p>四层与 AttentionContract 对齐：hook 决定看不看，retention 决定留不留，
 * payoff 决定值不值，share 决定传不传。旧模型输出没有四层时按旧字段降级，
 * 不把历史卡判死。
 *
 * @param hookType         钩子类型
 * @param firstShotSeconds 首镜时长（秒），必须非负
 * @param avgShotSeconds   平均镜头时长（秒），必须大于 0
 * @param cutRhythm        剪辑节奏描述
 * @param textStyle        文字风格描述
 * @param motionTypes      运动类型列表
 * @param infoDensity      信息密度描述
 * @param reusablePoints   可复用要点
 * @param notReusable      不能复用或复用会翻车的边界
 * @param heronTemplateFit 与 Heron 模板的适配说明
 * @param hook             钩子层：第一帧承诺与好奇缺口
 * @param retention        留存层：每秒变化数、re-hook 手法、流失点提示
 * @param payoff           兑现层：承诺在何时以什么方式兑现
 * @param share            分享层：什么触发转发、转发时替观众说了什么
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
    List<String> notReusable,
    String heronTemplateFit,
    HookLayer hook,
    RetentionLayer retention,
    PayoffLayer payoff,
    ShareLayer share) {

    /** 钩子层；{@code type} 与旧字段 hookType 同义，便于单独读。 */
    public record HookLayer(String type, String firstFramePromise, String curiosityGap) { }

    /** 留存层；beatDensity 是每秒可见变化数，devices 是每 2–3 秒 re-hook 的手法。 */
    public record RetentionLayer(double beatDensity, List<String> devices, String cliffNote) { }

    /** 兑现层；atSeconds 是承诺兑现的大致秒数。 */
    public record PayoffLayer(String type, double atSeconds, String promise) { }

    /** 分享层；identityLine 是观众转发时借用的那句话。 */
    public record ShareLayer(String trigger, String identityLine) { }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public TrendTechniqueCard {
        motionTypes = motionTypes == null ? List.of() : List.copyOf(motionTypes);
        reusablePoints = reusablePoints == null ? List.of() : List.copyOf(reusablePoints);
        notReusable = notReusable == null ? List.of() : List.copyOf(notReusable);
        hook = hook == null ? new HookLayer("", "", "") : hook;
        retention = retention == null ? new RetentionLayer(0, List.of(), "") : retention;
        payoff = payoff == null ? new PayoffLayer("", 0, "") : payoff;
        share = share == null ? new ShareLayer("", "") : share;
    }

    /** 兼容旧 9 参构造：没有四层时用旧字段降级，保持历史调用点可编译。 */
    public TrendTechniqueCard(String hookType, double firstShotSeconds, double avgShotSeconds, String cutRhythm,
                              String textStyle, List<String> motionTypes, String infoDensity,
                              List<String> reusablePoints, String heronTemplateFit) {
        this(hookType, firstShotSeconds, avgShotSeconds, cutRhythm, textStyle, motionTypes, infoDensity,
            reusablePoints, List.of(), heronTemplateFit,
            new HookLayer(hookType, "", ""),
            new RetentionLayer(beatDensityOf(avgShotSeconds), List.of(), ""),
            new PayoffLayer("", 0, ""), new ShareLayer("", ""));
    }

    /**
     * 从模型输出中解析技法卡：截取首个左花括号到最后一个右花括号之间的 JSON 对象并逐字段校验。
     *
     * <p>四层字段缺失时按旧卡降级，保证 prompt 升级不会把历史输出判死；一旦给出就必须合法。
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
        String hookType = text(root, "hookType", 120);
        double first = number(root, "firstShotSeconds");
        double average = number(root, "avgShotSeconds");
        if (first < 0 || average <= 0) {
            throw new IllegalArgumentException("firstShotSeconds 必须非负，avgShotSeconds 必须大于 0");
        }
        return new TrendTechniqueCard(
            hookType,
            first,
            average,
            text(root, "cutRhythm", 200),
            text(root, "textStyle", 200),
            strings(root, "motionTypes", 20, 120),
            text(root, "infoDensity", 120),
            strings(root, "reusablePoints", 20, 500),
            optionalStrings(root, "notReusable", 20, 500),
            text(root, "heronTemplateFit", 1000),
            hook(root.path("hook"), hookType),
            retention(root.path("retention"), average),
            payoff(root.path("payoff")),
            share(root.path("share")));
    }

    /** 转成有序 Map，键顺序与契约一致；四层用扁平键，横向汇总可直接读。 */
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
        values.put("notReusable", notReusable);
        values.put("hookFirstFramePromise", hook.firstFramePromise());
        values.put("hookCuriosityGap", hook.curiosityGap());
        values.put("retentionBeatDensity", retention.beatDensity());
        values.put("retentionDevices", retention.devices());
        values.put("retentionCliffNote", retention.cliffNote());
        values.put("payoffType", payoff.type());
        values.put("payoffAtSeconds", payoff.atSeconds());
        values.put("payoffPromise", payoff.promise());
        values.put("shareTrigger", share.trigger());
        values.put("shareIdentityLine", share.identityLine());
        return values;
    }

    /** 落库/落文件的规范化 JSON，与 {@link #toMap()} 同口径。 */
    public String json() {
        return JSON.writeValueAsString(toMap());
    }

    private static HookLayer hook(JsonNode node, String hookType) {
        if (!node.isObject()) {
            return new HookLayer(hookType, "", "");
        }
        return new HookLayer(optionalText(node, "type", 120, hookType),
            optionalText(node, "firstFramePromise", 300, ""),
            optionalText(node, "curiosityGap", 300, ""));
    }

    private static RetentionLayer retention(JsonNode node, double average) {
        if (!node.isObject()) {
            return new RetentionLayer(beatDensityOf(average), List.of(), "");
        }
        return new RetentionLayer(optionalNumber(node, "beatDensity", beatDensityOf(average)),
            optionalStrings(node, "devices", 12, 200),
            optionalText(node, "cliffNote", 300, ""));
    }

    private static PayoffLayer payoff(JsonNode node) {
        if (!node.isObject()) {
            return new PayoffLayer("", 0, "");
        }
        return new PayoffLayer(optionalText(node, "type", 80, ""),
            optionalNumber(node, "atSeconds", 0),
            optionalText(node, "promise", 300, ""));
    }

    private static ShareLayer share(JsonNode node) {
        if (!node.isObject()) {
            return new ShareLayer("", "");
        }
        return new ShareLayer(optionalText(node, "trigger", 200, ""),
            optionalText(node, "identityLine", 200, ""));
    }

    private static double beatDensityOf(double average) {
        return average <= 0 ? 0 : Math.round(10.0 / average) / 10.0;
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

    private static String optionalText(JsonNode root, String field, int max, String fallback) {
        JsonNode value = root.path(field);
        if (!value.isString() || value.asString().isBlank()) {
            return fallback;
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

    private static double optionalNumber(JsonNode root, String field, double fallback) {
        JsonNode value = root.path(field);
        if (!value.isNumber() || !Double.isFinite(value.asDouble()) || value.asDouble() < 0) {
            return fallback;
        }
        return value.asDouble();
    }

    private static List<String> strings(JsonNode root, String field, int maxItems, int maxLength) {
        List<String> result = optionalStrings(root, field, maxItems, maxLength);
        if (result.isEmpty()) {
            throw new IllegalArgumentException("技法卡 " + field + " 必须是 1 到 " + maxItems + " 项的数组");
        }
        return result;
    }

    private static List<String> optionalStrings(JsonNode root, String field, int maxItems, int maxLength) {
        JsonNode value = root.path(field);
        if (!value.isArray() || value.isEmpty()) {
            return List.of();
        }
        if (value.size() > maxItems) {
            throw new IllegalArgumentException("技法卡 " + field + " 超过 " + maxItems + " 项");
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
