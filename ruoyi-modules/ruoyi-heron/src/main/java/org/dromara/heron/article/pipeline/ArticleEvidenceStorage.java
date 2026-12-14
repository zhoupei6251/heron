package org.dromara.heron.article.pipeline;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.oss.client.OssClient;
import org.dromara.common.oss.factory.OssFactory;
import org.dromara.common.oss.model.Options;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.system.api.OssService;
import org.dromara.system.api.domain.OssDTO;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 图文冻结包的版权凭据边界：ZIP（含 assets.json）连同两份指纹进入对象存储。
 *
 * <p>库内副本仍是读取源；上传失败只记警告，不阻断冻结，也不把「未登记对象存储」当成已持久化。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleEvidenceStorage {

    private final HeronProductionProperties production;
    private final OssService ossService;

    /**
     * 上传冻结包并登记 sys_oss。
     *
     * @return 对象键与配置键；未配置对象存储或上传失败时为 {@code null}，调用方保留库内副本
     */
    public Stored store(long workId, long versionId, String contentSha, String bundleSha, byte[] zip) {
        String configKey = production.getOssConfigKey();
        if (configKey == null || configKey.isBlank()) {
            log.debug("图文冻结包未上传：未配置对象存储 versionId={}", versionId);
            return null;
        }
        String key = "heron/article/" + workId + "/" + versionId + "/" + bundleSha + ".zip";
        try {
            OssClient client = OssFactory.instance(configKey);
            var result = client.upload(key, zip, Options.create().setContentType("application/zip")
                .setMetadata(Map.of("sha256", bundleSha, "contentSha256", contentSha)));
            Map<String, Object> ext = new LinkedHashMap<>();
            ext.put("bizType", "article_sandbox_bundle");
            ext.put("fileSize", zip.length);
            ext.put("contentType", "application/zip");
            ext.put("source", "heron");
            ext.put("refId", Long.toString(versionId));
            ext.put("refType", "article_version");
            ext.put("sha256", bundleSha);
            ext.put("contentSha256", contentSha);
            OssDTO row = new OssDTO();
            row.setService(configKey);
            row.setFileName(result.key());
            row.setOriginalName("article-" + versionId + ".zip");
            row.setFileSuffix(".zip");
            row.setUrl(result.url());
            row.setExt1(JsonUtils.toJsonString(ext));
            ossService.registerUploaded(row);
            log.info("图文冻结包已登记对象存储 workId={} versionId={} key={}", workId, versionId, result.key());
            return new Stored(configKey, result.key());
        } catch (RuntimeException e) {
            log.warn("图文冻结包对象存储失败 workId={} versionId={} key={} reason={}", workId, versionId, key, e.getMessage());
            return null;
        }
    }

    /** 库内副本不可用时取回冻结包；字节指纹仍由调用方重新核对。 */
    public byte[] fetch(String configKey, String key) {
        try {
            return OssFactory.instance(configKey).download(key, (meta, in) -> {
                try {
                    return in.readAllBytes();
                } catch (IOException e) {
                    throw new HeronBusinessException(503, "article_bundle_unreadable", "冻结包读取失败", e);
                }
            });
        } catch (RuntimeException e) {
            if (e instanceof HeronBusinessException business) throw business;
            throw new HeronBusinessException(503, "article_bundle_unreadable", "冻结包读取失败：" + e.getMessage(), e);
        }
    }

    /** 对象存储中的冻结包位置；配置键与对象键都要留着，换配置后仍能找到旧证据。 */
    public record Stored(String configKey, String key) { }
}
