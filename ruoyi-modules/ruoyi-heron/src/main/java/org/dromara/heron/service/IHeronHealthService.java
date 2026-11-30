package org.dromara.heron.service;

import org.dromara.heron.domain.vo.HeronHealthVo;

/** 只读健康概览，供操作台底部状态条使用。 */
public interface IHeronHealthService {
    /** 汇总各产线状态、暂停原因与最近失败，供操作台状态条展示。 */
    HeronHealthVo overview();
}
