package org.dromara.heron.studio.quality;

import java.util.List;
import java.util.Locale;

/**
 * Vibe 修复失败类别。
 *
 * <p>分类只用于归因和后续调参，不自动改变重试次数或提示词。类别必须由报告判据或失败点决定，
 * 不能由“这次想不想重试”反推。
 */
public enum RepairClassification {
    DATA,
    ASSET,
    NARRATIVE,
    PROMPT,
    VISUAL,
    MODEL;

    /**
     * 按稳定错误码归类。先命中 AttentionContract 的明确码，再按前缀归并；
     * 未知错误码不硬塞进某个类别，返回 null 让调用方保留“未分类”。
     *
     * <p>分类只用于归因与复盘调参，不改变重试次数、预算或提示词——不能按类别放宽预算来掩盖错误。
     *
     * @param code 稳定错误码（如 HeronBusinessException#getCode）
     * @return 主类别；空码或未知码返回 null
     */
    public static RepairClassification fromErrorCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String key = code.toLowerCase(Locale.ROOT);
        return switch (key) {
            case "attention_promise_subject_missing", "attention_hook_text_contradiction" -> NARRATIVE;
            case "attention_promise_unfulfilled", "attention_cover_mismatch" -> VISUAL;
            default -> {
                if (key.startsWith("data_") || key.startsWith("fact_") || key.startsWith("evidence_")
                    || key.startsWith("knowledge_")) yield DATA;
                if (key.startsWith("asset_") || key.startsWith("reference_") || key.startsWith("material_")
                    || key.startsWith("carrier_")) yield ASSET;
                if (key.startsWith("hook_") || key.startsWith("narrative_") || key.startsWith("beat_")
                    || key.startsWith("story_")) yield NARRATIVE;
                if (key.startsWith("prompt_") || key.startsWith("contract_")) yield PROMPT;
                if (key.startsWith("visual_") || key.startsWith("cover_") || key.startsWith("layout_")
                    || key.startsWith("subtitle_")) yield VISUAL;
                if (key.startsWith("model_") || key.endsWith("_unavailable") || key.endsWith("_failed")
                    || key.contains("reflect_unavailable") || key.contains("parse_failed")) yield MODEL;
                yield null;
            }
        };
    }

    /**
     * 按判据 ID 归类；未知判据不硬塞进某个类别，返回 null 让调用方保留“未分类”。
     *
     * @param criteria 修复点名的判据
     * @return 主类别；空判据返回 null
     */
    public static RepairClassification fromCriteria(List<String> criteria) {
        if (criteria == null || criteria.isEmpty()) return null;
        for (String id : criteria) {
            String key = id == null ? "" : id.toLowerCase(Locale.ROOT);
            if (key.startsWith("data_") || key.contains("fact") || key.contains("evidence")) return DATA;
            if (key.startsWith("asset_") || key.contains("carrier") || key.contains("material")) return ASSET;
            if (key.startsWith("visual_") || key.contains("cover") || key.contains("subtitle")) return VISUAL;
            if (key.contains("prompt") || key.contains("contract")) return PROMPT;
            if (key.startsWith("hook_") || key.startsWith("closing_") || key.contains("pacing")
                || key.contains("redundancy") || key.contains("progression")) return NARRATIVE;
        }
        return null;
    }
}
