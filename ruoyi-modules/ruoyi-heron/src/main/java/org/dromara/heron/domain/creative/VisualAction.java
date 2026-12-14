package org.dromara.heron.domain.creative;

/**
 * 一条画面动作。{@code role} 是节奏角色（{@code enter} / {@code build} / {@code land} / {@code settle} / {@code cut}），
 * 与参考卡的「节奏模板」同一套词汇；旧冻结产物没有该字段，保持 {@code null} 不判死。
 */
public record VisualAction(int timeMs, String description, String beatAnchorRef, String role) {
    public VisualAction(int timeMs, String description, String beatAnchorRef) {
        this(timeMs, description, beatAnchorRef, null);
    }
}
