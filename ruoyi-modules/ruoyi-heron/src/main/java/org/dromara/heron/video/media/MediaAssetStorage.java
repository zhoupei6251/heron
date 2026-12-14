package org.dromara.heron.video.media;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.oss.client.OssClient;
import org.dromara.common.oss.factory.OssFactory;
import org.dromara.common.oss.model.Options;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.MediaAsset;
import org.dromara.heron.kernel.artifact.ImageInspector;
import org.dromara.system.api.OssService;
import org.dromara.system.api.domain.OssDTO;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** 素材对象存储边界：校验真实图像、计算指纹与尺寸、上传并登记 sys_oss。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaAssetStorage {

    public static final long MAX_BYTES = 10L * 1024 * 1024;

    private final HeronProductionProperties production;
    private final OssService ossService;

    /**
     * 校验并上传一张素材图：限 10 MiB、仅 PNG/JPEG，计算 SHA-256 与像素尺寸后写入 OSS。
     *
     * @param assetId 素材主键，参与对象键生成
     * @param file    上传文件；空文件、超限、坏图或容器截断都会抛 {@link HeronBusinessException}
     * @return 上传结果与解码后的媒体信息
     */
    public Stored upload(long assetId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new HeronBusinessException(400, "media_asset_file_missing", "素材文件不能为空");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new HeronBusinessException(413, "media_asset_too_large", "素材文件不能超过 10 MiB");
        }
        final byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new HeronBusinessException(400, "media_asset_unreadable", "素材文件无法读取", e);
        }
        String sha256 = DigestUtil.sha256Hex(bytes);
        ImageInspector.ImageInfo image = ImageInspector.inspect(bytes);
        String suffix = "PNG".equals(image.format()) ? ".png" : ".jpg";
        String key = "heron/media/" + assetId + "/" + sha256 + suffix;
        String configKey = configKey();
        log.info("素材上传开始 assetId={} bytes={} format={} size={}x{}", assetId, bytes.length,
            image.format(), image.width(), image.height());
        try {
            OssClient client = OssFactory.instance(configKey);
            var result = client.upload(key, bytes, Options.create().setContentType(image.mediaType())
                .setMetadata(Map.of("sha256", sha256)));
            log.info("素材上传完成 assetId={} key={} url={}", assetId, result.key(), result.url());
            return new Stored(configKey, result.key(), result.url(), bytes.length, sha256, image.mediaType(),
                image.width(), image.height());
        } catch (RuntimeException e) {
            log.warn("素材上传 OSS 失败 assetId={} configKey={} key={} reason={}", assetId, configKey, key, e.getMessage());
            throw new HeronBusinessException(503, "media_asset_oss_upload_failed", "素材上传 OSS 失败: " + e.getMessage(), e);
        }
    }

    /**
     * 把已上传对象登记到 sys_oss，扩展信息记录素材归属、尺寸、许可与来源。
     *
     * @throws HeronBusinessException 503 表示 OSS 元数据登记失败
     */
    public void register(MediaAsset asset, Stored stored) {
        Map<String, Object> ext = new LinkedHashMap<>();
        ext.put("bizType", "media_asset");
        ext.put("fileSize", stored.size());
        ext.put("contentType", stored.mediaType());
        ext.put("source", "heron");
        ext.put("refId", Long.toString(asset.getId()));
        ext.put("refType", "media_asset");
        ext.put("sha256", stored.sha256());
        ext.put("width", stored.width());
        ext.put("height", stored.height());
        ext.put("licenseCode", asset.getLicenseCode());
        ext.put("sourceUri", asset.getSourceUri());
        ext.put("isTemp", false);
        OssDTO row = new OssDTO();
        row.setService(stored.configKey());
        row.setFileName(stored.key());
        row.setOriginalName(asset.getName() + ("image/png".equals(stored.mediaType()) ? ".png" : ".jpg"));
        row.setFileSuffix("image/png".equals(stored.mediaType()) ? ".png" : ".jpg");
        row.setUrl(stored.url());
        row.setExt1(JsonUtils.toJsonString(ext));
        try {
            ossService.registerUploaded(row);
            log.debug("素材 OSS 登记完成 assetId={} key={}", asset.getId(), stored.key());
        } catch (RuntimeException e) {
            log.warn("素材 OSS 元数据登记失败 assetId={} key={} reason={}", asset.getId(), stored.key(), e.getMessage());
            throw new HeronBusinessException(503, "media_asset_oss_register_failed", "素材 OSS 元数据登记失败", e);
        }
    }

    /** 删除 OSS 对象并注销 sys_oss 登记；用于入库失败后的对象回收。 */
    public void delete(Stored stored) {
        log.info("回收素材对象 configKey={} key={}", stored.configKey(), stored.key());
        OssFactory.instance(stored.configKey()).delete(stored.key());
        ossService.unregisterUploaded(stored.configKey(), stored.key());
    }

    private String configKey() {
        String key = production.getOssConfigKey();
        if (key == null || key.isBlank()) {
            throw new HeronBusinessException(503, "media_asset_oss_not_configured", "素材尚未配置 OSS");
        }
        return key;
    }

    public record Stored(String configKey, String key, String url, long size, String sha256,
                        String mediaType, int width, int height) { }
}
