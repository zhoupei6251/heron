package org.dromara.heron.content.article.v2;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 图文 V2 的内容中间表示：标题、正文块、视觉槽位和来源说明分开存。
 *
 * <p>头条 HTML、旧版 article JSON 和后续渠道渲染都只是本结构的投影；
 * 事实审校与视觉校验只认这一份结构，不再直接改模型返回的原始 JSON。
 */
public record ArticleDocument(String schemaVersion, String title, List<ArticleBlock> blocks,
                              List<ArticleVisual> visuals, List<SourceNote> sources) {

    public static final String SCHEMA = "heron-article-document/2";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public ArticleDocument {
        schemaVersion = schemaVersion == null || schemaVersion.isBlank() ? SCHEMA : schemaVersion;
        title = title == null ? "" : title.strip();
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
        visuals = visuals == null ? List.of() : List.copyOf(visuals);
        sources = sources == null ? List.of() : List.copyOf(sources);
    }

    /** 正文块；{@code visualId} 为空表示该块不配图。 */
    public record ArticleBlock(String blockId, String type, String text, List<String> claimIds, String visualId) {
        public ArticleBlock {
            blockId = blockId == null ? "" : blockId;
            type = type == null || type.isBlank() ? "PARAGRAPH" : type;
            text = text == null ? "" : text;
            claimIds = claimIds == null ? List.of() : List.copyOf(claimIds);
            visualId = visualId == null || visualId.isBlank() ? null : visualId;
        }
    }

    /**
     * 视觉槽位。{@code decision} 表示为什么需要这张图，而不是图片本身；
     * {@code NONE} 是合法决策，不能把“没有图”当成质量失败。
     */
    public record ArticleVisual(String visualId, String slotId, String role, String decision,
                                String assetId, String caption, String rightsStatus, String aigcStatus) {
        public static final String ROLE_COVER = "COVER";
        public static final String ROLE_INLINE = "INLINE";
        public static final String DECISION_LICENSED_IMAGE = "LICENSED_IMAGE";
        public static final String DECISION_NONE = "NONE";
        public static final String DECISION_DATA_CARD = "DATA_CARD";
        public static final String DECISION_ILLUSTRATION = "ILLUSTRATION";

        public ArticleVisual {
            visualId = visualId == null ? "" : visualId;
            slotId = slotId == null ? "" : slotId;
            role = role == null || role.isBlank() ? ROLE_INLINE : role;
            decision = decision == null || decision.isBlank() ? DECISION_NONE : decision;
            assetId = assetId == null || assetId.isBlank() ? null : assetId;
            caption = caption == null ? "" : caption.strip();
            rightsStatus = rightsStatus == null || rightsStatus.isBlank() ? "UNKNOWN" : rightsStatus;
            aigcStatus = aigcStatus == null || aigcStatus.isBlank() ? "NONE" : aigcStatus;
        }

        public boolean hasAsset() {
            return assetId != null;
        }
    }

    /** 文末来源说明；正文不写“根据某报道”而不给出来源。 */
    public record SourceNote(String sourceId, String title, String url, String publishedAt) {
        public SourceNote {
            sourceId = sourceId == null ? "" : sourceId;
            title = title == null ? "" : title.strip();
            url = url == null ? "" : url.strip();
            publishedAt = publishedAt == null ? "" : publishedAt;
        }
    }

    /** 旧版 article JSON 转 V2 文档；只搬结构，不新增事实。 */
    public static ArticleDocument fromLegacy(JsonNode article) {
        if (article == null || !article.isObject()) {
            return new ArticleDocument(SCHEMA, "", List.of(), List.of(), List.of());
        }
        String title = article.path("title").asString("");
        var blocks = new ArrayList<ArticleBlock>();
        var visuals = new ArrayList<ArticleVisual>();
        JsonNode paragraphs = article.path("paragraphs");
        for (int i = 0; i < paragraphs.size(); i++) {
            JsonNode part = paragraphs.get(i);
            String blockId = "p" + (i + 1);
            String visualId = null;
            JsonNode image = part.path("image");
            if (image.isObject()) {
                visualId = "vis_p" + (i + 1);
                visuals.add(new ArticleVisual(visualId, blockId, ArticleVisual.ROLE_INLINE,
                    ArticleVisual.DECISION_LICENSED_IMAGE, image.path("asset_id").asString(""),
                    image.path("caption").asString(""), image.path("rights_status").asString("UNKNOWN"), "NONE"));
            }
            blocks.add(new ArticleBlock(blockId, i == 0 ? "LEAD" : "PARAGRAPH",
                part.path("text").asString(""), List.of(), visualId));
        }
        String cover = article.path("cover_asset_id").asString("");
        if (!cover.isBlank()) {
            visuals.add(new ArticleVisual("vis_cover", "cover", ArticleVisual.ROLE_COVER,
                ArticleVisual.DECISION_LICENSED_IMAGE, cover, "", article.path("cover_rights_status").asString("UNKNOWN"), "NONE"));
        }
        return new ArticleDocument(SCHEMA, title, blocks, visuals, List.of());
    }

    /** 投影回旧版 article JSON，供现有组包、预览和发布链继续使用。 */
    public ObjectNode toLegacy() {
        ObjectNode article = JSON.createObjectNode();
        article.put("title", title);
        Map<String, ArticleVisual> visualsById = new LinkedHashMap<>();
        for (ArticleVisual visual : visuals) visualsById.put(visual.visualId(), visual);
        String cover = visuals.stream().filter(v -> ArticleVisual.ROLE_COVER.equals(v.role()))
            .map(ArticleVisual::assetId).filter(Objects::nonNull).findFirst().orElse("");
        article.put("cover_asset_id", cover);
        ArrayNode paragraphs = article.putArray("paragraphs");
        for (ArticleBlock block : blocks) {
            if (!"LEAD".equals(block.type()) && !"PARAGRAPH".equals(block.type())) continue;
            ObjectNode part = paragraphs.addObject().put("text", block.text());
            ArticleVisual visual = block.visualId() == null ? null : visualsById.get(block.visualId());
            if (visual != null && visual.hasAsset()) {
                part.putObject("image").put("asset_id", visual.assetId()).put("caption", visual.caption());
            }
        }
        return article;
    }

    public List<ArticleBlock> bodyBlocks() {
        return blocks.stream().filter(b -> "LEAD".equals(b.type()) || "PARAGRAPH".equals(b.type())).toList();
    }

    public ArticleVisual cover() {
        return visuals.stream().filter(v -> ArticleVisual.ROLE_COVER.equals(v.role())).findFirst().orElse(null);
    }

    public ArticleBlock block(String blockId) {
        return blocks.stream().filter(b -> b.blockId().equals(blockId)).findFirst().orElse(null);
    }

    /** 内容指纹只覆盖会进入发布物的结构，避免审计字段造成不同指纹。 */
    public String canonicalJson() {
        ObjectNode root = JSON.createObjectNode();
        root.put("schemaVersion", schemaVersion);
        root.put("title", title);
        ArrayNode body = root.putArray("blocks");
        for (ArticleBlock block : blocks) {
            body.addObject().put("blockId", block.blockId()).put("type", block.type()).put("text", block.text());
        }
        ArrayNode media = root.putArray("visuals");
        for (ArticleVisual visual : visuals) {
            media.addObject().put("visualId", visual.visualId()).put("role", visual.role())
                .put("decision", visual.decision()).put("assetId", visual.assetId())
                .put("caption", visual.caption());
        }
        return JSON.writeValueAsString(root);
    }
}
