package org.dromara.heron.domain.creative;

import java.util.List;
import java.util.Map;

/**
 * 音效落点：{@code timeMs} 直给毫秒；{@code eventRef} 绑定本镜动作下标，与画面同一时刻；
 * {@code beatAnchorRef} 绑拍点。三者至少给一个，解析后时刻落在本镜内。
 */
public record SoundCuePlan(Integer timeMs, String assetRef, Integer eventRef, String beatAnchorRef) {

    /** 旧冻结产物只有 timeMs 与 assetRef。 */
    public SoundCuePlan(int timeMs, String assetRef) {
        this(timeMs, assetRef, null, null);
    }

    /** 解析后的绝对毫秒；校验与导演归一共用 {@link CreativeContracts#resolveEventTime}。 */
    public int resolveMs(List<VisualAction> actions, Map<String, BeatAnchor> anchors, int shotStart, int shotEnd) {
        return CreativeContracts.resolveEventTime(actions, anchors, shotStart, shotEnd, eventRef, beatAnchorRef, timeMs);
    }
}
