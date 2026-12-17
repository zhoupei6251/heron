package org.dromara.heron.kernel.visual;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.visual.VisualKind;
import org.dromara.heron.domain.visual.VisualProvenance;
import org.dromara.heron.domain.visual.VisualRenderResult;
import org.dromara.heron.domain.visual.VisualSpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 共享程序化绘图渲染调用（P3a）。
 *
 * <p>把 {@link VisualSpec} 写到工作目录的 {@code spec.json}，调用 Node 渲染脚本
 * {@code render.mjs --spec <file> --out <dir>}，读回 {@code image.png}、{@code source.svg}
 * 与 {@code manifest.json}，并组装 {@link VisualProvenance} 与 {@link VisualRenderResult}。
 * 本类只负责调用与产物读回，不做质量闸（质量闸见 {@link VisualGate}）。</p>
 */
@Component
public class VisualRenderer {

    /** 渲染失败统一错误码。 */
    public static final String ERROR_CODE = "visual_render_failed";
    /** 渲染失败统一 HTTP 状态。 */
    public static final int ERROR_STATUS = 503;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final long TIMEOUT_SECONDS = 60L;
    private static final int MAX_TAIL_CHARS = 800;
    private static final int MAX_OUTPUT_CHARS = 64 * 1024;
    private static final List<String> PRODUCT_FILES = List.of("image.png", "source.svg", "manifest.json");

    private final String node;
    private final String rendererScript;

    /**
     * Spring 装配入口：node 可执行文件取自 {@link HeronProductionProperties#getNode()}，
     * 渲染脚本默认相对仓库根 {@code data/tools/visual/render.mjs}。
     *
     * @param properties     生产执行属性
     * @param rendererScript 渲染脚本路径
     */
    @Autowired
    public VisualRenderer(HeronProductionProperties properties,
                          @Value("${heron.visual.renderer:data/tools/visual/render.mjs}") String rendererScript) {
        this(properties == null ? "node" : properties.getNode(), rendererScript);
    }

    /**
     * 直接指定 node 与脚本路径，供单元测试或脚本调用。
     *
     * @param node           node 可执行文件名/路径
     * @param rendererScript 渲染脚本路径
     */
    public VisualRenderer(String node, String rendererScript) {
        this.node = node == null || node.isBlank() ? "node" : node;
        this.rendererScript = rendererScript;
    }

    /**
     * 校验规格并调用 Node 渲染器产出图像。
     *
     * @param spec      视觉规格
     * @param outputDir 工作目录（不存在则创建，spec.json 覆盖，三个产物文件读回）
     * @return 渲染结果与溯源
     * @throws HeronBusinessException 规格非法（409 {@code visual_spec_invalid}）或渲染失败
     *                               （503 {@code visual_render_failed}）
     */
    public VisualRenderResult render(VisualSpec spec, Path outputDir) {
        VisualSpecs.validate(spec);
        if (outputDir == null) {
            throw fail("输出目录不能为空", "");
        }
        if (rendererScript == null || rendererScript.isBlank()) {
            throw fail("渲染脚本路径为空", "");
        }
        Path outDir = outputDir.toAbsolutePath().normalize();
        try {
            Files.createDirectories(outDir);
            for (String name : PRODUCT_FILES) {
                Files.deleteIfExists(outDir.resolve(name));
            }
            String specJson = JSON.writeValueAsString(spec);
            Path specFile = outDir.resolve("spec.json");
            Files.writeString(specFile, specJson, StandardCharsets.UTF_8);

            List<String> command = List.of(
                node, rendererScript,
                "--spec", specFile.toString(),
                "--out", outDir.toString());
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.redirectErrorStream(true);
            Process process;
            try {
                process = builder.start();
            } catch (IOException e) {
                throw new HeronBusinessException(ERROR_STATUS, ERROR_CODE,
                    "无法启动程序化渲染进程：" + e.getMessage(), e);
            }

            StringBuilder buffer = new StringBuilder();
            Thread outputReader = new Thread(() -> drain(process, buffer), "heron-visual-render-output");
            outputReader.setDaemon(true);
            outputReader.start();

            boolean finished;
            try {
                finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                throw new HeronBusinessException(ERROR_STATUS, ERROR_CODE, "程序化渲染被中断", e);
            }
            if (!finished) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                joinReader(outputReader, 2000L);
                String output = outputText(buffer);
                throw fail("程序化渲染超时（" + TIMEOUT_SECONDS + " 秒）", output);
            }
            joinReader(outputReader, 5000L);
            String output = outputText(buffer);
            int exitCode = process.exitValue();
            if (exitCode != 0) {
                throw fail("程序化渲染进程失败（退出码 " + exitCode + "）", output);
            }
            for (String name : PRODUCT_FILES) {
                if (!Files.isRegularFile(outDir.resolve(name))) {
                    throw fail("程序化渲染产物缺失：" + name, output);
                }
            }

            byte[] png = Files.readAllBytes(outDir.resolve("image.png"));
            String svg = Files.readString(outDir.resolve("source.svg"), StandardCharsets.UTF_8);
            String manifestText = Files.readString(outDir.resolve("manifest.json"), StandardCharsets.UTF_8);
            Map<String, Object> manifest = parseManifest(manifestText, output);
            String templateId = requireString(manifest, "templateId", output);
            String rendererVersion = requireString(manifest, "rendererVersion", output);
            String manifestTheme = manifest.get("theme") instanceof String theme && !theme.isBlank()
                ? theme : spec.theme();
            int width = requireDimension(manifest, "width", output);
            int height = requireDimension(manifest, "height", output);

            VisualKind kind = VisualKind.parse(spec.kind())
                .orElseThrow(() -> invalidSpec("kind 不在闭集内：" + spec.kind()));
            String specHash = DigestUtil.sha256Hex(specJson.getBytes(StandardCharsets.UTF_8));
            VisualProvenance provenance = new VisualProvenance(
                VisualProvenance.PROVIDER,
                kind.code(),
                templateId,
                rendererVersion,
                manifestTheme,
                specHash,
                spec.seed(),
                VisualSpecs.refs(spec));
            return new VisualRenderResult(png, svg, provenance, width, height, manifest);
        } catch (HeronBusinessException e) {
            throw e;
        } catch (IOException e) {
            throw new HeronBusinessException(ERROR_STATUS, ERROR_CODE,
                "程序化渲染读写失败：" + e.getMessage(), e);
        }
    }

    private static void drain(Process process, StringBuilder sink) {
        try (Reader reader = new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)) {
            char[] chunk = new char[2048];
            int read;
            while ((read = reader.read(chunk)) != -1) {
                synchronized (sink) {
                    if (sink.length() < MAX_OUTPUT_CHARS) {
                        int room = Math.min(read, MAX_OUTPUT_CHARS - sink.length());
                        sink.append(chunk, 0, room);
                    }
                }
            }
        } catch (IOException ignored) {
            // 进程被强制终止时管道关闭是预期路径；错误原因会在退出码/超时分支返回。
        }
    }

    private static void joinReader(Thread reader, long millis) {
        try {
            reader.join(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String outputText(StringBuilder buffer) {
        synchronized (buffer) {
            return buffer.toString();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseManifest(String manifestText, String output) {
        try {
            Object parsed = JSON.readValue(manifestText, Map.class);
            if (!(parsed instanceof Map<?, ?> raw)) {
                throw fail("manifest.json 不是 JSON 对象", output);
            }
            Map<String, Object> manifest = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                manifest.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return manifest;
        } catch (HeronBusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw fail("manifest.json 无法解析：" + e.getMessage(), output);
        }
    }

    private static String requireString(Map<String, Object> manifest, String key, String output) {
        Object value = manifest.get(key);
        if (value instanceof String text && !text.isBlank()) {
            return text;
        }
        throw fail("manifest.json 缺少非空字符串字段：" + key, output);
    }

    private static int requireDimension(Map<String, Object> manifest, String key, String output) {
        Object value = manifest.get(key);
        if (value instanceof Number number) {
            double raw = number.doubleValue();
            if (Double.isFinite(raw) && raw > 0 && raw == Math.rint(raw) && raw <= Integer.MAX_VALUE) {
                return (int) raw;
            }
        }
        throw fail("manifest.json 字段 " + key + " 不是正整数：" + value, output);
    }

    private static String tail(String text) {
        if (text == null) {
            return "";
        }
        String trimmed = text.strip();
        if (trimmed.length() <= MAX_TAIL_CHARS) {
            return trimmed;
        }
        return trimmed.substring(trimmed.length() - MAX_TAIL_CHARS);
    }

    private static HeronBusinessException fail(String reason, String output) {
        String suffix = output == null || output.isBlank() ? "" : "；输出尾部：" + tail(output);
        return new HeronBusinessException(ERROR_STATUS, ERROR_CODE, reason + suffix);
    }

    private static HeronBusinessException invalidSpec(String reason) {
        return new HeronBusinessException(VisualSpecs.ERROR_STATUS, VisualSpecs.ERROR_CODE, reason);
    }
}
