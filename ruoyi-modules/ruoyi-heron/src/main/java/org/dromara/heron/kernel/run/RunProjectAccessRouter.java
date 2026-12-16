package org.dromara.heron.kernel.run;

import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronProductionTask;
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
        resolver(type).require(projectId, permission);
    }

    /** 在重试事务中校验项目权限并取得本次执行权。 */
    public void requireForRetry(HeronProductionTask run, ProductionBizType type, String permission) {
        resolver(type).requireForRetry(run, permission);
    }

    private RunProjectAccessResolver resolver(ProductionBizType type) {
        for (RunProjectAccessResolver resolver : resolvers) {
            if (resolver.supports(type)) {
                return resolver;
            }
        }
        throw new HeronAccessException();
    }
}
