package org.dromara.heron.video.pipeline;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.heron.api.contract.VisualMode;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.video.pipeline.VideoProductionDomain.TemplateInfo;
import org.dromara.heron.video.pipeline.VideoProductionDomain.TemplateStyle;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/** 读取视频模板的资产锁和能力声明，保持默认模板的选择顺序。 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class VideoTemplateCatalog {

    private final HeronProductionProperties properties;

    /** 模板自带资产锁：谁改模板谁用 script/tools/template-lock.mjs 重新生成 LOCK.json，不改部署配置。 */
    Map<String, Object> lockedAssets(String templateKey) {
        Path lock = lockFile(templateKey);
        if (lock == null || !Files.isRegularFile(lock)) {
            // 目录整个不在说明这套模板已被删除：跑 template-lock 也救不回来，该做的是重选版式
            String message = lock != null && Files.isDirectory(lock.getParent())
                ? "模板 " + templateKey + " 缺少 LOCK.json，请运行 script/tools/template-lock.mjs 生成"
                : "模板 " + templateKey + " 不存在，该作品需要重新选版式";
            throw new HeronBusinessException(503, "news_assets_unconfigured", message);
        }
        Map<String, Object> asset = new TreeMap<>();
        try {
            JsonNode node = JsonUtils.getJsonMapper().readTree(Files.readString(lock, StandardCharsets.UTF_8));
            for (String key : List.of("templateKey", "templateVersion", "fontSha256", "voiceKey", "voiceVersion", "assetManifestSha256")) {
                String value = node.path(key).asText();
                if (!value.matches(key.endsWith("Sha256") ? "[0-9a-f]{64}" : "[a-zA-Z0-9_.-]{1,80}")) throw new IllegalArgumentException();
                asset.put(key, value);
            }
        } catch (IOException | RuntimeException e) {
            throw new HeronBusinessException(503, "news_assets_invalid", "LOCK.json 不完整或无法读取");
        }
        if (!templateKey.equals(asset.get("templateKey"))) {
            throw new HeronBusinessException(503, "news_assets_invalid", "LOCK.json 的 templateKey 与目录名不一致");
        }
        return asset;
    }

    /** 认领用：还没有可用模板时返回空表，让作品先落默认值；真正的拒绝留在生成闸。 */
    Map<String, Object> lockedAssetsIfConfigured() {
        List<String> keys = availableTemplates();
        return keys.isEmpty() ? Map.of() : lockedAssets(keys.get(0));
    }

    /** 可用模板：根目录下带 LOCK.json 的子目录，按名字排序，保证默认选择稳定。 */
    List<String> availableTemplates() {
        Path root = properties.getNewsTemplate();
        if (root == null || !Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> dirs = Files.list(root)) {
            return dirs.filter(Files::isDirectory)
                .filter(dir -> Files.isRegularFile(dir.resolve("LOCK.json")))
                .filter(dir -> properties.isArticleEnabled()
                    || dir.getFileName().toString().startsWith("news-data-")
                    || dir.getFileName().toString().startsWith("knowledge-"))
                .map(dir -> dir.getFileName().toString())
                .sorted()
                .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 列出当前可用模板并读取各自 template.json 的元信息，供线内编辑选版式。
     *
     * <p>元信息读取失败只退回模板标识与空能力，不阻断选择；真正的拒绝留在生成闸。
     */
    List<TemplateInfo> templateCatalog() {
        Path root = properties.getNewsTemplate();
        return availableTemplates().stream().map(key -> {
            String name = key;
            String description = "";
            List<String> lines = List.of();
            List<String> sceneTypes = List.of();
            String aspectRatio = null;
            Integer minDuration = null;
            Integer maxDuration = null;
            TemplateStyle style = null;
            VisualMode visualMode = VisualMode.TWO_D;
            if (root != null) {
                Path meta = root.toAbsolutePath().normalize().resolve(key).resolve("template.json");
                if (Files.isRegularFile(meta)) {
                    try {
                        JsonNode node = JsonUtils.getJsonMapper().readTree(Files.readString(meta, StandardCharsets.UTF_8));
                        name = node.path("name").asString(key);
                        description = node.path("description").asString("");
                        lines = strings(node.path("supportedLines"));
                        sceneTypes = strings(node.path("supportedSceneTypes"));
                        aspectRatio = node.path("aspectRatio").asString("");
                        visualMode = VisualMode.ofKey(node.path("visualMode").asString(""));
                        JsonNode duration = node.path("recommendedDuration");
                        if (duration.isObject()) {
                            minDuration = duration.path("min").isInt() ? duration.path("min").asInt() : null;
                            maxDuration = duration.path("max").isInt() ? duration.path("max").asInt() : null;
                        }
                        JsonNode styleNode = node.path("style");
                        if (styleNode.isObject()) {
                            style = new TemplateStyle(
                                styleNode.path("key").asString(""),
                                styleNode.path("name").asString(""),
                                styleNode.path("label").asString(""),
                                styleNode.path("role").asString(""),
                                strings(styleNode.path("narratives")),
                                styleNode.path("bg").asString(""),
                                styleNode.path("fg").asString(""),
                                styleNode.path("accent").asString(""));
                        }
                    } catch (IOException | RuntimeException e) {
                        // 元信息只是选择用的辅助信息，读坏了退回模板标识与空能力；模板本身仍由 LOCK.json 与闸判定
                    }
                }
            }
            return new TemplateInfo(key, name, description, lines, sceneTypes,
                aspectRatio == null || aspectRatio.isBlank() ? null : aspectRatio, minDuration, maxDuration,
                style, visualMode);
        }).toList();
    }

    private static List<String> strings(JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        node.forEach(item -> {
            String text = item.asString("");
            if (!text.isBlank()) {
                values.add(text);
            }
        });
        return List.copyOf(values);
    }

    private Path lockFile(String templateKey) {
        Path root = properties.getNewsTemplate();
        if (root == null || templateKey == null || !templateKey.matches("[a-zA-Z0-9_-]{1,80}")) {
            return null;
        }
        return root.toAbsolutePath().normalize().resolve(templateKey).resolve("LOCK.json");
    }
}
