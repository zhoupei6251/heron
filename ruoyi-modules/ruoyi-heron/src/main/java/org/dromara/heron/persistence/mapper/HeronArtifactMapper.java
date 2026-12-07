package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronArtifact;
import org.dromara.heron.domain.vo.ArtifactVo;

import java.util.List;

/** 产物目录持久层。 */
public interface HeronArtifactMapper extends BaseMapperPlus<HeronArtifact, ArtifactVo> {

    /** 按 Run 与逻辑产物名查重。 */
    default HeronArtifact byRunName(long runId, String artifactId) {
        return selectOne(QueryBuilder.lambda(HeronArtifact.class)
            .eq(HeronArtifact::getRunId, runId)
            .eq(HeronArtifact::getArtifactId, artifactId)
            .build());
    }

    /** 项目产物列表。 */
    default List<HeronArtifact> selectByProject(long projectId) {
        return selectByProject(projectId, null);
    }

    /** 按产线查询项目产物；projectType 为空时保持旧查询行为。 */
    default List<HeronArtifact> selectByProject(long projectId, String projectType) {
        return selectList(QueryBuilder.lambda(HeronArtifact.class)
            .eq(HeronArtifact::getProjectId, projectId)
            .eq(projectType != null && !projectType.isBlank(), HeronArtifact::getProjectType, projectType)
            .orderByDesc(HeronArtifact::getCreateTime)
            .build());
    }

    /** 某次 Run 的产物列表。 */
    default List<HeronArtifact> selectByRun(long runId) {
        return selectList(QueryBuilder.lambda(HeronArtifact.class)
            .eq(HeronArtifact::getRunId, runId)
            .orderByAsc(HeronArtifact::getArtifactId)
            .build());
    }
}
