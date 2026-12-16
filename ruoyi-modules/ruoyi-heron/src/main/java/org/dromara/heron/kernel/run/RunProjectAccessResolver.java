package org.dromara.heron.kernel.run;

import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.enums.ProductionBizType;

/**
 * Run 所属项目的访问边界。
 *
 * <p>图文与视频各有自己的 Project 表；执行内核不再硬编码 {@code HeronVideoProject}，
 * 只调用本接口完成归属和权限校验。
 */
public interface RunProjectAccessResolver {

    /**
     * @param type 业务线
     * @return 是否负责该业务线
     */
    boolean supports(ProductionBizType type);

    /**
     * 校验当前用户能否访问该项目；无权限时抛 {@code HeronAccessException}。
     *
     * @param projectId  项目 ID
     * @param permission 动作权限串
     */
    void require(long projectId, String permission);

    /** 校验重试权限；需要重新占用项目的业务线在重试事务内处理。 */
    default void requireForRetry(HeronProductionTask run, String permission) {
        require(run.getProjectId(), permission);
    }
}
