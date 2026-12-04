package org.dromara.heron.content.article;

import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 图文稿件与可编辑 Markdown 的双向编码。
 *
 * <p>导出只写标题、段落和配图位置，署名与许可由图片凭据重算；导入也只认这三样，
 * 不从 Markdown 反向信任任何来源声明。同一份稿件 render 后再 parse 必须回到相同结构，
 * 否则编辑中间稿会悄悄改稿。
 */
public final class ArticleMarkdown {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern HEADING = Pattern.compile("^#\\s+(.+)$");
    private static final Pattern IMAGE = Pattern.compile("^!\\[资料图：(.+?)\\]\\(images/([1-9][0-9]{0,18})\\.(?:png|jpg)\\)$");
    private static final Pattern ATTRIBUTION = Pattern.compile("^资料图：.*$");
    private static final Pattern ESCAPED = Pattern.compile("\\\\([\\p{Punct}])");

    private ArticleMarkdown() { }

    /** 配图的展示要素；许可与署名只用于导出，导入后由图库与凭据重新核验。 */
    public record AssetRef(String file, String provider, String title, String credit, String creatorUrl,
                           String sourcePage, String license, String licenseUrl) { }

    /** 导出可编辑中间稿：标题、段落、配图位置与导出时的署名行。 */
    public static String render(JsonNode article, Map<String, AssetRef> assets) {
        StringBuilder out = new StringBuilder("# ").append(markdownText(article.path("title").asString())).append("\n\n");
        for (JsonNode paragraph : article.path("paragraphs")) {
            out.append(markdownText(paragraph.path("text").asString())).append("\n\n");
            JsonNode image = paragraph.path("image");
            if (!image.isObject()) continue;
            AssetRef asset = assets.get(image.path("asset_id").asString());
            if (asset == null) continue;
            String caption = "资料图：" + markdownText(image.path("caption").asString());
            out.append("![").append(caption).append("](").append(asset.file()).append(")\n\n")
                .append(caption).append(" · ");
            if (asset.credit() != null && !asset.credit().isBlank()) {
                out.append(asset.creatorUrl() == null ? markdownText(asset.credit()) : link(asset.credit(), asset.creatorUrl())).append(" · ");
            }
            if ("openverse".equals(asset.provider()) && asset.title() != null && !asset.title().isBlank()) {
                out.append(markdownText(asset.title())).append(" · ");
            }
            out.append(link("来源" + ("pexels".equals(asset.provider()) ? " Pexels" : " Wikimedia Commons"), asset.sourcePage()))
                .append(" · ").append(link(asset.license(), asset.licenseUrl())).append("\n\n");
        }
        return out.toString();
    }

    /**
     * 把可编辑中间稿解析回稿件对象。
     *
     * @param fallbackCoverId 中间稿不写封面位置，沿用上一版封面；没有历史版本时才退回首张配图
     * @throws HeronBusinessException 400 表示中间稿缺少标题、段落或配图位置不合法
     */
    public static ObjectNode parse(String markdown, String fallbackCoverId) {
        List<String> blocks = blocks(markdown);
        if (blocks.isEmpty()) throw invalid("Markdown 稿件为空");
        Matcher heading = HEADING.matcher(blocks.getFirst());
        if (!heading.matches()) throw invalid("第一块必须是一级标题：以「# 」开头");
        String title = unescape(heading.group(1)).strip();
        if (title.isEmpty()) throw invalid("标题不能为空");

        ObjectNode article = JSON.createObjectNode().put("title", title);
        ArrayNode paragraphs = article.putArray("paragraphs");
        Map<String, Integer> seen = new LinkedHashMap<>();
        String firstImage = null;
        boolean afterImage = false;
        for (int i = 1; i < blocks.size(); i++) {
            String block = blocks.get(i);
            Matcher image = IMAGE.matcher(block);
            if (image.matches()) {
                String assetId = image.group(2);
                if (paragraphs.isEmpty()) throw invalid("配图出现在第一个段落之前：第 " + (i + 1) + " 块");
                if (seen.putIfAbsent(assetId, i) != null) throw invalid("同一张图片不能出现在两个位置：" + assetId);
                ObjectNode last = (ObjectNode) paragraphs.get(paragraphs.size() - 1);
                last.putObject("image").put("asset_id", assetId).put("caption", unescape(image.group(1)).strip());
                if (firstImage == null) firstImage = assetId;
                afterImage = true;
                continue;
            }
            // 署名行只贴在配图之后；正文里本来就以「资料图：」开头的段落不能被吞掉。
            if (afterImage && ATTRIBUTION.matcher(block).matches()) {
                afterImage = false;
                continue;
            }
            afterImage = false;
            String text = unescape(block.replaceAll("\\R+", " ")).strip();
            if (!text.isEmpty()) paragraphs.addObject().put("text", text);
        }
        if (paragraphs.isEmpty()) throw invalid("正文没有任何段落");
        String cover = fallbackCoverId != null && !fallbackCoverId.isBlank() ? fallbackCoverId.strip() : firstImage;
        if (cover != null) article.put("cover_asset_id", cover);
        return article;
    }

    /** 按空行切块；导出保证每个块之间有空行，块内单换行按段落内折行处理。 */
    private static List<String> blocks(String markdown) {
        if (markdown == null) throw invalid("Markdown 稿件为空");
        String normalized = markdown.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');
        List<String> blocks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : normalized.split("\n", -1)) {
            if (line.isBlank()) {
                if (current.length() > 0) {
                    blocks.add(current.toString().strip());
                    current.setLength(0);
                }
            } else {
                if (current.length() > 0) current.append('\n');
                current.append(line);
            }
        }
        if (current.length() > 0) blocks.add(current.toString().strip());
        return blocks;
    }

    private static String link(String label, String uri) {
        return "[" + markdownText(label) + "](<" + uri + ">)";
    }

    /** 稿件字段是纯文本，导出时转义 Markdown 指令，导入时原样还原。 */
    private static String markdownText(String text) {
        return text.strip().replaceAll("\\R+", " ").replaceAll("([\\p{Punct}])", "\\\\$1");
    }

    private static String unescape(String text) {
        return ESCAPED.matcher(text).replaceAll("$1");
    }

    private static HeronBusinessException invalid(String message) {
        return new HeronBusinessException(400, "article_markdown_invalid", message);
    }
}
