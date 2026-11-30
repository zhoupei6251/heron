package org.dromara.heron.service;

import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;

/**
 * 固定流水线执行入口，不通过 HTTP 暴露。
 */
public interface IProductionPipeline {

    /**
     * 执行一次完整流水线。
     *
     * <p>失败抛异常，error_code / error_reason 由执行核心收口；中途检查到执行权失效应尽早返回 false/抛中断。
     */
    ProductionResultVo execute(ProductionRunVo run);
}
