package org.dromara.heron.kernel.run;

import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 当前业务线对应的项目访问解析器；没有匹配实现时拒绝访问，不回退到视频项目。
 */
@Component
public class RunProjectAccessRouter {

    private final List<RunProjectAccessResolver> resolvers;

    public RunProjectAccessRouter(List<RunProjectAccessResolver> resolvers) {
        this.resolvers = List.copyOf(resolvers);
    }

    /**
     * @param projectId  项目 ID
     * @param type       业务线
     * @param permission 动作权限
     */
    public void require(long projectId, ProductionBizType type, String permission) {
        for (RunProjectAccessResolver resolver : resolvers) {
            if (resolver.supports(type)) {
                resolver.require(projectId, permission);
                return;
            }
        }
        throw new HeronAccessException();
    }
}
