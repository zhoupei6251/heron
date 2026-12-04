package org.dromara.heron.studio.production;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronAsset;
import org.dromara.heron.domain.HeronAssetVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunAsset;
import org.dromara.heron.domain.HeronVideoProject;
import org.dromara.heron.domain.bo.AssetBo;
import org.dromara.heron.domain.bo.AssetQueryBo;
import org.dromara.heron.domain.bo.AssetVersionBo;
import org.dromara.heron.domain.bo.RunAssetBo;
import org.dromara.heron.domain.vo.AssetVersionVo;
import org.dromara.heron.domain.vo.AssetVo;
import org.dromara.heron.domain.vo.RunAssetVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.persistence.mapper.HeronAssetMapper;
import org.dromara.heron.persistence.mapper.HeronAssetVersionMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronRunAssetMapper;
import org.dromara.heron.persistence.mapper.HeronVideoProjectMapper;
import org.dromara.heron.api.IAssetService;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 资产库实现。
 *
 * <p>资产版本不可变；Run 只引用具体版本，不引用动态 currentVersionId。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssetServiceImpl implements IAssetService {

    private static final Set<String> TYPES = Set.of("CHARACTER", "SCENE", "PROP", "STYLE", "BGM", "VOICE");
    private static final Set<String> MODES = Set.of("AUTO", "PREFERRED", "PINNED");

    private final HeronAssetMapper assets;
    private final HeronAssetVersionMapper versions;
    private final HeronRunAssetMapper runAssets;
    private final HeronProductionTaskMapper productions;
    private final HeronVideoProjectMapper projects;
    private final HeronAccessService access;

    @Override
    public PageResult<AssetVo> queryPageList(AssetQueryBo bo, PageQuery pageQuery) {
        var wrapper = QueryBuilder.lambda(HeronAsset.class)
            .eqIfText(HeronAsset::getAssetType, bo.getAssetType())
            .likeIfText(HeronAsset::getName, bo.getName())
            .eqIfText(HeronAsset::getStatus, bo.getStatus())
            .betweenParams(HeronAsset::getCreateTime, bo.getParams(), "beginCreateTime", "endCreateTime")
            .orderByDesc(HeronAsset::getUpdateTime)
            .build();
        var page = assets.selectVoPage(pageQuery.build(), wrapper);
        return PageResult.build(page.getRecords(), page.getTotal());
    }

    @Override
    public AssetVo queryById(long assetId) {
        HeronAsset asset = assets.selectById(assetId);
        if (asset == null) {
            throw new HeronBusinessException(404, "asset_not_found", "资产不存在：" + assetId);
        }
        AssetVo vo = MapstructUtils.convert(asset, AssetVo.class);
        vo.setVersions(versions.selectByAsset(assetId).stream()
            .map(item -> MapstructUtils.convert(item, AssetVersionVo.class)).toList());
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AssetVo insertByBo(AssetBo bo) {
        validateType(bo.getAssetType());
        if (assets.byTypeCode(bo.getAssetType(), bo.getCode()) != null) {
            throw new HeronBusinessException(409, "asset_code_conflict", "同类型下资产编码已存在");
        }
        HeronAsset asset = MapstructUtils.convert(bo, HeronAsset.class);
        asset.setId(IdUtil.getSnowflakeNextId());
        asset.setStatus("active");
        if (assets.insert(asset) != 1) {
            throw new HeronBusinessException(503, "asset_insert_failed", "资产创建失败");
        }
        return queryById(asset.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AssetVo updateByBo(AssetBo bo) {
        if (bo == null || bo.getId() == null) {
            throw new HeronBusinessException(400, "asset_id_missing", "修改资产必须提供主键");
        }
        validateType(bo.getAssetType());
        HeronAsset existing = assets.selectById(bo.getId());
        if (existing == null) {
            throw new HeronBusinessException(404, "asset_not_found", "资产不存在：" + bo.getId());
        }
        HeronAsset update = MapstructUtils.convert(bo, HeronAsset.class);
        if (assets.updateById(update) != 1) {
            throw new HeronBusinessException(409, "asset_update_conflict", "资产已被更新，请刷新后重试");
        }
        return queryById(bo.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AssetVo addVersion(AssetVersionBo bo) {
        HeronAsset asset = assets.selectById(bo.getAssetId());
        if (asset == null) {
            throw new HeronBusinessException(404, "asset_not_found", "资产不存在：" + bo.getAssetId());
        }
        int versionNo = versions.maxVersionNo(asset.getId()) + 1;
        HeronAssetVersion version = new HeronAssetVersion();
        version.setId(IdUtil.getSnowflakeNextId());
        version.setAssetId(asset.getId());
        version.setVersionNo(versionNo);
        version.setPrompt(bo.getPrompt());
        version.setGenerationConfig(bo.getGenerationConfig());
        version.setManifestJson(bo.getManifestJson());
        version.setPreviewArtifactId(bo.getPreviewArtifactId());
        version.setLicense(bo.getLicense());
        version.setSource(bo.getSource());
        version.setCompatibility(bo.getCompatibility());
        version.setContentHash(bo.getContentHash());
        version.setStatus("active");
        version.setCreateTime(LocalDateTime.now());
        version.setUpdateTime(LocalDateTime.now());
        if (versions.insert(version) != 1) {
            throw new HeronBusinessException(503, "asset_version_insert_failed", "资产版本创建失败");
        }
        assets.lambda()
            .set(HeronAsset::getCurrentVersionId, version.getId())
            .set(HeronAsset::getUpdateTime, LocalDateTime.now())
            .eq(HeronAsset::getId, asset.getId())
            .update();
        log.info("资产新增版本 assetId={} versionNo={} versionId={}", asset.getId(), versionNo, version.getId());
        return queryById(asset.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RunAssetVo bindRunAsset(long runId, RunAssetBo bo) {
        HeronProductionTask run = productions.selectById(runId);
        if (run == null) {
            throw new HeronAccessException();
        }
        requireProject(run.getProjectId(), "heron:asset:edit");
        HeronAsset asset = assets.selectById(bo.getAssetId());
        HeronAssetVersion version = versions.selectById(bo.getAssetVersionId());
        if (asset == null || version == null || !asset.getId().equals(version.getAssetId())) {
            throw new HeronBusinessException(404, "asset_version_not_found", "资产或版本不存在");
        }
        String mode = StringUtils.isBlank(bo.getSelectionMode()) ? "AUTO" : bo.getSelectionMode();
        if (!MODES.contains(mode)) {
            throw new HeronBusinessException(400, "asset_selection_mode_invalid", "选择模式非法：" + mode);
        }
        String role = StringUtils.isBlank(bo.getUsageRole()) ? "general" : bo.getUsageRole();
        HeronRunAsset existing = runAssets.byRunRole(runId, asset.getId(), role);
        if (existing != null) {
            runAssets.lambda()
                .set(HeronRunAsset::getAssetVersionId, version.getId())
                .set(HeronRunAsset::getShotRef, bo.getShotRef())
                .set(HeronRunAsset::getSelectionMode, mode)
                .set(HeronRunAsset::getOverrideSnapshot, bo.getOverrideSnapshot())
                .set(HeronRunAsset::getUpdateTime, LocalDateTime.now())
                .eq(HeronRunAsset::getId, existing.getId())
                .update();
            return toVo(runAssets.selectById(existing.getId()));
        }
        HeronRunAsset row = new HeronRunAsset();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setRunId(runId);
        row.setAssetId(asset.getId());
        row.setAssetVersionId(version.getId());
        row.setUsageRole(role);
        row.setShotRef(bo.getShotRef());
        row.setSelectionMode(mode);
        row.setOverrideSnapshot(bo.getOverrideSnapshot());
        row.setCreateTime(LocalDateTime.now());
        row.setUpdateTime(LocalDateTime.now());
        if (runAssets.insert(row) != 1) {
            throw new HeronBusinessException(503, "run_asset_insert_failed", "Run 资产绑定失败");
        }
        return toVo(row);
    }

    @Override
    public List<RunAssetVo> listRunAssets(long runId) {
        HeronProductionTask run = productions.selectById(runId);
        if (run == null) {
            throw new HeronAccessException();
        }
        requireProject(run.getProjectId(), "heron:asset:query");
        return runAssets.selectByRun(runId).stream().map(this::toVo).toList();
    }

    private RunAssetVo toVo(HeronRunAsset row) {
        RunAssetVo vo = MapstructUtils.convert(row, RunAssetVo.class);
        HeronAsset asset = assets.selectById(row.getAssetId());
        HeronAssetVersion version = versions.selectById(row.getAssetVersionId());
        if (asset != null) {
            vo.setAssetType(asset.getAssetType());
            vo.setAssetName(asset.getName());
        }
        if (version != null) {
            vo.setVersionNo(version.getVersionNo());
        }
        return vo;
    }

    private void requireProject(Long projectId, String permission) {
        if (projectId == null) {
            throw new HeronAccessException();
        }
        HeronVideoProject project = projects.selectById(projectId);
        if (project == null) {
            throw new HeronAccessException();
        }
        access.requireObject(project.getOwnerId(), ProductionBizType.vibe_video, permission);
    }

    private static void validateType(String assetType) {
        if (!TYPES.contains(assetType)) {
            throw new HeronBusinessException(400, "asset_type_invalid", "资产类型非法：" + assetType);
        }
    }
}
