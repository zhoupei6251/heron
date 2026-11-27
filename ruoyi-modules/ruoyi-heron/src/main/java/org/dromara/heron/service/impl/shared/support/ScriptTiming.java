package org.dromara.heron.service.impl.shared.support;

/**
 * 脚本与质检共用的时长口径。
 *
 * <p>单段上限只在这里定义一次：写稿契约与成片质检各自抄一个数字，迟早会在改动时对不上。
 */
public final class ScriptTiming {

    /** 单段时长上限，毫秒。 */
    public static final long LONG_SCENE_MS = 12_000L;

    private ScriptTiming() {
    }
}
