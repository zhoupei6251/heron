package org.dromara.heron.studio.production;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronArtifact;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.HeronVideoProject;
import org.dromara.heron.domain.vo.ArtifactVo;
import org.dromara.heron.domain.vo.ProductionArtifactVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.persistence.mapper.HeronArtifactMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronVideoProjectMapper;
import org.dromara.heron.api.IArtifactCatalogService;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 产物目录实现：文件定位与 SHA 来自现有 ArtifactService，不重复存储文件。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArtifactCatalogServiceImpl implements IArtifactCatalogService {

    private final HeronArtifactMapper artifacts;
    private final HeronVideoProjectMapper projects;
    private final HeronProductionTaskMapper productions;
    private final HeronAccessService access;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void index(HeronRunTask task, long versionId, List<ProductionArtifactVo> result) {
        if (task == null || result == null || result.isEmpty()) {
            return;
        }
        for (ProductionArtifactVo item : result) {
            if (item == null || item.artifactId() == null || item.sha256() == null) {
                continue;
            }
            if (artifacts.byRunName(task.getRunId(), item.artifactId()) != null) {
                continue;
            }
            HeronArtifact row = new HeronArtifact();
            row.setId(IdUtil.getSnowflakeNextId());
            row.setArtifactId(item.artifactId());
            row.setProjectId(task.getProjectId());
            row.setRunId(task.getRunId());
            row.setRunTaskId(task.getId());
            row.setVersionId(versionId);
            row.setArtifactType(item.kind());
            row.setFileName(fileName(item.storageKey(), item.artifactId()));
            row.setMediaType(item.mediaType());
            row.setStorageKey(item.storageKey());
            row.setBytes(item.bytes());
            row.setSha256(item.sha256());
            row.setStatus("available");
            row.setCreateTime(LocalDateTime.now());
            row.setUpdateTime(LocalDateTime.now());
            if (artifacts.insert(row) != 1) {
                log.warn("产物目录写入失败 runId={} artifactId={}", task.getRunId(), item.artifactId());
            }
        }
    }

    @Override
    public List<ArtifactVo> listByProject(long projectId) {
        requireProject(projectId);
        return artifacts.selectByProject(projectId).stream()
            .map(item -> MapstructUtils.convert(item, ArtifactVo.class)).toList();
    }

    @Override
    public List<ArtifactVo> listByRun(long runId) {
        HeronProductionTask run = productions.selectById(runId);
        if (run == null) {
            throw new HeronAccessException();
        }
        requireProject(run.getProjectId());
        return artifacts.selectByRun(runId).stream()
            .map(item -> MapstructUtils.convert(item, ArtifactVo.class)).toList();
    }

    private void requireProject(Long projectId) {
        if (projectId == null) {
            throw new HeronAccessException();
        }
        HeronVideoProject project = projects.selectById(projectId);
        if (project == null) {
            throw new HeronAccessException();
        }
        access.requireObject(project.getOwnerId(), ProductionBizType.vibe_video, "heron:project:query");
    }

    private static String fileName(String storageKey, String artifactId) {
        if (storageKey == null || storageKey.isBlank()) {
            return artifactId;
        }
        int slash = Math.max(storageKey.lastIndexOf('/'), storageKey.lastIndexOf('\\'));
        return slash >= 0 && slash < storageKey.length() - 1 ? storageKey.substring(slash + 1) : artifactId;
    }
}
