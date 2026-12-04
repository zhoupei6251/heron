package org.dromara.heron.studio.production;

import org.dromara.heron.domain.HeronAsset;
import org.dromara.heron.domain.HeronAssetVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronRunAsset;
import org.dromara.heron.persistence.mapper.HeronAssetMapper;
import org.dromara.heron.persistence.mapper.HeronAssetVersionMapper;
import org.dromara.heron.persistence.mapper.HeronRunAssetMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Run 绑定资产读取：拼快照、缺档即拒、按类型+编码排序。 */
class RunAssetCatalogServiceTest {

    private final HeronRunAssetMapper runAssets = mock(HeronRunAssetMapper.class);
    private final HeronAssetMapper assets = mock(HeronAssetMapper.class);
    private final HeronAssetVersionMapper versions = mock(HeronAssetVersionMapper.class);
    private final RunAssetCatalogService service = new RunAssetCatalogService(runAssets, assets, versions);

    @Test
    void resolveJoinsAssetAndVersionIntoSnapshot() {
        HeronRunAsset binding = new HeronRunAsset();
        binding.setRunId(1L);
        binding.setAssetId(10L);
        binding.setAssetVersionId(11L);
        binding.setSelectionMode("PINNED");
        binding.setUsageRole("bgm");
        when(runAssets.selectByRun(1L)).thenReturn(List.of(binding));
        when(assets.selectById(10L)).thenReturn(asset(10L, "BGM", "bgm-a"));
        when(versions.selectById(11L)).thenReturn(version(11L, 10L, 3,
            "{\"file\":\"D:/x/a.mp3\",\"useScope\":\"preview+publish\"}"));

        List<BoundAsset> resolved = service.resolve(1L);
        assertEquals(1, resolved.size());
        BoundAsset asset = resolved.getFirst();
        assertEquals("BGM", asset.assetType());
        assertEquals("bgm-a", asset.code());
        assertEquals("PINNED", asset.mode());
        assertEquals(3, asset.versionNo());
        assertEquals("D:/x/a.mp3", asset.manifest().path("file").asString());
        assertEquals("preview+publish", asset.manifest().path("useScope").asString());
    }

    @Test
    void missingAssetOrVersionIsRejectedNotSkipped() {
        HeronRunAsset binding = new HeronRunAsset();
        binding.setRunId(1L);
        binding.setAssetId(10L);
        binding.setAssetVersionId(99L);
        binding.setSelectionMode("PINNED");
        when(runAssets.selectByRun(1L)).thenReturn(List.of(binding));
        when(assets.selectById(10L)).thenReturn(asset(10L, "BGM", "bgm-a"));
        when(versions.selectById(99L)).thenReturn(null);

        var error = assertThrows(HeronBusinessException.class, () -> service.resolve(1L));
        assertEquals("asset_binding_missing", error.getCode());
    }

    @Test
    void versionBelongingToAnotherAssetIsRejected() {
        HeronRunAsset binding = new HeronRunAsset();
        binding.setRunId(1L);
        binding.setAssetId(10L);
        binding.setAssetVersionId(11L);
        binding.setSelectionMode("PREFERRED");
        when(runAssets.selectByRun(1L)).thenReturn(List.of(binding));
        when(assets.selectById(10L)).thenReturn(asset(10L, "VOICE", "voice-a"));
        when(versions.selectById(11L)).thenReturn(version(11L, 77L, 1, null));

        var error = assertThrows(HeronBusinessException.class, () -> service.resolve(1L));
        assertEquals("asset_binding_missing", error.getCode());
    }

    @Test
    void emptyBindingsResolveToEmptyList() {
        when(runAssets.selectByRun(any(Long.class))).thenReturn(List.of());
        assertEquals(0, service.resolve(5L).size());
    }

    private HeronAsset asset(long id, String type, String code) {
        HeronAsset asset = new HeronAsset();
        asset.setId(id);
        asset.setAssetType(type);
        asset.setCode(code);
        return asset;
    }

    private HeronAssetVersion version(long id, long assetId, int versionNo, String manifest) {
        HeronAssetVersion version = new HeronAssetVersion();
        version.setId(id);
        version.setAssetId(assetId);
        version.setVersionNo(versionNo);
        version.setManifestJson(manifest);
        return version;
    }
}
