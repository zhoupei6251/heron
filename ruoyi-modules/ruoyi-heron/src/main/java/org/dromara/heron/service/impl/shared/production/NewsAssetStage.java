package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.domain.HeronBusinessException;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.bo.MediaAssetSelectionBo;
import org.dromara.heron.domain.vo.MediaAssetGateVo;
import org.dromara.heron.domain.vo.MediaAssetSelectionVo;
import org.dromara.heron.service.impl.shared.media.MediaAssetStorage;
import org.dromara.heron.service.IMediaAssetService;
import org.dromara.heron.service.impl.shared.source.NewsSourceFetcher;
import tools.jackson.databind.JsonNode;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 场景素材选材：许可素材解析、下载、旧证据图回退与选择恢复。 */
@Slf4j
public final class NewsAssetStage {

    private final IMediaAssetService mediaAssets;
    private final HttpClient assetHttp;
    private final NewsSourceFetcher fetcher;

    public NewsAssetStage(IMediaAssetService mediaAssets, HttpClient assetHttp, NewsSourceFetcher fetcher) {
        this.mediaAssets = mediaAssets;
        this.assetHttp = assetHttp;
        this.fetcher = fetcher;
    }

    Map<String, String> materializeImages(Path work, JsonNode script, JsonNode input,
                                                   List<MediaAssetSelectionVo> selections) {
        Map<String, String> resolved = new TreeMap<>();
        JsonNode scenes = script.path("scenes");
        for (int index = 0; index < scenes.size(); index++) {
            resolved.putAll(resolveSceneAssets(work, scenes.get(index), index + 1, input, selections));
        }
        return resolved;
    }

    protected Map<String, String> resolveSceneAssets(Path work, JsonNode scene, int sceneNumber, JsonNode input,
                                                      List<MediaAssetSelectionVo> selections) {
        if (mediaAssets == null) {
            return legacySceneAssets(work, scene, sceneNumber, input);
        }
        if (!"IMAGE".equalsIgnoreCase(scene.path("scene_type").asString(""))) {
            return Map.of();
        }
        String sceneId = scene.path("scene_id").asString("");
        JsonNode visual = scene.path("visual");
        JsonNode firstAsset = visual.path("assets").isArray() && !visual.path("assets").isEmpty()
            ? visual.path("assets").get(0) : visual;
        MediaAssetSelectionBo request = new MediaAssetSelectionBo(sceneId, sceneNumber,
            "IMAGE", assetId(scene), visual.path("orientation").asString("PORTRAIT"),
            keywords(visual.path("keywords")), firstAsset.path("source_url").asString(""));
        MediaAssetSelectionVo selected = mediaAssets.selectForScene(request);
        if (selected == null || selected.getGate() == null || !selected.getGate().isPassed()) {
            throw new HeronBusinessException(409, "news_media_asset_rejected", "场景素材选择没有返回通过的 assets 闸");
        }
        selections.add(selected);
        if (!"SELECTED".equals(selected.getStatus())) {
            selected.setImageValue("");
            return Map.of(String.valueOf(sceneNumber), "");
        }
        try {
            byte[] bytes = downloadSelectedAsset(selected);
            if (bytes.length > MediaAssetStorage.MAX_BYTES || !DigestUtil.sha256Hex(bytes)
                .equalsIgnoreCase(selected.getContentSha256())) {
                throw new HeronBusinessException(409, "news_media_asset_integrity", "选中素材的大小上限或 SHA-256 不匹配");
            }
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null || image.getWidth() != selected.getWidth() || image.getHeight() != selected.getHeight()
                || (!png(bytes) && !jpeg(bytes))) {
                throw new HeronBusinessException(409, "news_media_asset_integrity", "选中素材不是声明尺寸的 PNG/JPEG 图像");
            }
            String name = "scene" + sceneNumber + (jpeg(bytes) ? ".jpg" : ".png");
            Files.write(work.resolve(name), bytes);
            selected.setImageValue(name);
            return Map.of(String.valueOf(sceneNumber), name);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HeronBusinessException(503, "news_media_asset_download_interrupted", "素材下载被中断", e);
        } catch (IOException | RuntimeException e) {
            String reason = "选中素材下载或完整性校验失败，场景显式退回纯文字：" + e.getClass().getSimpleName();
            selected.setStatus("TEXT_ONLY");
            selected.setReasonCode("asset_download_failed");
            selected.setReason(reason);
            selected.setImageValue("");
            selected.setGate(new MediaAssetGateVo("scene:" + sceneId, "asset_download_failed", reason,
                true, null, true));
            log.warn("场景 {} 素材回退纯文字: {}", sceneId, e.getClass().getSimpleName());
            return Map.of(String.valueOf(sceneNumber), "");
        }
    }

    protected byte[] downloadSelectedAsset(MediaAssetSelectionVo selected) throws IOException, InterruptedException {
        URI uri = URI.create(selected.getImageValue());
        if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
            || uri.getHost() == null) {
            throw new IOException("OSS 地址非法");
        }
        HttpResponse<InputStream> response = assetHttp.send(HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            response.body().close();
            throw new IOException("OSS 返回 " + response.statusCode());
        }
        try (InputStream body = response.body()) {
            return body.readNBytes(Math.toIntExact(MediaAssetStorage.MAX_BYTES) + 1);
        }
    }

    private static boolean png(byte[] bytes) {
        return bytes.length >= 8 && (bytes[0] & 0xff) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N'
            && bytes[3] == 'G' && bytes[4] == 0x0d && bytes[5] == 0x0a && bytes[6] == 0x1a && bytes[7] == 0x0a;
    }

    private static boolean jpeg(byte[] bytes) {
        return bytes.length >= 2 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8;
    }

    private static Long assetId(JsonNode scene) {
        JsonNode visual = scene.path("visual");
        JsonNode firstAsset = visual.path("assets").isArray() && !visual.path("assets").isEmpty()
            ? visual.path("assets").get(0) : visual;
        String value = visual.path("mediaAssetId").asString(visual.path("media_asset_id").asString(
            visual.path("asset_id").asString(firstAsset.path("media_asset_id").asString(
                firstAsset.path("asset_id").asString("")))));
        if (value.isBlank()) {
            return null;
        }
        try {
            long id = Long.parseLong(value);
            if (id <= 0) {
                throw new HeronBusinessException(400, "news_media_asset_id_invalid", "显式素材 ID 非法，拒绝自动选材");
            }
            return id;
        } catch (NumberFormatException e) {
            if (firstAsset.path("asset_id").asString("").equals(value) && firstAsset.path("source_url").isTextual()) {
                return null;
            }
            throw new HeronBusinessException(400, "news_media_asset_id_invalid", "显式素材 ID 非法，拒绝自动选材");
        }
    }

    private static List<String> keywords(JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        node.forEach(item -> {
            String value = item.asString("");
            if (!value.isBlank()) {
                values.add(value);
            }
        });
        return values;
    }

    private static MediaAssetSelectionVo restoreMediaSelection(JsonNode node) {
        MediaAssetSelectionVo selected = new MediaAssetSelectionVo();
        selected.setSceneId(node.path("sceneId").asString(""));
        selected.setSceneNumber(node.path("sceneNumber").isIntegralNumber() ? node.path("sceneNumber").asInt() : null);
        selected.setSceneType(node.path("sceneType").asString(""));
        selected.setStatus(node.path("status").asString(""));
        selected.setReasonCode(node.path("reasonCode").asString(""));
        selected.setReason(node.path("reason").asString(""));
        selected.setImageVariable(node.path("imageVariable").asString(""));
        selected.setImageValue(node.path("imageValue").asString(""));
        selected.setAssetId(node.path("assetId").isIntegralNumber() ? node.path("assetId").asLong() : null);
        selected.setAssetName(node.path("assetName").asString(""));
        selected.setLicenseCode(node.path("licenseCode").asString(""));
        selected.setLicenseEvidenceUri(node.path("licenseEvidenceUri").asString(""));
        selected.setAttribution(node.path("attribution").asString(""));
        selected.setSourceUri(node.path("sourceUri").asString(""));
        selected.setContentSha256(node.path("contentSha256").asString(""));
        selected.setWidth(node.path("width").isIntegralNumber() ? node.path("width").asInt() : null);
        selected.setHeight(node.path("height").isIntegralNumber() ? node.path("height").asInt() : null);
        selected.setOssConfigKey(node.path("ossConfigKey").asString(""));
        selected.setOssKey(node.path("ossKey").asString(""));
        JsonNode measured = node.path("gate").path("measured");
        selected.setGate(new MediaAssetGateVo(node.path("gate").path("inputLocator").asString(""),
            selected.getReasonCode(), selected.getReason(), measured.path("licenseChecked").asBoolean(false),
            selected.getAssetId(), measured.path("fallbackToText").asBoolean(false)));
        return selected;
    }

    private Map<String, String> legacySceneAssets(Path work, JsonNode scene, int sceneNumber, JsonNode input) {
        Map<String, String> resolved = new TreeMap<>();
        JsonNode assets = scene.path("visual").path("assets");
        if (!assets.isArray() || assets.isEmpty()) {
            return resolved;
        }
        JsonNode first = assets.get(0);
        String url = first.path("source_url").asString("");
        if (url.isBlank()) {
            url = indexEvidenceAssets(input).getOrDefault(first.path("asset_id").asString(""), "");
        }
        if (url.isBlank()) {
            return resolved;
        }
        try {
            var bytes = fetcher.fetchImage(java.net.URI.create(url));
            if (bytes.isEmpty()) {
                return resolved;
            }
            String name = "scene" + sceneNumber + imageExt(url);
            Files.write(work.resolve(name), bytes.get());
            resolved.put(String.valueOf(sceneNumber), name);
        } catch (RuntimeException | IOException e) {
            log.warn("场景 {} 的配图取不到，退化成纯文字: {}", sceneNumber, e.getMessage());
        }
        return resolved;
    }

    private static Map<String, String> indexEvidenceAssets(JsonNode input) {
        Map<String, String> byAsset = new java.util.HashMap<>();
        JsonNode assets = input.path("evidence").path("assets");
        if (assets.isArray()) {
            for (JsonNode asset : assets) {
                byAsset.put(asset.path("asset_id").asString(""), asset.path("source_url").asString(""));
            }
        }
        return byAsset;
    }

    private static String imageExt(String url) {
        String lower = url.toLowerCase();
        int query = lower.indexOf('?');
        if (query >= 0) {
            lower = lower.substring(0, query);
        }
        for (String ext : List.of(".png", ".jpg", ".jpeg", ".webp", ".gif")) {
            if (lower.endsWith(ext)) {
                return ext;
            }
        }
        return ".jpg";
    }
}
