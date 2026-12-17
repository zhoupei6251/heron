package org.dromara.heron.kernel.run;

import lombok.RequiredArgsConstructor;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronVideoProject;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.dromara.heron.persistence.mapper.HeronVideoProjectMapper;
import org.springframework.stereotype.Component;

/**
 * 视频项目访问解析：沿用视频项目 owner 与 {@code heron:project:*} 权限。
 */
@Component
@RequiredArgsConstructor
public class VideoRunProjectAccessResolver implements RunProjectAccessResolver {

    private final HeronVideoProjectMapper projects;
    private final HeronAccessService access;

    @Override
    public boolean supports(ProductionBizType type) {
        return type != ProductionBizType.article_line && type != ProductionBizType.music_video;
    }

    @Override
    public void require(long projectId, String permission) {
        HeronVideoProject project = projects.selectById(projectId);
        if (project == null) {
            throw new HeronAccessException();
        }
        access.requireObject(project.getOwnerId(), ProductionBizType.vibe_video, permission);
    }
}
