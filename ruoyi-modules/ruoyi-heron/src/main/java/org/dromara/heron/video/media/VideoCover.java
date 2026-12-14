package org.dromara.heron.video.media;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.bo.ProductionProcessBo;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.video.media.VideoNarrationTiming;
import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.kernel.support.ProductionProcessService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** 从首屏运动代表帧生成三版钩子封面、原比例封面与平台方图。 */
public final class VideoCover {
    private static final Duration TIMEOUT = Duration.ofSeconds(120);
    private static final int THUMB_SIZE = 1080;
    private static final int CANDIDATES = 5;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final System.Logger LOG = System.getLogger(VideoCover.class.getName());
    /** 三版共用一套字体；17MB 的 Noto 每次重读会让封面阶段白等几秒。 */
    private static Font baseFont;
    private static Path cachedFontRoot;

    private VideoCover() { }

    /**
     * @param variants 三版候选文件，顺序固定 v1–v3
     * @param brief    封面文案与选中版本；没有钩子方案时为空文案卡
     */
    public record Result(Path cover, Path thumb, ProductionGate gate, List<Path> variants, CoverBrief brief) {
        public Result {
            variants = variants == null ? List.of() : List.copyOf(variants);
        }

        /** 兼容旧调用点：只关心封面、方图与闸。 */
        public Result(Path cover, Path thumb, ProductionGate gate) {
            this(cover, thumb, gate, List.of(), null);
        }
    }

    /** 在 work 目录内生成封面，等价于把输出目录设为 work。 */
    public static Result create(ProductionProcessService processes, ProductionRunVo run, Path work, Path finalFile,
                         int width, int height, VideoNarrationTiming.Span first) {
        return create(processes, run, work, finalFile, width, height, first, work);
    }

    /**
     * 从首屏时间窗抽多帧候选，围绕运动量最大的一帧生成三版钩子封面，选一版作为交付封面并裁出方图。
     *
     * @param first           首屏实测时间窗，决定候选帧范围
     * @param outputDirectory 封面、候选版与方图的输出目录
     * @throws HeronBusinessException 409 首屏窗无效、封面为纯色或尺寸不符；503 抽帧/裁切失败
     */
    public static Result create(ProductionProcessService processes, ProductionRunVo run, Path work, Path finalFile,
                         int width, int height, VideoNarrationTiming.Span first, Path outputDirectory) {
        return create(processes, run, work, finalFile, width, height, first, outputDirectory, readBrief(work));
    }

    /**
     * 带文案卡的三版封面生成。{@code brief} 为 null 时退回抽帧底图，仍然输出三版供人工挑。
     */
    public static Result create(ProductionProcessService processes, ProductionRunVo run, Path work, Path finalFile,
                         int width, int height, VideoNarrationTiming.Span first, Path outputDirectory, CoverBrief brief) {
        int[] size = sizeOf(width, height);
        Path fontRoot = dataRoot(work);
        List<Long> times = candidateTimes(first);
        List<Candidate> candidates = new ArrayList<>();
        for (int index = 0; index < times.size(); index++) {
            Path frame = outputDirectory.resolve("cover-candidate-" + (index + 1) + ".png");
            extract(processes, run, work, finalFile, frame, times.get(index), "scale=360:-2");
            candidates.add(new Candidate(times.get(index), frame));
        }
        int selected = select(candidates);
        CoverBrief effective = brief == null ? CoverBrief.empty() : brief;
        int chosen = Math.clamp(effective.selected(), 0, 2);

        // 三版围绕运动量最大帧展开：前一帧、本帧、后一帧；夹到候选范围内去重。
        List<Integer> order = variantOrder(selected, candidates.size());
        List<Path> variants = new ArrayList<>();
        for (int index = 0; index < order.size(); index++) {
            Path variant = outputDirectory.resolve("cover-v" + (index + 1) + ".png");
            extract(processes, run, work, finalFile, variant, candidates.get(order.get(index)).atMs(), null);
            decorate(variant, effective, index, fontRoot);
            variants.add(variant);
        }
        int chosenCandidate = order.get(Math.min(chosen, order.size() - 1));
        long atMs = candidates.get(chosenCandidate).atMs();
        Path cover = outputDirectory.resolve("cover.png");
        Path thumb = outputDirectory.resolve("cover-thumb.png");
        try {
            Files.copy(variants.get(Math.min(chosen, variants.size() - 1)), cover, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new HeronBusinessException(503, "news_cover_failed", "封面选中版无法落盘", e);
        }
        int side = Math.min(size[0], size[1]);
        String crop = "crop=" + side + ":" + side + ":(iw-" + side + ")/2:(ih-" + side + ")/2,scale="
            + THUMB_SIZE + ":" + THUMB_SIZE;
        extract(processes, run, work, cover, thumb, -1, crop);
        decorate(thumb, effective, Math.min(chosen, variants.size() - 1), fontRoot);
        try {
            BufferedImage image = ImageIO.read(cover.toFile());
            BufferedImage square = ImageIO.read(thumb.toFile());
            boolean nonBlank = image != null && square != null
                && ImageChecks.blankCells(image, 1, 1) == 0
                && ImageChecks.blankCells(square, 1, 1) == 0;
            if (image == null || square == null || image.getWidth() != size[0] || image.getHeight() != size[1]
                || square.getWidth() != THUMB_SIZE || square.getHeight() != THUMB_SIZE || !nonBlank) {
                throw new HeronBusinessException(409, "news_cover_invalid",
                    "封面缺失、尺寸不符或是纯色纯黑帧：expected=" + size[0] + "x" + size[1]);
            }
            writeBrief(outputDirectory, effective, variants);
            Map<String, Object> measured = new TreeMap<>();
            measured.put("atMs", atMs);
            measured.put("startMs", first.startMs());
            measured.put("endMs", first.endMs());
            measured.put("width", image.getWidth());
            measured.put("height", image.getHeight());
            measured.put("thumbWidth", square.getWidth());
            measured.put("thumbHeight", square.getHeight());
            measured.put("motion", motion(candidates.get(selected), candidates.get(Math.max(0, selected - 1))));
            measured.put("nonBlank", true);
            measured.put("variants", variants.size());
            measured.put("selected", "v" + (Math.min(chosen, variants.size() - 1) + 1));
            measured.put("headline", effective.headline());
            return new Result(cover, thumb, new ProductionGate("cover", "final.mp4#first-frame",
                "封面围绕首屏运动代表帧出三版钩子方案，交付版与方图尺寸正确且不是纯色纯黑帧", measured),
                variants, effective);
        } catch (IOException e) {
            throw new HeronBusinessException(409, "news_cover_invalid", "封面图片不可读", e);
        }
    }

    /**
     * 从冻结的 creative.json 读钩子文案。路径固定为 {@code plan.direction.creative.body}；
     * 旧产物没有 hookPlan 时退回整段 hook，再没有就只做底图。
     */
    static CoverBrief readBrief(Path work) {
        Path file = work.resolve("creative.json");
        if (!Files.isRegularFile(file)) {
            return CoverBrief.empty();
        }
        try {
            JsonNode body = JSON.readTree(Files.readString(file, StandardCharsets.UTF_8))
                .path("plan").path("direction").path("creative").path("body");
            String hookText = body.path("hookPlan").path("hookText").asString("");
            String promise = body.path("hookPlan").path("firstFramePromise").asString("");
            if (hookText.isBlank()) {
                hookText = body.path("hook").asString("");
            }
            if (hookText.isBlank()) {
                return CoverBrief.empty();
            }
            return CoverBrief.from(hookText, promise, 1, "运动量最大帧，三版布局内自动选择中间版");
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "creative.json 不可读，封面退回抽帧底图", e);
            return CoverBrief.empty();
        }
    }

    private static void writeBrief(Path outputDirectory, CoverBrief brief, List<Path> variants) {
        int selected = Math.min(brief.selected(), variants.size() - 1);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("headline", brief.headline());
        row.put("contrast", brief.contrast());
        row.put("variants", variants.size());
        row.put("selected", "v" + (selected + 1));
        row.put("reason", brief.reason());
        row.put("variantFiles", variants.stream().map(path -> path.getFileName().toString()).toList());
        try {
            Files.writeString(outputDirectory.resolve("cover-brief.json"), JSON.writeValueAsString(row),
                StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new HeronBusinessException(503, "news_cover_failed", "封面文案卡无法落盘", e);
        }
    }

    private static List<Long> candidateTimes(VideoNarrationTiming.Span first) {
        if (first == null || first.endMs() <= first.startMs()) {
            throw new HeronBusinessException(409, "news_cover_invalid", "首屏没有可用于封面的实测时间窗");
        }
        long midpoint = (first.startMs() + first.endMs()) / 2;
        long low = Math.max(first.startMs(), midpoint - 600);
        long high = Math.min(first.endMs() - 1, midpoint + 600);
        LinkedHashSet<Long> times = new LinkedHashSet<>();
        for (int index = 0; index < CANDIDATES; index++) {
            times.add(low + (high - low) * index / (CANDIDATES - 1));
        }
        return new ArrayList<>(times);
    }

    private static int select(List<Candidate> candidates) {
        int midpoint = candidates.size() / 2;
        int selected = midpoint;
        double best = -1;
        for (int index = 0; index + 1 < candidates.size(); index++) {
            double motion = motion(candidates.get(index + 1), candidates.get(index));
            if (motion > best + 0.001) {
                best = motion;
                selected = index + 1;
            }
        }
        return selected;
    }

    private static List<Integer> variantOrder(int selected, int size) {
        LinkedHashSet<Integer> order = new LinkedHashSet<>();
        if (selected > 0) {
            order.add(selected - 1);
        }
        order.add(selected);
        if (selected + 1 < size) {
            order.add(selected + 1);
        }
        for (int index = 0; index < size && order.size() < 3; index++) {
            order.add(index);
        }
        return new ArrayList<>(order).subList(0, Math.min(3, order.size()));
    }

    private static double motion(Candidate current, Candidate previous) {
        try {
            BufferedImage left = ImageIO.read(previous.frame.toFile());
            BufferedImage right = ImageIO.read(current.frame.toFile());
            if (left == null || right == null || left.getWidth() != right.getWidth() || left.getHeight() != right.getHeight()) {
                throw new HeronBusinessException(409, "news_cover_invalid", "封面候选帧尺寸不一致");
            }
            double total = 0;
            long count = 0;
            for (int y = 0; y < left.getHeight(); y += 2) {
                for (int x = 0; x < left.getWidth(); x += 2) {
                    total += difference(left.getRGB(x, y), right.getRGB(x, y));
                    count++;
                }
            }
            return count == 0 ? 0 : total / count;
        } catch (IOException e) {
            throw new HeronBusinessException(409, "news_cover_invalid", "封面候选帧不可读", e);
        }
    }

    private static int difference(int left, int right) {
        int lr = (left >> 16) & 0xFF;
        int lg = (left >> 8) & 0xFF;
        int lb = left & 0xFF;
        int rr = (right >> 16) & 0xFF;
        int rg = (right >> 8) & 0xFF;
        int rb = right & 0xFF;
        return Math.abs(lr - rr) + Math.abs(lg - rg) + Math.abs(lb - rb);
    }

    /**
     * 在底图上画主文案与反差信息。三版用不同布局：顶部左对齐、下三分之一左对齐、居中大字。
     * 文字层失败不阻断封面交付——底图仍然是可用封面，只是少一层信息。
     */
    private static void decorate(Path file, CoverBrief brief, int variant, Path fontRoot) {
        if (brief == null || brief.headline().isBlank()) {
            return;
        }
        try {
            BufferedImage image = ImageIO.read(file.toFile());
            if (image == null) {
                return;
            }
            Graphics2D graphics = image.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int width = image.getWidth();
            int height = image.getHeight();
            int margin = Math.round(width * 0.06f);
            int headlineSize = Math.round(width * (variant == 2 ? 0.105f : 0.092f));
            Font headlineFont = font(headlineSize, fontRoot);
            Font contrastFont = font(Math.max(20, Math.round(headlineSize * 0.56f)), fontRoot);
            List<String> lines = wrap(brief.headline(), 6);
            FontMetrics metrics = graphics.getFontMetrics(headlineFont);
            int lineHeight = metrics.getHeight();
            int blockHeight = lines.size() * lineHeight
                + (brief.contrast().isBlank() ? 0 : contrastFont.getSize() + 14) + 34;
            int top = switch (variant) {
                case 0 -> Math.round(height * 0.09f);
                case 1 -> Math.round(height * 0.64f);
                default -> Math.max(margin, (height - blockHeight) / 2);
            };
            int textWidth = lines.stream().mapToInt(metrics::stringWidth).max().orElse(0);
            textWidth = Math.max(textWidth, brief.contrast().isBlank() ? 0
                : graphics.getFontMetrics(contrastFont).stringWidth(brief.contrast()));
            int contentWidth = Math.min(width - 2 * margin, textWidth + 52);
            int left = variant == 2 ? (width - contentWidth) / 2 : margin;
            int textX = variant == 2 ? (width - textWidth) / 2 : margin + 26;

            graphics.setColor(new Color(0, 0, 0, 168));
            graphics.fillRoundRect(left, top - 18, contentWidth, blockHeight, 28, 28);
            graphics.setColor(Color.WHITE);
            graphics.setFont(headlineFont);
            int baseline = top + metrics.getAscent();
            for (String line : lines) {
                graphics.drawString(line, textX, baseline);
                baseline += lineHeight;
            }
            if (!brief.contrast().isBlank()) {
                graphics.setColor(new Color(0xF5, 0xC4, 0x51));
                graphics.setFont(contrastFont);
                graphics.drawString(brief.contrast(), textX, baseline + 10);
            }
            graphics.dispose();
            ImageIO.write(image, "png", file.toFile());
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "封面文字层绘制失败，保留底图", e);
        }
    }

    private static List<String> wrap(String text, int perLine) {
        int[] points = text.codePoints().toArray();
        List<String> lines = new ArrayList<>();
        for (int index = 0; index < points.length && lines.size() < 2; index += perLine) {
            int end = Math.min(points.length, index + perLine);
            String line = new String(points, index, end - index);
            if (lines.size() == 1 && end < points.length) {
                line = line.substring(0, line.length() - 1) + "…";
            }
            lines.add(line);
        }
        return lines;
    }

    /** 从 work 目录向上找 data/fonts；启动目录不在仓库根时仍能找到项目字体。 */
    private static Path dataRoot(Path work) {
        Path current = work.toAbsolutePath().normalize();
        while (current != null) {
            if (Files.isRegularFile(current.resolve("fonts").resolve("NotoSansSC-Regular.otf"))) {
                return current;
            }
            current = current.getParent();
        }
        return Path.of("data");
    }

    /** 字体只读一次；OTF/CFF 读不了时退回系统黑体，仍然保证文字层可用。 */
    private static synchronized Font font(int size, Path fontRoot) {
        Path noto = fontRoot.resolve("fonts").resolve("NotoSansSC-Regular.otf");
        if (baseFont == null || !noto.equals(cachedFontRoot)) {
            try {
                baseFont = Files.isRegularFile(noto)
                    ? Font.createFont(Font.TRUETYPE_FONT, noto.toFile())
                    : new Font("Microsoft YaHei", Font.PLAIN, 32);
            } catch (Exception e) {
                LOG.log(System.Logger.Level.WARNING, "Noto 字体加载失败，退回系统无衬线字体", e);
                baseFont = new Font(Font.SANS_SERIF, Font.PLAIN, 32);
            }
            cachedFontRoot = noto;
        }
        return baseFont.deriveFont(Font.BOLD, size);
    }

    private static int[] sizeOf(int width, int height) {
        if (width <= 0 || height <= 0 || width > 8192 || height > 8192) {
            throw new HeronBusinessException(409, "news_cover_invalid", "封面画布尺寸声明不合法");
        }
        return new int[]{width, height};
    }

    private static void extract(ProductionProcessService processes, ProductionRunVo run, Path work, Path input,
                                Path output, long atMs, String filter) {
        List<String> args = new ArrayList<>(List.of("-y", "-loglevel", "error"));
        if (atMs >= 0) {
            args.addAll(List.of("-ss", fmt(atMs / 1000.0)));
        }
        args.addAll(List.of("-i", work.relativize(input.toAbsolutePath().normalize()).toString().replace('\\', '/')));
        if (filter != null) {
            args.addAll(List.of("-vf", filter));
        }
        args.addAll(List.of("-frames:v", "1", work.relativize(output).toString().replace('\\', '/')));
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("ffmpeg", args, work, TIMEOUT));
        if (result.exitCode() != 0 || !Files.isRegularFile(output)) {
            throw new HeronBusinessException(503, "news_cover_failed", "封面抽帧或裁切失败");
        }
    }

    private static String fmt(double seconds) {
        return String.format(Locale.ROOT, "%.3f", seconds);
    }

    private record Candidate(long atMs, Path frame) { }
}
