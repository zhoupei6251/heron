package org.dromara.heron.domain.creative;

import java.util.List;

/** 生产结果关联实际交付的源代码指纹，而不是 Agent 的自述。 */
public record SceneManifest(String shotId, String implementationType, String sourcePath, String compositionId,
                               List<String> componentIds, List<String> assetIds, String codeHash, int durationMs,
                               int attempt, String renderStatus) {
    public SceneManifest {
        componentIds = List.copyOf(componentIds);
        assetIds = List.copyOf(assetIds);
    }
}
