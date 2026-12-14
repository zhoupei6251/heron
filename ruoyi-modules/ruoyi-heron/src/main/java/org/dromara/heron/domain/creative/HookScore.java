package org.dromara.heron.domain.creative;

/** 单项 0–5 分；总分 25，18 分是进入导演阶段的门槛。 */
public record HookScore(int specificity, int address, int stakes, int curiosity, int brevity) {
    public int total() {
        return specificity + address + stakes + curiosity + brevity;
    }
}
