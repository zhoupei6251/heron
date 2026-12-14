package org.dromara.heron.domain.vo;

/**
 * 内部保留期维护结果。
 *
 * <p>失败可重试：开始清理不等于已清理，只有 cleaned=true 才算完成。
 *
 * @param versionId 被处理的版本 id
 * @param cleaned   是否已清理完成；false 可能是 dry-run 或失败，后者看 errorCode
 * @param errorCode 失败码；成功或 dry-run 为 null
 */
public record VideoCleanupVo(Long versionId, boolean cleaned, String errorCode) {
}
