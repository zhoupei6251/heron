package org.dromara.heron.domain.enums;

import java.util.Locale;

/** 热点视频学习状态；LEARNED 是不可逆终态。 */
public enum TrendLearnState {

    /** 已采集到，尚未被选去学习。 */
    SEEN,
    /** 已被选为学习对象。 */
    SELECTED,
    /** 原片已下载。 */
    DOWNLOADED,
    /** 已拆解出技法卡。 */
    DECOMPOSED,
    /** 技法卡已入库；不可逆终态。 */
    LEARNED,
    /** 下载失败，可重试。 */
    DOWNLOAD_FAILED,
    /** 拆解失败，可重试。 */
    DECOMPOSE_FAILED,
    /** 归纳失败，可重试。 */
    LEARN_FAILED;

    /**
     * 宽松解析学习状态。
     *
     * @param value 数据库或调用方传入的状态文本；null/空白按 {@link #SEEN}
     * @return 对应枚举值
     * @throws IllegalArgumentException 值不在枚举内
     */
    public static TrendLearnState of(String value) {
        if (value == null || value.isBlank()) {
            return SEEN;
        }
        return valueOf(value.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * 是否允许重新推进学习。
     *
     * @return true 表示尚未开始（{@link #SEEN}）或上次失败，可再次调度；
     *         false 表示正在流程中或已学完
     */
    public boolean retryable() {
        return this == SEEN || this == DOWNLOAD_FAILED || this == DECOMPOSE_FAILED || this == LEARN_FAILED;
    }

    /**
     * 是否到达不可逆终态。
     *
     * @return true 仅当状态为 {@link #LEARNED}
     */
    public boolean terminal() {
        return this == LEARNED;
    }
}
