package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.media.SubtitleBurn;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.video.quality.VideoMotionProfile;
import org.dromara.heron.video.quality.VideoSignalCheck;
import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.bo.ProductionProcessBo;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.support.ProductionProcessService;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.dromara.heron.video.pipeline.DeliveryFiles.*;
import static org.dromara.heron.video.pipeline.VideoAudioStage.size;
import static org.dromara.heron.video.pipeline.VideoAudioStage.flat;
import static org.dromara.heron.video.pipeline.VideoAudioStage.safeTail;
import static org.dromara.heron.video.pipeline.VideoAudioStage.round2;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** 渲染与交付文件阶段：模板/Profile 定位、渲染命令、联络表、静音音轨。 */
@Slf4j
public final class VideoRenderStage {

    private static final JsonMapper JSON = JsonMapper.builder().build();

final ProductionProcessService processes;
final HeronProductionProperties properties;
final ProductionArtifactService artifacts;

    public VideoRenderStage(ProductionProcessService processes, HeronProductionProperties properties,
                           ProductionArtifactService artifacts) {
        this.processes = processes;
        this.properties = properties;
        this.artifacts = artifacts;
    }

void render(ProductionRunVo run, Path work, boolean legacy, String composition, String output) {
        List<String> command = new ArrayList<>(List.of(cliEntry(), "render", composition));
        if (legacy) {
            command.addAll(List.of("--variables-file", VARS_FILE, "--strict-variables"));
        }
        command.addAll(List.of("--fps", "30", "--quality", "looks", "--workers", "1", "--no-best-effort", "--quiet", "--output", output));
        log.info("开始渲染成片 taskId={} composition={} legacy={}", run.taskId(), composition, legacy);
        long started = System.nanoTime();
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("node", command, work, RENDER_TIMEOUT));
        long costMs = (System.nanoTime() - started) / 1_000_000;
        if (result.exitCode() != 0 || size(work.resolve(output)) <= 0) {
            log.warn("渲染失败 taskId={} exit={} costMs={} stdout={} stderr={}", run.taskId(), result.exitCode(), costMs,
                safeTail(result.stdout()), safeTail(result.stderr()));
            throw new HeronBusinessException(503, "news_render_failed",
                "渲染失败：" + safeTail(result.stdout()) + safeTail(result.stderr()));
        }
        log.info("渲染完成 taskId={} bytes={} costMs={}", run.taskId(), size(work.resolve(output)), costMs);
    }

Path contactSheet(ProductionRunVo run, Path work, Path finalFile, Path sheet,
                              List<DirectorVisualRework.Sample> samples) {
        return contactSheet(run, work, finalFile, sheet, samples, 3, 2, 360);
    }

    /** 按指定帧号渲染，格子顺序与输入时间码一一对应。 */
    Path contactSheet(ProductionRunVo run, Path work, Path finalFile, Path sheet,
                      List<DirectorVisualRework.Sample> samples, int columns, int rows, int width) {
        try {
            Files.deleteIfExists(sheet);
        } catch (IOException e) {
            throw new HeronBusinessException(503, "news_contact_sheet_failed", "无法重建联络表：" + sheet.getFileName(), e);
        }
        String frames = samples.isEmpty()
            ? "fps=1/" + Math.max(1, (int) Math.floor(probeDuration(run, finalFile) / SHEET_TILES))
            : "select=" + samples.stream().map(sample -> "eq(n\\," + sample.frame() + ")")
                .collect(java.util.stream.Collectors.joining("+"));
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("ffmpeg",
            List.of("-y", "-loglevel", "error", "-i", relative(work, finalFile), "-vf",
                frames + ",scale=" + width + ":-2,tile=" + columns + "x" + rows, "-frames:v", "1", relative(work, sheet)),
            work, PACKAGE_TIMEOUT));
        if (result.exitCode() != 0 || size(sheet) <= 0) {
            log.warn("联络表生成失败 taskId={} exit={} stdout={} stderr={}", run.taskId(), result.exitCode(),
                safeTail(result.stdout()), safeTail(result.stderr()));
            throw new HeronBusinessException(503, "news_contact_sheet_failed", "联络表生成失败");
        }
        log.debug("联络表生成完成 taskId={} samples={} columns={} rows={}", run.taskId(), samples.size(), columns, rows);
        return sheet;
    }

static String relative(Path work, Path path) {
        return work.relativize(path).toString().replace('\\', '/');
    }

static void copyDirectory(Path source, Path target) throws IOException {
        try (Stream<Path> paths = Files.walk(source)) {
            for (Path file : paths.toList()) {
                Files.copy(file, target.resolve(source.relativize(file).toString()), StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private Path work(ProductionRunVo run) {
        return artifacts.prepareWorkDirectory(run);
    }

    double probeDuration(ProductionRunVo run, Path file) {
        String relative = work(run).relativize(file.toAbsolutePath().normalize()).toString().replace('\\', '/');
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("ffprobe",
            List.of("-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1", relative),
            work(run), PROBE_TIMEOUT));
        Matcher matcher = Pattern.compile("duration=([0-9.]+)").matcher(result.stdout());
        if (result.exitCode() != 0 || !matcher.find()) {
            throw new HeronBusinessException(409, "news_probe_failed", "读不到时长：" + safeTail(result.stderr()));
        }
        return Double.parseDouble(matcher.group(1));
    }

String cliEntry() {
        String configured = properties.getHyperframes();
        if (configured == null || configured.isBlank() || !Files.isRegularFile(Path.of(configured))) {
            throw new HeronBusinessException(503, "news_tool_missing", "未配置或找不到 hyperframes CLI 入口");
        }
        return Path.of(configured).toAbsolutePath().normalize().toString();
    }

Path templateDir(String templateKey) {
        Path root = properties.getNewsTemplate();
        if (root == null || templateKey == null || !templateKey.matches("[a-zA-Z0-9_-]{1,80}")) {
            throw new HeronBusinessException(503, "news_template_missing", "找不到锁定的 composition 模板目录");
        }
        Path dir = root.toAbsolutePath().normalize().resolve(templateKey).normalize();
        if (!dir.startsWith(root.toAbsolutePath().normalize()) || !Files.isDirectory(dir)) {
            throw new HeronBusinessException(503, "news_template_missing", "找不到锁定的 composition 模板目录：" + templateKey);
        }
        return dir;
    }

Path profileDir(JsonNode input) {
        String styleKey = input.path("assets").path("styleKey").asString("article");
        Path root = properties.getNewsProfile();
        if (root == null || !styleKey.matches("[a-zA-Z0-9_-]{1,80}")) {
            throw new HeronBusinessException(503, "news_profile_missing", "Profile 根目录未配置或风格 id 非法：" + styleKey);
        }
        Path dir = root.toAbsolutePath().normalize().resolve(styleKey).normalize();
        if (!dir.startsWith(root.toAbsolutePath().normalize()) || !Files.isDirectory(dir)) {
            throw new HeronBusinessException(503, "news_profile_missing", "找不到 Profile 目录：" + styleKey);
        }
        return dir;
    }

Path copyTemplate(Path work, Path template) {
        if (template == null || !Files.isDirectory(template)) {
            throw new HeronBusinessException(503, "news_template_missing", "找不到锁定的 composition 模板目录");
        }
        template = template.toAbsolutePath().normalize();
        Path composition = work.resolve(COMPOSITION_DIR);
        try (Stream<Path> paths = Files.walk(template)) {
            for (Path source : paths.toList()) {
                Path relative = template.relativize(source);
                // 模板里可能留着工具自己的缓存目录，不进工作副本，也不进资产清单。
                if (!relative.toString().isEmpty() && relative.getName(0).toString().startsWith(".")) {
                    continue;
                }
                Path target = composition.resolve(relative.toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        copySharedFont(composition);
        return composition;
    }

void copySharedFont(Path composition) {
        // 模板自带的 fonts/ 优先，只有模板目录没带字体时才补模板根同级的共用字体。
        if (Files.isRegularFile(composition.resolve("fonts").resolve(FONT_NAME))) {
            return;
        }
        Path root = properties.getNewsTemplate();
        Path dir = root == null ? null : root.toAbsolutePath().normalize().getParent();
        Path font = dir == null ? null : dir.resolve("fonts").resolve(FONT_NAME);
        if (font == null || !Files.isRegularFile(font)) {
            throw new HeronBusinessException(503, "news_font_missing", "找不到模板共用字体：" + font);
        }
        try {
            Path target = composition.resolve("fonts").resolve(FONT_NAME);
            Files.createDirectories(target.getParent());
            Files.copy(font, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

void writeSilentAudio(ProductionRunVo run, Path work, Path voice, double seconds) {
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("ffmpeg",
            List.of("-y", "-loglevel", "error", "-f", "lavfi", "-i",
                "anullsrc=r=48000:cl=mono:d=" + String.format(Locale.ROOT, "%.3f", seconds),
                "-c:a", "libmp3lame", "-q:a", "9", relative(work, voice)), work, PACKAGE_TIMEOUT));
        if (result.exitCode() != 0 || size(voice) <= 0) {
            throw new HeronBusinessException(503, "news_voice_failed", "无旁白模式的静音音轨生成失败");
        }
    }

    void remuxRepair(ProductionRunVo run, Path work, Path raw, Path original, Path target, SubtitleBurn.Prepared burn) {
        List<String> args = new ArrayList<>(List.of("-y", "-loglevel", "error", "-i", relative(work, raw), "-i",
            relative(work, original), "-map", "0:v:0", "-map", "1:a:0", "-c:a", "copy"));
        if (burn == null) {
            args.addAll(List.of("-c:v", "copy"));
        } else {
            args.addAll(List.of("-vf", SubtitleBurn.videoFilter(burn), "-c:v", "libx264", "-preset", "medium", "-crf", "16",
                "-pix_fmt", "yuv420p"));
        }
        args.addAll(List.of("-movflags", "+use_metadata_tags", "-metadata", AIGC_TAG + "=" + AIGC_STATEMENT, relative(work, target)));
        var result = processes.run(run, new ProductionProcessBo("ffmpeg", args, work, PACKAGE_TIMEOUT));
        if (result.exitCode() != 0 || size(target) <= 0) {
            log.warn("返工画面合成失败 taskId={} exit={} stderr={}", run.taskId(), result.exitCode(), safeTail(result.stderr()));
            throw new HeronBusinessException(503, "visual_rework_mux_failed", "返工画面与原音轨无法合成");
        }
    }

    private static String safeHead(String text) {
        String flat = flat(text);
        return flat.length() > 1400 ? flat.substring(0, 1400) : flat;
    }

    /**
     * 把 check 的 JSON 压成 Agent 能直接照修的反馈：先列所有段的 error，再列少量 warning。
     * 只看 lint 会漏掉 layout/motion 的错误，Agent 会以为「0 错误」而反复改错方向。
     */
    private static String checkFindings(String stdout, String stderr) {
        try {
            String text = stdout == null ? "" : stdout;
            int start = text.indexOf('{');
            if (start >= 0) {
                JsonNode report = JSON.readTree(text.substring(start));
                List<String> errors = new ArrayList<>();
                List<String> warnings = new ArrayList<>();
                // 段落不只 lint/layout/motion：contrast、runtime、craft 也会出硬错误，漏一段就会把「0 错误」回灌给 Agent。
                for (var entry : report.properties()) {
                    JsonNode findings = entry.getValue().path("findings");
                    if (!findings.isArray()) {
                        continue;
                    }
                    for (JsonNode finding : findings) {
                        String item = "[" + entry.getKey() + "/" + finding.path("code").asString("") + "] "
                            + finding.path("selector").asString("") + "：" + finding.path("message").asString("")
                            + "；修法：" + finding.path("fixHint").asString("");
                        ("error".equals(finding.path("severity").asString("")) ? errors : warnings).add(item);
                    }
                }
                StringBuilder summary = new StringBuilder("错误 ").append(errors.size())
                    .append(" 条、告警 ").append(warnings.size()).append(" 条。");
                if (!errors.isEmpty()) {
                    summary.append("错误：").append(String.join(" | ",
                        errors.subList(0, Math.min(6, errors.size()))));
                }
                for (int i = 0; i < Math.min(3, warnings.size()); i++) {
                    summary.append(" | 告警：").append(warnings.get(i));
                }
                String out = summary.toString();
                return out.length() > 3000 ? out.substring(0, 3000) : out;
            }
        } catch (RuntimeException ignored) {
            // JSON 不完整时退回原始输出；至少保留命令自己的失败原因
        }
        return safeHead(stderr + " " + stdout);
    }


    JsonNode checkComposition(ProductionRunVo run, Path work, String composition) {
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("node",
            List.of(cliEntry(), "check", composition, "--json"), work, CHECK_TIMEOUT));
        if (result.exitCode() != 0) {
            String findings = checkFindings(result.stdout(), result.stderr());
            log.warn("版式闸失败 taskId={} exit={} findings={}", run.taskId(), result.exitCode(), findings);
            throw new HeronBusinessException(409, "news_check_failed",
                "版式闸失败：" + findings);
        }
        return JSON.readTree(result.stdout().substring(result.stdout().indexOf('{')));
    }

    ProductionGate videoSignalGate(ProductionRunVo run, Path work, Path finalFile) {
        return videoSignalGate(run, work, finalFile, List.of());
    }

    /**
     * 画面信号闸。给出分镜表时把冻结段映射到镜头，返工才知道该改哪几镜。
     */
    ProductionGate videoSignalGate(ProductionRunVo run, Path work, Path finalFile,
                                   List<VideoSignalCheck.ShotWindow> shots) {
        return videoSignalGate(run, work, finalFile, shots, null);
    }

    /**
     * 画面信号闸。给出分镜表时把冻结段映射到镜头，返工才知道该改哪几镜；
     * 给出运动曲线时一并写进 measured，审片与交付校验能读到整片能量形状。
     */
    ProductionGate videoSignalGate(ProductionRunVo run, Path work, Path finalFile,
                                   List<VideoSignalCheck.ShotWindow> shots, VideoMotionProfile.Result motion) {
        double seconds = probeDuration(run, finalFile);
        VideoSignalCheck.Result signal = VideoSignalCheck.run(processes, run, work, relative(work, finalFile), seconds);
        Map<String, Object> measured = new TreeMap<>();
        measured.put("blackSpans", signal.black().size());
        measured.put("longestBlackSeconds", round2(signal.longestBlack()));
        measured.put("freezeSpanCount", signal.freeze().size());
        measured.put("longestFreezeSeconds", round2(signal.longestFreeze()));
        measured.put("videoSeconds", round2(seconds));
        List<Map<String, Object>> freezeDetail = new ArrayList<>();
        for (VideoSignalCheck.FreezeSpan span : VideoSignalCheck.freezeWithShots(signal, shots)) {
            Map<String, Object> item = new TreeMap<>();
            item.put("startSec", round2(span.startSec()));
            item.put("endSec", round2(span.endSec()));
            item.put("shotIds", span.shotIds());
            freezeDetail.add(item);
        }
        measured.put("freezeSpans", freezeDetail);
        if (motion != null) {
            measured.put("motionFlatSeconds", motion.flatSeconds());
            measured.put("motionCurve", motion.motionCurve());
            measured.put("motionPeaks", motion.motionPeaks().stream()
                .map(peak -> Map.<String, Object>of("sec", peak.sec(), "diff", peak.diff())).toList());
        }
        VideoSignalCheck.Span black = VideoSignalCheck.blockingBlack(signal);
        if (black != null) {
            log.warn("画面信号闸拦截 taskId={} blackStart={} blackEnd={} seconds={}", run.taskId(),
                round2(black.start()), round2(black.end()), round2(black.seconds()));
            throw new HeronBusinessException(409, "news_video_black_frame",
                "画面信号闸：成片第 " + round2(black.start()) + "–" + round2(black.end())
                    + " 秒整段纯黑（" + round2(black.seconds()) + " 秒），画面上没有内容可讲");
        }
        String reason = (signal.freeze().isEmpty()
            ? "全片没有黑场与冻结段"
            : "无黑场；检出冻结 " + signal.freeze().size() + " 段（最长 "
                + round2(signal.longestFreeze()) + " 秒），冻结只记不拦" + freezeHint(freezeDetail))
            + motionHint(motion);
        log.info("画面信号检查完成 taskId={} videoSeconds={} blackSpans={} freezeSpans={}",
            run.taskId(), round2(seconds), signal.black().size(), signal.freeze().size());
        return new ProductionGate("video_signal", FINAL_FILE + ":vf", reason, measured);
    }

    /** 运动曲线只补一句平秒摘要；曲线明细在 measured，审片输入另有完整 JSON。 */
    private static String motionHint(VideoMotionProfile.Result motion) {
        return motion == null ? "" : "；运动曲线平秒 " + motion.flatSeconds() + " 秒";
    }

    /**
     * 量成片的每秒运动曲线、峰值秒与平秒数；口径与 data/tools/benchmark/measure.mjs 一致。
     *
     * @return 运动曲线结果；检测失败抛 {@code news_video_motion_failed}
     */
    VideoMotionProfile.Result motionProfile(ProductionRunVo run, Path work, Path finalFile) {
        double seconds = probeDuration(run, finalFile);
        return VideoMotionProfile.run(processes, run, work, relative(work, finalFile), seconds);
    }

    /** 冻结段涉及的镜头写进 reason，审片报告不翻 measured 也读得到。 */
    private static String freezeHint(List<Map<String, Object>> freezeDetail) {
        if (freezeDetail.isEmpty()) {
            return "";
        }
        Map<String, Object> first = freezeDetail.getFirst();
        Object ids = first.get("shotIds");
        return "；首段 " + first.get("startSec") + "–" + first.get("endSec") + "s 涉及 "
            + (ids instanceof List<?> list && !list.isEmpty() ? list : "未映射到分镜");
    }

    ProductionGate aigcMetadataGate(ProductionRunVo run, Path finalFile) {
        Path work = work(run);
        ProductionProcessVo probe = processes.run(run, new ProductionProcessBo("ffprobe",
            List.of("-v", "error", "-show_entries", "format_tags=" + AIGC_TAG, "-of", "default=nw=1:nk=1",
                relative(work, finalFile)), work, PROBE_TIMEOUT));
        if (probe.exitCode() != 0 || !AIGC_STATEMENT.equals(probe.stdout().trim())) {
            throw new HeronBusinessException(409, "news_aigc_metadata_missing", "成片缺少 AIGC 元数据声明，拒绝进入发布");
        }
        return new ProductionGate("aigc_metadata", FINAL_FILE + ":tags", "ffprobe 读回的 AIGC 文本与声明一致",
            Map.of("aigcTag", true));
    }

    JsonNode decode(ProductionRunVo run, Path file) {
        Path work = work(run);
        return decodeFile(run, work, relative(work, file));
    }


    JsonNode decodeFile(ProductionRunVo run, Path work, String relativeFile) {
        ProductionProcessVo result = processes.run(run, new ProductionProcessBo("ffprobe",
            List.of("-v", "error", "-show_format", "-show_streams", "-of", "json", relativeFile), work, PROBE_TIMEOUT));
        if (result.exitCode() != 0) {
            throw new HeronBusinessException(409, "news_probe_failed", "ffprobe 读取成片失败");
        }
        return JSON.readTree(result.stdout().substring(result.stdout().indexOf('{')));
    }

}
