package org.dromara.heron.studio.quality;

import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 可测量的视觉检查：先量，再让视觉模型判断“有没有传达意思”。
 *
 * <p>这里的每条检查都只依赖渲染产物和分镜元数据，不调用模型，因此可重放、可单测、
 * 能在报告里写清 measured / threshold。缺少某项元数据时返回 {@link Status#SKIPPED}，
 * 不把“没量到”伪装成“通过”。检查码与失败码是稳定契约，前端和 Golden 账本直接消费。
 */
public final class ObjectiveVisualChecks {

    public static final String SUBJECT_TOO_SMALL = "subject_too_small";
    public static final String LAYER_SEAM_UNREADABLE = "layer_seam_unreadable";
    public static final String WORLD_PALETTE_DRIFT = "world_palette_drift";
    public static final String MOTIF_DRIFT = "motif_drift";
    public static final String CAPTION_ACTION_MISMATCH = "caption_action_mismatch";
    public static final String TEXT_OVERFLOW = "text_overflow";
    public static final String FREEZE_OR_BLACK = "freeze_or_black";
    public static final String SCENE_CUT_MISSING = "scene_cut_missing";

    private static final double MIN_SUBJECT_AREA_RATIO = 0.18;
    private static final double MIN_SEAM_EDGE_RATIO = 0.08;
    private static final double MAX_PALETTE_DELTA_E = 18.0;
    private static final double MIN_MOTION_RATIO = 0.01;
    private static final double MIN_MEAN_LUMA = 12.0;
    private static final double SAFE_AREA_RATIO = 0.90;
    private static final int MIN_FONT_PX = 18;
    private static final double SCENE_CUT_SCORE = 0.35;

    private static final Pattern HEX = Pattern.compile("#?([0-9a-fA-F]{6})");
    private static final Set<String> ACTION_VERBS = Set.of(
        "折", "叠", "切", "倒", "升", "降", "转", "推", "拉", "落", "浮", "裂", "合",
        "展开", "收", "穿", "压", "弹", "摆", "照", "量", "翻", "撕", "拼", "挤", "滴");

    public ObjectiveVisualChecks() {
    }

    /** 检查状态。SKIPPED 表示输入不足，不是通过。 */
    public enum Status {
        PASSED, FAILED, SKIPPED
    }

    /**
     * 一条检查结果。
     *
     * @param code      稳定检查码，同时也是失败码
     * @param status    结果
     * @param frameId   定位到镜头/帧
     * @param measured  实测值，写进 QualityReport
     * @param threshold 判定阈值
     * @param message   人可读原因；PASSED 时为空串
     */
    public record Check(String code, Status status, String frameId,
                        Map<String, Object> measured, Map<String, Object> threshold, String message) {
    }

    /**
     * 一次镜头检查的证据包。所有字段都可空；可空字段缺失时对应检查 SKIPPED。
     */
    public record ShotEvidence(String shotId,
                               Path frame,
                               Path previousFrame,
                               Rectangle subjectBox,
                               Rectangle seamBox,
                               List<String> worldPalette,
                               String caption,
                               String actionPlan,
                               String componentId,
                               String topologyJson,
                               String expectedMotifHash,
                               Rectangle textBox,
                               Integer fontSizePx,
                               List<Double> sceneScores,
                               Integer expectedCuts) {

        public static Builder builder(String shotId) {
            return new Builder(shotId);
        }

        public static final class Builder {
            private final String shotId;
            private Path frame;
            private Path previousFrame;
            private Rectangle subjectBox;
            private Rectangle seamBox;
            private List<String> worldPalette = List.of();
            private String caption;
            private String actionPlan;
            private String componentId;
            private String topologyJson;
            private String expectedMotifHash;
            private Rectangle textBox;
            private Integer fontSizePx;
            private List<Double> sceneScores = List.of();
            private Integer expectedCuts;

            private Builder(String shotId) {
                this.shotId = shotId;
            }

            public Builder frame(Path value) { this.frame = value; return this; }
            public Builder previousFrame(Path value) { this.previousFrame = value; return this; }
            public Builder subjectBox(Rectangle value) { this.subjectBox = value; return this; }
            public Builder seamBox(Rectangle value) { this.seamBox = value; return this; }
            public Builder worldPalette(List<String> value) { this.worldPalette = value == null ? List.of() : value; return this; }
            public Builder caption(String value) { this.caption = value; return this; }
            public Builder actionPlan(String value) { this.actionPlan = value; return this; }
            public Builder componentId(String value) { this.componentId = value; return this; }
            public Builder topologyJson(String value) { this.topologyJson = value; return this; }
            public Builder expectedMotifHash(String value) { this.expectedMotifHash = value; return this; }
            public Builder textBox(Rectangle value) { this.textBox = value; return this; }
            public Builder fontSizePx(Integer value) { this.fontSizePx = value; return this; }
            public Builder sceneScores(List<Double> value) { this.sceneScores = value == null ? List.of() : value; return this; }
            public Builder expectedCuts(Integer value) { this.expectedCuts = value; return this; }

            public ShotEvidence build() {
                return new ShotEvidence(shotId, frame, previousFrame, subjectBox, seamBox, worldPalette,
                    caption, actionPlan, componentId, topologyJson, expectedMotifHash, textBox, fontSizePx,
                    sceneScores, expectedCuts);
            }
        }
    }

    /** 按证据包跑全部检查；每条检查都返回 PASSED / FAILED / SKIPPED。 */
    public List<Check> runAll(ShotEvidence evidence) {
        if (evidence == null) {
            return List.of();
        }
        List<Check> checks = new ArrayList<>();
        checks.add(subjectArea(evidence));
        checks.add(layerSeam(evidence));
        checks.add(paletteMatch(evidence));
        checks.add(motifHash(evidence));
        checks.add(captionAction(evidence));
        checks.add(textSafe(evidence));
        checks.add(motionOrBlack(evidence));
        checks.add(sceneCut(evidence));
        return checks;
    }

    public Check subjectArea(ShotEvidence evidence) {
        if (evidence.subjectBox() == null) {
            return skipped(SUBJECT_TOO_SMALL, evidence.shotId(), "缺少主体 bbox");
        }
        BufferedImage image = read(evidence.frame());
        if (image == null) {
            return skipped(SUBJECT_TOO_SMALL, evidence.shotId(), "缺少渲染帧");
        }
        Rectangle box = clamp(evidence.subjectBox(), image.getWidth(), image.getHeight());
        double ratio = box.isEmpty() ? 0.0 : (double) box.width * box.height / (image.getWidth() * image.getHeight());
        Map<String, Object> measured = Map.of("areaRatio", round(ratio), "frame", image.getWidth() + "x" + image.getHeight());
        Map<String, Object> threshold = Map.of("minAreaRatio", MIN_SUBJECT_AREA_RATIO);
        return ratio >= MIN_SUBJECT_AREA_RATIO
            ? passed(SUBJECT_TOO_SMALL, evidence.shotId(), measured, threshold)
            : failed(SUBJECT_TOO_SMALL, evidence.shotId(), measured, threshold, "主体面积占比 " + round(ratio) + " 低于 " + MIN_SUBJECT_AREA_RATIO);
    }

    public Check layerSeam(ShotEvidence evidence) {
        if (evidence.seamBox() == null) {
            return skipped(LAYER_SEAM_UNREADABLE, evidence.shotId(), "缺少层叠接缝区域");
        }
        BufferedImage image = read(evidence.frame());
        if (image == null) {
            return skipped(LAYER_SEAM_UNREADABLE, evidence.shotId(), "缺少渲染帧");
        }
        Rectangle box = clamp(evidence.seamBox(), image.getWidth(), image.getHeight());
        double ratio = edgeRatio(image, box);
        Map<String, Object> measured = Map.of("edgeRatio", round(ratio));
        Map<String, Object> threshold = Map.of("minEdgeRatio", MIN_SEAM_EDGE_RATIO);
        return ratio >= MIN_SEAM_EDGE_RATIO
            ? passed(LAYER_SEAM_UNREADABLE, evidence.shotId(), measured, threshold)
            : failed(LAYER_SEAM_UNREADABLE, evidence.shotId(), measured, threshold, "层叠接缝边缘密度 " + round(ratio) + " 低于 " + MIN_SEAM_EDGE_RATIO);
    }

    public Check paletteMatch(ShotEvidence evidence) {
        if (evidence.worldPalette() == null || evidence.worldPalette().isEmpty()) {
            return skipped(WORLD_PALETTE_DRIFT, evidence.shotId(), "缺少 world palette");
        }
        BufferedImage image = read(evidence.frame());
        if (image == null) {
            return skipped(WORLD_PALETTE_DRIFT, evidence.shotId(), "缺少渲染帧");
        }
        List<double[]> labs = new ArrayList<>();
        for (String hex : evidence.worldPalette()) {
            Integer rgb = parseHex(hex);
            if (rgb != null) {
                labs.add(lab(rgb));
            }
        }
        if (labs.isEmpty()) {
            return skipped(WORLD_PALETTE_DRIFT, evidence.shotId(), "palette 无可解析颜色");
        }
        int[] corners = corners(image);
        double min = Double.MAX_VALUE;
        for (int rgb : corners) {
            double[] lab = lab(rgb);
            for (double[] target : labs) {
                min = Math.min(min, deltaE76(lab, target));
            }
        }
        Map<String, Object> measured = Map.of("minDeltaE", round(min), "paletteSize", labs.size());
        Map<String, Object> threshold = Map.of("maxDeltaE", MAX_PALETTE_DELTA_E);
        return min <= MAX_PALETTE_DELTA_E
            ? passed(WORLD_PALETTE_DRIFT, evidence.shotId(), measured, threshold)
            : failed(WORLD_PALETTE_DRIFT, evidence.shotId(), measured, threshold, "四角颜色与 world palette 最小 ΔE=" + round(min) + "，超过 " + MAX_PALETTE_DELTA_E);
    }

    public Check motifHash(ShotEvidence evidence) {
        if (isBlank(evidence.componentId()) || isBlank(evidence.topologyJson()) || isBlank(evidence.expectedMotifHash())) {
            return skipped(MOTIF_DRIFT, evidence.shotId(), "缺少 componentId / topology / expected hash");
        }
        String actual = sha256(evidence.componentId() + "|" + evidence.topologyJson().replaceAll("\\s+", ""));
        Map<String, Object> measured = Map.of("hash", actual);
        Map<String, Object> threshold = Map.of("expectedHash", evidence.expectedMotifHash());
        return actual.equalsIgnoreCase(evidence.expectedMotifHash())
            ? passed(MOTIF_DRIFT, evidence.shotId(), measured, threshold)
            : failed(MOTIF_DRIFT, evidence.shotId(), measured, threshold, "母题结构哈希漂移");
    }

    public Check captionAction(ShotEvidence evidence) {
        if (isBlank(evidence.caption()) || isBlank(evidence.actionPlan())) {
            return skipped(CAPTION_ACTION_MISMATCH, evidence.shotId(), "缺少 caption 或 action plan");
        }
        String caption = evidence.caption().toLowerCase(Locale.ROOT);
        String plan = evidence.actionPlan().toLowerCase(Locale.ROOT);
        List<String> shared = new ArrayList<>();
        for (String verb : ACTION_VERBS) {
            if (caption.contains(verb) && plan.contains(verb)) {
                shared.add(verb);
            }
        }
        Map<String, Object> measured = Map.of("sharedVerbs", shared);
        Map<String, Object> threshold = Map.of("minSharedVerbs", 1);
        return !shared.isEmpty()
            ? passed(CAPTION_ACTION_MISMATCH, evidence.shotId(), measured, threshold)
            : failed(CAPTION_ACTION_MISMATCH, evidence.shotId(), measured, threshold, "caption 的动作在 action plan 中找不到对应动作");
    }

    public Check textSafe(ShotEvidence evidence) {
        if (evidence.textBox() == null || evidence.fontSizePx() == null) {
            return skipped(TEXT_OVERFLOW, evidence.shotId(), "缺少字幕 bbox 或字号");
        }
        BufferedImage image = read(evidence.frame());
        if (image == null) {
            return skipped(TEXT_OVERFLOW, evidence.shotId(), "缺少渲染帧");
        }
        int safeW = (int) Math.floor(image.getWidth() * SAFE_AREA_RATIO);
        int safeH = (int) Math.floor(image.getHeight() * SAFE_AREA_RATIO);
        Rectangle safe = new Rectangle((image.getWidth() - safeW) / 2, (image.getHeight() - safeH) / 2, safeW, safeH);
        boolean inside = safe.contains(evidence.textBox());
        boolean readable = evidence.fontSizePx() >= MIN_FONT_PX;
        Map<String, Object> measured = Map.of("textBox", evidence.textBox().toString(), "fontSizePx", evidence.fontSizePx());
        Map<String, Object> threshold = Map.of("safeArea", safe.toString(), "minFontPx", MIN_FONT_PX);
        return inside && readable
            ? passed(TEXT_OVERFLOW, evidence.shotId(), measured, threshold)
            : failed(TEXT_OVERFLOW, evidence.shotId(), measured, threshold,
                !inside ? "字幕超出 90% 安全区" : "字号 " + evidence.fontSizePx() + " 小于 " + MIN_FONT_PX);
    }

    public Check motionOrBlack(ShotEvidence evidence) {
        BufferedImage current = read(evidence.frame());
        if (current == null) {
            return skipped(FREEZE_OR_BLACK, evidence.shotId(), "缺少渲染帧");
        }
        double luma = meanLuma(current);
        if (luma < MIN_MEAN_LUMA) {
            return failed(FREEZE_OR_BLACK, evidence.shotId(), Map.of("meanLuma", round(luma)),
                Map.of("minMeanLuma", MIN_MEAN_LUMA), "黑帧：平均亮度 " + round(luma));
        }
        BufferedImage previous = read(evidence.previousFrame());
        if (previous == null) {
            return skipped(FREEZE_OR_BLACK, evidence.shotId(), "缺少前一帧，无法判断冻帧");
        }
        if (previous.getWidth() != current.getWidth() || previous.getHeight() != current.getHeight()) {
            return skipped(FREEZE_OR_BLACK, evidence.shotId(), "相邻帧尺寸不一致");
        }
        double changed = changedRatio(previous, current);
        Map<String, Object> measured = Map.of("changedRatio", round(changed), "meanLuma", round(luma));
        Map<String, Object> threshold = Map.of("minChangedRatio", MIN_MOTION_RATIO, "minMeanLuma", MIN_MEAN_LUMA);
        return changed >= MIN_MOTION_RATIO
            ? passed(FREEZE_OR_BLACK, evidence.shotId(), measured, threshold)
            : failed(FREEZE_OR_BLACK, evidence.shotId(), measured, threshold, "冻帧：相邻帧变化比例 " + round(changed));
    }

    public Check sceneCut(ShotEvidence evidence) {
        if (evidence.sceneScores() == null || evidence.sceneScores().isEmpty() || evidence.expectedCuts() == null) {
            return skipped(SCENE_CUT_MISSING, evidence.shotId(), "缺少 scene score 或预期切点数");
        }
        long cuts = evidence.sceneScores().stream().filter(score -> score != null && score >= SCENE_CUT_SCORE).count();
        Map<String, Object> measured = Map.of("cuts", cuts, "scores", evidence.sceneScores());
        Map<String, Object> threshold = Map.of("expectedCuts", evidence.expectedCuts(), "score", SCENE_CUT_SCORE);
        return cuts == evidence.expectedCuts()
            ? passed(SCENE_CUT_MISSING, evidence.shotId(), measured, threshold)
            : failed(SCENE_CUT_MISSING, evidence.shotId(), measured, threshold,
                "硬切点 " + cuts + " 与分镜预期 " + evidence.expectedCuts() + " 不一致");
    }

    private static Check passed(String code, String frameId, Map<String, Object> measured, Map<String, Object> threshold) {
        return new Check(code, Status.PASSED, frameId, measured, threshold, "");
    }

    private static Check failed(String code, String frameId, Map<String, Object> measured,
                                Map<String, Object> threshold, String message) {
        return new Check(code, Status.FAILED, frameId, measured, threshold, message);
    }

    private static Check skipped(String code, String frameId, String reason) {
        return new Check(code, Status.SKIPPED, frameId, Map.of(), Map.of(), reason);
    }

    private static BufferedImage read(Path path) {
        if (path == null || !Files.isRegularFile(path)) {
            return null;
        }
        try {
            return ImageIO.read(path.toFile());
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Rectangle clamp(Rectangle box, int width, int height) {
        int x = Math.max(0, Math.min(box.x, width));
        int y = Math.max(0, Math.min(box.y, height));
        int w = Math.max(0, Math.min(box.width, width - x));
        int h = Math.max(0, Math.min(box.height, height - y));
        return new Rectangle(x, y, w, h);
    }

    private static double edgeRatio(BufferedImage image, Rectangle box) {
        if (box.isEmpty()) {
            return 0.0;
        }
        long edges = 0;
        long samples = 0;
        for (int y = box.y; y < box.y + box.height - 1; y++) {
            for (int x = box.x; x < box.x + box.width - 1; x++) {
                int current = luminance(image.getRGB(x, y));
                int right = luminance(image.getRGB(x + 1, y));
                int down = luminance(image.getRGB(x, y + 1));
                if (Math.abs(current - right) > 24 || Math.abs(current - down) > 24) {
                    edges++;
                }
                samples++;
            }
        }
        return samples == 0 ? 0.0 : (double) edges / samples;
    }

    private static int[] corners(BufferedImage image) {
        int insetX = Math.max(1, image.getWidth() / 20);
        int insetY = Math.max(1, image.getHeight() / 20);
        int[] xs = {insetX, image.getWidth() - 1 - insetX};
        int[] ys = {insetY, image.getHeight() - 1 - insetY};
        int[] values = new int[4];
        int index = 0;
        for (int y : ys) {
            for (int x : xs) {
                values[index++] = image.getRGB(x, y);
            }
        }
        return values;
    }

    private static double meanLuma(BufferedImage image) {
        long total = 0;
        long count = 0;
        for (int y = 0; y < image.getHeight(); y += 2) {
            for (int x = 0; x < image.getWidth(); x += 2) {
                total += luminance(image.getRGB(x, y));
                count++;
            }
        }
        return count == 0 ? 0.0 : (double) total / count;
    }

    private static double changedRatio(BufferedImage first, BufferedImage second) {
        long changed = 0;
        long total = 0;
        for (int y = 0; y < first.getHeight(); y += 4) {
            for (int x = 0; x < first.getWidth(); x += 4) {
                int a = first.getRGB(x, y);
                int b = second.getRGB(x, y);
                int diff = Math.abs(((a >> 16) & 0xff) - ((b >> 16) & 0xff))
                    + Math.abs(((a >> 8) & 0xff) - ((b >> 8) & 0xff))
                    + Math.abs((a & 0xff) - (b & 0xff));
                if (diff > 24) {
                    changed++;
                }
                total++;
            }
        }
        return total == 0 ? 0.0 : (double) changed / total;
    }

    private static int luminance(int rgb) {
        int r = (rgb >> 16) & 0xff;
        int g = (rgb >> 8) & 0xff;
        int b = rgb & 0xff;
        return (int) Math.round(0.2126 * r + 0.7152 * g + 0.0722 * b);
    }

    private static Integer parseHex(String value) {
        if (value == null) {
            return null;
        }
        Matcher matcher = HEX.matcher(value.trim());
        if (!matcher.matches()) {
            return null;
        }
        return Integer.parseInt(matcher.group(1), 16);
    }

    private static double[] lab(int rgb) {
        double r = linear(((rgb >> 16) & 0xff) / 255.0);
        double g = linear(((rgb >> 8) & 0xff) / 255.0);
        double b = linear((rgb & 0xff) / 255.0);
        double x = (r * 0.4124 + g * 0.3576 + b * 0.1805) / 0.95047;
        double y = (r * 0.2126 + g * 0.7152 + b * 0.0722);
        double z = (r * 0.0193 + g * 0.1192 + b * 0.9505) / 1.08883;
        double fx = pivot(x);
        double fy = pivot(y);
        double fz = pivot(z);
        return new double[]{116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz)};
    }

    private static double linear(double value) {
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    private static double pivot(double value) {
        return value > 0.008856 ? Math.cbrt(value) : (903.3 * value + 16) / 116;
    }

    private static double deltaE76(double[] first, double[] second) {
        double dl = first[0] - second[0];
        double da = first[1] - second[1];
        double db = first[2] - second[2];
        return Math.sqrt(dl * dl + da * da + db * db);
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
