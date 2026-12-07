package org.dromara.heron.kernel.run;

import lombok.RequiredArgsConstructor;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.springframework.stereotype.Component;

/**
 * 图文项目访问解析：图文项目用创建人作为归属人，权限前缀固定为 {@code heron:articleProject:*}。
 */
@Component
@RequiredArgsConstructor
public class ArticleRunProjectAccessResolver implements RunProjectAccessResolver {

    private final HeronArticleProjectMapper projects;
    private final HeronAccessService access;

    @Override
    public boolean supports(ProductionBizType type) {
        return type == ProductionBizType.article_v3;
    }

    @Override
    public void require(long projectId, String permission) {
        HeronArticleProject project = projects.selectById(projectId);
        if (project == null) {
            throw new HeronAccessException();
        }
        access.requireObject(project.getCreateBy(), ProductionBizType.article_v3, permission);
    }
}
