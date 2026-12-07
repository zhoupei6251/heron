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
