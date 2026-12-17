package org.dromara.heron.article.quality;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 图文配图体检：对最终选定的配图做确定性事实检查。
 *
 * <p>只量事实、不打审美分：解码（选图时由 ImageInspector 完成）、分辨率下限、宽高比/裁切安全、
 * 重复图（dHash 汉明距离）。生成图已有 IllustrationGate 的机检，不在这里重复。
 * 任一失败即拒绝，缺图、授权不明由既有闸处理，不减配过关。</p>
 */
public final class ArticleVisualAudit {

    /** 短边下限（像素）：横竖图都不至于糊。 */
    public static final int MIN_SHORT_SIDE = 400;
    /** 长边下限（像素）。 */
    public static final int MIN_LONG_SIDE = 600;
    /** 可安全裁切的宽高比下限（宽/高）。 */
    public static final double MIN_ASPECT = 0.4;
    /** 可安全裁切的宽高比上限（宽/高）。 */
    public static final double MAX_ASPECT = 2.5;
    /** 重复图判定的 dHash 汉明距离上限，与选图去重口径一致。 */
    public static final int DUPLICATE_DISTANCE = 6;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ArticleVisualAudit() {
    }

    /**
     * 一张已选配图的确定性指标。
     *
     * @param route     实际路线：code（程序化）/ generate / search
     * @param template  程序化模板 id；生图与检索图为 null
     * @param theme     程序化主题；生图与检索图为 null
     * @param specHash  程序化 spec 指纹；生图与检索图为 null
     */
    public record ImageMetric(String assetId, String provider, String id, int width, int height, long differenceHash,
                              String route, String template, String theme, String specHash) {
        public ImageMetric(String assetId, String provider, String id, int width, int height, long differenceHash) {
            this(assetId, provider, id, width, height, differenceHash, routeOf(provider), null, null, null);
        }

        public static String routeOf(String provider) {
            if ("programmatic".equalsIgnoreCase(provider)) return "code";
            if ("illustration".equalsIgnoreCase(provider)) return "generate";
            return "search";
        }

        /** 未显式给路线时按 provider 推导，避免旧构造器把程序化图误记成检索图。 */
        public String effectiveRoute() {
            return route == null || route.isBlank() ? routeOf(provider) : route;
        }
    }

    /** 一条确定性体检发现。 */
    public record Finding(String code, String assetId, String message) {
    }

    /**
     * 配图体检结论。
     *
     * @param routes    资产 id → 实际路线（code / generate / search）
     * @param templates 资产 id → 程序化模板 id（非程序化图省略）
     */
    public record Report(boolean pass, List<Finding> findings, List<String> checked,
                         Map<String, String> routes, Map<String, String> templates) {

        public Report {
            findings = findings == null ? List.of() : List.copyOf(findings);
            checked = checked == null ? List.of() : List.copyOf(checked);
            routes = routes == null ? Map.of() : Map.copyOf(routes);
            templates = templates == null ? Map.of() : Map.copyOf(templates);
        }

        public Report(boolean pass, List<Finding> findings, List<String> checked) {
            this(pass, findings, checked, Map.of(), Map.of());
        }

        /** 体检结论写入质量报告：pass、检查过的配图、路线/模板与发现列表。 */
        public ObjectNode toJson() {
            ObjectNode node = JSON.createObjectNode();
            node.put("pass", pass);
            var checkedArray = node.putArray("checked");
            checked.forEach(checkedArray::add);
            var routeNode = node.putObject("routes");
            routes.forEach(routeNode::put);
            var templateNode = node.putObject("templates");
            templates.forEach(templateNode::put);
            var findingArray = node.putArray("findings");
            for (Finding finding : findings) {
                findingArray.addObject().put("code", finding.code())
                    .put("asset_id", finding.assetId()).put("message", finding.message());
            }
            return node;
        }
    }

    /**
     * 检查最终选图：尺寸、宽高比与重复图。
     *
     * @param metrics 资产 id 到指标的有序映射；为空或无可读图视为未通过
     * @return 体检报告
     */
    public static Report inspect(Map<String, ImageMetric> metrics) {
        List<Finding> findings = new ArrayList<>();
        if (metrics == null || metrics.isEmpty()) {
            findings.add(new Finding("article_visual_audit_missing", "",
                "配图体检：没有任何已选配图的指标"));
            return new Report(false, findings, List.of());
        }
        List<ImageMetric> values = new ArrayList<>(metrics.values());
        Map<String, String> routes = new LinkedHashMap<>();
        Map<String, String> templates = new LinkedHashMap<>();
        for (ImageMetric metric : values) {
            routes.put(metric.assetId(), metric.effectiveRoute());
            if (metric.template() != null && !metric.template().isBlank()) {
                templates.put(metric.assetId(), metric.template());
            }
            if ("programmatic".equalsIgnoreCase(metric.provider())) {
                if (!"code".equals(metric.effectiveRoute())) {
                    findings.add(new Finding("article_visual_audit_route", metric.assetId(),
                        "配图 " + metric.assetId() + " 是程序化渲染，实际路线必须是 code，实际为 "
                            + metric.effectiveRoute()));
                }
                if (metric.template() != null && metric.template().isBlank()) {
                    findings.add(new Finding("article_visual_audit_template", metric.assetId(),
                        "配图 " + metric.assetId() + " 缺少程序化模板 id"));
                }
            }
            if (metric.width() <= 0 || metric.height() <= 0) {
                findings.add(new Finding("article_visual_audit_decode", metric.assetId(),
                    "配图 " + metric.assetId() + " 尺寸非法（" + metric.width() + "x" + metric.height() + "）"));
                continue;
            }
            int shortSide = Math.min(metric.width(), metric.height());
            int longSide = Math.max(metric.width(), metric.height());
            if (shortSide < MIN_SHORT_SIDE || longSide < MIN_LONG_SIDE) {
                findings.add(new Finding("article_visual_audit_resolution", metric.assetId(),
                    "配图 " + metric.assetId() + " 分辨率 " + metric.width() + "x" + metric.height()
                        + " 低于下限（短边≥" + MIN_SHORT_SIDE + "、长边≥" + MIN_LONG_SIDE + "）"));
            }
            double ratio = (double) metric.width() / metric.height();
            if (ratio < MIN_ASPECT || ratio > MAX_ASPECT) {
                findings.add(new Finding("article_visual_audit_aspect", metric.assetId(),
                    "配图 " + metric.assetId() + " 宽高比 " + String.format(Locale.ROOT, "%.2f", ratio)
                        + " 超出可安全裁切范围 [" + MIN_ASPECT + "," + MAX_ASPECT + "]"));
            }
        }
        for (int i = 0; i < values.size(); i++) {
            for (int j = i + 1; j < values.size(); j++) {
                ImageMetric left = values.get(i);
                ImageMetric right = values.get(j);
                // 程序化图是确定性产物（id 区分），版式相近不等于重复照片；封面复用也走这里放行。
                if ("programmatic".equalsIgnoreCase(left.provider())
                    || "programmatic".equalsIgnoreCase(right.provider())) continue;
                if (Long.bitCount(left.differenceHash() ^ right.differenceHash()) <= DUPLICATE_DISTANCE) {
                    findings.add(new Finding("article_visual_audit_duplicate", right.assetId(),
                        "配图 " + right.assetId() + " 与配图 " + left.assetId() + " 近似重复（dHash 距离≤"
                            + DUPLICATE_DISTANCE + "）"));
                }
            }
        }
        return new Report(findings.isEmpty(), findings, List.copyOf(metrics.keySet()), routes, templates);
    }
}
