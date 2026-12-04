package org.dromara.system.api;

import java.util.Collection;
import java.util.Set;

/**
 * OSS 元数据引用保护扩展点。
 *
 * <p>业务模块实现后，sys_oss 清理在删除行之前会先询问这些 ossId 是否仍被业务表引用；
 * 只要命中就只统计、不删除。</p>
 *
 * @author heron
 */
public interface OssReferenceGuard {

    /**
     * 返回仍被业务数据引用的 ossId 集合。
     *
     * @param ossIds 待检查的 ossId
     * @return 被引用的 ossId；没有引用返回空集合
     */
    Set<Long> referenced(Collection<Long> ossIds);
}
