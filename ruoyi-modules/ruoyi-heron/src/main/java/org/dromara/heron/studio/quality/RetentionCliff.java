package org.dromara.heron.studio.quality;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.bo.ProductionProcessBo;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.support.ProductionProcessService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * 离线留存曲线：按 1 秒粒度抽帧，标出「画面几乎不动」和「运动量骤降」的时间点。
 *
 * <p>它只产出观察，不参与硬闸。真正的留存要靠平台回填；这里做的是在发布前
 * 把「可能被划走」的位置指出来，避免把一条中段静止的片子直接发出去。
 */
public final class RetentionCliff {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration TIMEOUT = Duration.ofSeconds(180);
    private static final int SAMPLE_WIDTH = 90;
    private static final int SAMPLE_HEIGHT = 160;
    private static final double STILL_MOTION = 0.6;
    private static final double DROP_RATIO = 0.35;

    private RetentionCliff() {
    }

    /**
     * 抽帧并写出 {@code retention-cliff.json}；分析失败只返回 null，不阻断交付。
     *
     * @param durationSeconds 成片时长；非正数或超过 15 分钟直接跳过
     * @param outputDirectory 产物目录，函数会在其下新建 retention-cliff/
     */
    public static JsonNode analyze(ProductionProcessService processes, ProductionRunVo run, Path work, Path finalFile,
                                   double durationSeconds, Path outputDirectory) {
        if (durationSeconds <= 0 || durationSeconds > 900) {
            return null;
        }
        Path dir = outputDirectory.resolve("retention-cliff");
        try {
            Files.createDirectories(dir);
            clearOldFrames(dir);
            int frames = (int) Math.ceil(durationSeconds);
            List<String> args = new ArrayList<>(List.of("-y", "-loglevel", "error",
                "-i", relative(work, finalFile), "-vf", "fps=1,scale=" + SAMPLE_WIDTH + ":-2",
                "-frames:v", String.valueOf(frames), relative(work, dir) + "/frame-%03d.png"));
            ProductionProcessVo result = processes.run(run, new ProductionProcessBo("ffmpeg", args, work, TIMEOUT));
            if (result.exitCode() != 0) {
                return null;
            }
            List<Path> files;
            try (Stream<Path> stream = Files.list(dir)) {
                files = stream.filter(path -> path.getFileName().toString().endsWith(".png"))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString())).toList();
            }
            if (files.isEmpty()) {
                return null;
            }
            List<Sample> samples = readSamples(files);
            ObjectNode root = JSON.createObjectNode();
            root.put("schemaVersion", "retention-cliff/1");
            root.put("durationMs", Math.round(durationSeconds * 1000));
            root.put("sampledSeconds", samples.size());
            root.set("samples", sampleArray(samples));
            root.set("cliffs", cliffs(samples));
            root.put("note", "离线观察，不参与硬闸；5 秒留存仍以平台回填为准");
            Files.writeString(outputDirectory.resolve("retention-cliff.json"), root.toString(), StandardCharsets.UTF_8);
            return root;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static List<Sample> readSamples(List<Path> files) throws IOException {
        List<Sample> samples = new ArrayList<>();
        int[] previous = null;
        for (int index = 0; index < files.size(); index++) {
            BufferedImage image = ImageIO.read(files.get(index).toFile());
            if (image == null) {
                continue;
            }
            int[] pixels = pixels(image);
            double motion = previous == null ? 0 : motion(previous, pixels);
            samples.add(new Sample(index + 1, round(motion), round(density(pixels))));
            previous = pixels;
        }
        return samples;
    }

    private static int[] pixels(BufferedImage image) {
        BufferedImage small = new BufferedImage(SAMPLE_WIDTH, SAMPLE_HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = small.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, 0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT, null);
        } finally {
            graphics.dispose();
        }
        return small.getRGB(0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT, null, 0, SAMPLE_WIDTH);
    }

    /** 相邻帧平均灰度差，归一到 0–100；数字只用来找突变，不是审美分。 */
    private static double motion(int[] previous, int[] current) {
        long sum = 0;
        for (int index = 0; index < current.length; index++) {
            sum += Math.abs(gray(previous[index]) - gray(current[index]));
        }
        return sum * 100.0 / (current.length * 255.0);
    }

    /** 与四角背景色差异明显的像素占比，粗略代表画面信息量。 */
    private static double density(int[] pixels) {
        int background = averageCorners(pixels);
        int different = 0;
        for (int pixel : pixels) {
            if (distance(pixel, background) > 40) {
                different++;
            }
        }
        return different * 100.0 / pixels.length;
    }

    private static int averageCorners(int[] pixels) {
        int[] corners = {pixels[0], pixels[SAMPLE_WIDTH - 1], pixels[pixels.length - SAMPLE_WIDTH],
            pixels[pixels.length - 1]};
        int red = 0;
        int green = 0;
        int blue = 0;
        for (int pixel : corners) {
            red += pixel >> 16 & 0xff;
            green += pixel >> 8 & 0xff;
            blue += pixel & 0xff;
        }
        return (red / 4) << 16 | (green / 4) << 8 | blue / 4;
    }

    private static int distance(int left, int right) {
        int red = Math.abs((left >> 16 & 0xff) - (right >> 16 & 0xff));
        int green = Math.abs((left >> 8 & 0xff) - (right >> 8 & 0xff));
        int blue = Math.abs((left & 0xff) - (right & 0xff));
        return (red + green + blue) / 3;
    }

    private static int gray(int pixel) {
        int red = pixel >> 16 & 0xff;
        int green = pixel >> 8 & 0xff;
        int blue = pixel & 0xff;
        return (red * 299 + green * 587 + blue * 114) / 1000;
    }

    private static ArrayNode sampleArray(List<Sample> samples) {
        ArrayNode array = JsonNodeFactory.instance.arrayNode();
        for (Sample sample : samples) {
            ObjectNode node = array.addObject();
            node.put("second", sample.second());
            node.put("motion", sample.motion());
            node.put("density", sample.density());
        }
        return array;
    }

    private static ArrayNode cliffs(List<Sample> samples) {
        ArrayNode array = JsonNodeFactory.instance.arrayNode();
        for (int index = 1; index < samples.size(); index++) {
            Sample current = samples.get(index);
            String reason = null;
            if (current.motion() < STILL_MOTION && samples.get(index - 1).motion() < STILL_MOTION) {
                reason = "连续两秒画面几乎不动";
            } else if (index >= 3) {
                double before = average(samples, index - 3, index);
                if (before >= 2.0 && current.motion() < before * DROP_RATIO) {
                    reason = "运动量较前 3 秒骤降";
                }
            }
            if (reason != null && !duplicate(array, current.second())) {
                ObjectNode node = array.addObject();
                node.put("second", current.second());
                node.put("motion", current.motion());
                node.put("reason", reason);
            }
        }
        return array;
    }

    private static boolean duplicate(ArrayNode array, int second) {
        for (JsonNode node : array) {
            if (node.path("second").asInt() == second) {
                return true;
            }
        }
        return false;
    }

    private static double average(List<Sample> samples, int from, int to) {
        double sum = 0;
        for (int index = from; index < to; index++) {
            sum += samples.get(index).motion();
        }
        return sum / (to - from);
    }

    private static void clearOldFrames(Path dir) throws IOException {
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path path : stream.filter(path -> path.getFileName().toString().startsWith("frame-")).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static String relative(Path work, Path path) {
        return work.relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record Sample(int second, double motion, double density) { }
}
