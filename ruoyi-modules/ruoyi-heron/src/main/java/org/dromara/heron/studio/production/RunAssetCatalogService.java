package org.dromara.heron.studio.production;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronAsset;
import org.dromara.heron.domain.HeronAssetVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronRunAsset;
import org.dromara.heron.persistence.mapper.HeronAssetMapper;
import org.dromara.heron.persistence.mapper.HeronAssetVersionMapper;
import org.dromara.heron.persistence.mapper.HeronRunAssetMapper;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Run 绑定资产读取：绑定行只引用具体 asset_version_id，这里把主档与版本拼成执行快照。
 *
 * <p>资产或版本被删掉时直接拒绝，不静默跳过——跳过等于把 PINNED 约束悄悄降级成 AUTO。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RunAssetCatalogService implements RunAssetResolver {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronRunAssetMapper runAssets;
    private final HeronAssetMapper assets;
    private final HeronAssetVersionMapper versions;

    @Override
    public List<BoundAsset> resolve(long runId) {
        List<HeronRunAsset> bindings = runAssets.selectByRun(runId);
        if (bindings.isEmpty()) {
            return List.of();
        }
        List<BoundAsset> resolved = new ArrayList<>(bindings.size());
        for (HeronRunAsset binding : bindings) {
            HeronAsset asset = assets.selectById(binding.getAssetId());
            HeronAssetVersion version = versions.selectById(binding.getAssetVersionId());
            if (asset == null || version == null || !asset.getId().equals(version.getAssetId())) {
                throw new HeronBusinessException(409, "asset_binding_missing",
                    "Run 绑定的资产或版本不存在：asset=" + binding.getAssetId()
                        + " version=" + binding.getAssetVersionId());
            }
            resolved.add(new BoundAsset(asset.getAssetType(), asset.getCode(), asset.getName(),
                binding.getSelectionMode(), binding.getUsageRole(), version.getVersionNo(),
                version.getPrompt(), version.getSource(), version.getLicense(), version.getCompatibility(),
                manifest(version.getManifestJson())));
        }
        resolved.sort(Comparator.comparing(BoundAsset::assetType).thenComparing(BoundAsset::code));
        return List.copyOf(resolved);
    }

    private static JsonNode manifest(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JSON.readTree(json);
        } catch (RuntimeException e) {
            log.warn("资产版本 manifest_json 不可解析，按无清单处理：{}", e.getMessage());
            return null;
        }
    }
}
