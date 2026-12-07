package org.dromara.heron.api;

import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.vo.ArtifactVo;
import org.dromara.heron.domain.vo.ProductionArtifactVo;

import java.util.List;

/**
 * 产物目录：把流水线产物登记成可检索实体，不改变文件存储层。
 */
public interface IArtifactCatalogService {

    /**
     * 登记一次成功 Run 的产物；同一 Run 同名产物幂等。
     *
     * @param task      子任务
     * @param versionId 交付版本
     * @param artifacts 流水线产物
     */
    void index(HeronRunTask task, long versionId, List<ProductionArtifactVo> artifacts);

    /**
     * 查询项目产物。
     *
     * @param projectId 项目 ID
     * @return 产物列表
     */
    List<ArtifactVo> listByProject(long projectId);

    /**
     * 按产线查询项目产物，解决图文/视频项目 ID 分属两张表时的歧义。
     *
     * @param projectId   项目 ID
     * @param projectType {@code ARTICLE} / {@code VIDEO}；为空时保留旧行为
     * @return 产物列表
     */
    List<ArtifactVo> listByProject(long projectId, String projectType);

    /**
     * 查询某次 Run 的产物。
     *
     * @param runId Run ID
     * @return 产物列表
     */
    List<ArtifactVo> listByRun(long runId);
}
