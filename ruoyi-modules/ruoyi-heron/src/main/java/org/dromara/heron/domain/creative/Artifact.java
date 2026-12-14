package org.dromara.heron.domain.creative;

import java.util.List;

/** 同一内容、冻结输入及父件得到同一个身份，返工不覆盖旧身份。 */
public record Artifact<T>(String id, int schemaVersion, String type, String inputHash,
                          String outputHash, List<String> parentArtifactIds, T body) {
    public Artifact { parentArtifactIds = List.copyOf(parentArtifactIds); }
}
