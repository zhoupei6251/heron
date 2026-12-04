package org.dromara.heron.content.article.v2;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

/** 视觉规格：Java 决定为什么需要、用什么数据；渲染器只负责画。 */
public record VisualSpec(String schemaVersion, String visualId, String role, String kind,
                         List<String> claimIds, String dataSpecArtifactId, Template template,
                         Canvas canvas, Rights rights, Aigc aigc, List<String> fallbacks) {

    public static final String SCHEMA = "article-visual/2";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public VisualSpec {
        schemaVersion = schemaVersion == null || schemaVersion.isBlank() ? SCHEMA : schemaVersion;
        visualId = visualId == null ? "" : visualId;
        role = role == null ? "INLINE" : role;
        kind = kind == null ? "NONE" : kind;
        claimIds = claimIds == null ? List.of() : List.copyOf(claimIds);
        fallbacks = fallbacks == null ? List.of() : List.copyOf(fallbacks);
    }

    public record Template(String id, String version) {
    }

    public record Canvas(int width, int height) {
    }

    public record Rights(String status) {
    }

    public record Aigc(boolean required, String status) {
    }

    public ObjectNode toJson() {
        ObjectNode root = JSON.createObjectNode();
        root.put("schemaVersion", schemaVersion);
        root.put("visualId", visualId);
        root.put("role", role);
        root.put("kind", kind);
        ArrayNode ids = root.putArray("claimIds");
        claimIds.forEach(ids::add);
        if (dataSpecArtifactId != null) root.put("dataSpecArtifactId", dataSpecArtifactId);
        root.putObject("template").put("id", template == null ? "none" : template.id())
            .put("version", template == null ? "2.0.0" : template.version());
        root.putObject("canvas").put("width", canvas == null ? 0 : canvas.width())
            .put("height", canvas == null ? 0 : canvas.height());
        root.putObject("rights").put("status", rights == null ? "UNKNOWN" : rights.status());
        root.putObject("aigc").put("required", aigc != null && aigc.required())
            .put("status", aigc == null ? "NONE" : aigc.status());
        ArrayNode fallbackArray = root.putArray("fallbacks");
        fallbacks.forEach(fallbackArray::add);
        return root;
    }
}
