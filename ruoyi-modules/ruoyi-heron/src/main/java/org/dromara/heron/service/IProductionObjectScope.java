package org.dromara.heron.service;

/**
 * 业务锚点归属查询，供提交事务在预留前完成对象范围校验。
 * 未实现该接口的业务线只能依赖预留后的二次校验。
 */
public interface IProductionObjectScope {

    /**
     * 业务对象的归属人；用于提交事务在预留前做对象范围校验。
     *
     * @throws org.dromara.heron.domain.HeronBusinessException 对象不存在时由实现决定失败语义
     */
    long ownerOf(long bizId);
}
