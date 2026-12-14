package org.dromara.heron.domain.creative;

import java.util.List;

/**
 * 讲解稿的一句话：要念出来的原文、所属叙事拍、依据的事实与句后停顿。
 *
 * @param id           句子标识（l1、l2…）
 * @param text         念出来的原文，同时是这句的字幕
 * @param beatRef      所属叙事拍 id
 * @param factRefs     依据的冻结事实 id；纯过渡或设问可为空
 * @param pauseAfterMs 句后停顿毫秒，null 取缺省停顿
 */
public record VoiceLine(String id, String text, String beatRef, List<String> factRefs, Integer pauseAfterMs) {
    public VoiceLine {
        factRefs = factRefs == null ? List.of() : List.copyOf(factRefs);
    }
}
