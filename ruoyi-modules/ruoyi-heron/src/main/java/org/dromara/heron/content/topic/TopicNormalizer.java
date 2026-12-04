package org.dromara.heron.content.topic;

import cn.hutool.crypto.digest.DigestUtil;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 主题规范化：只做可复现的文本归一化，不调用模型，也不猜测热度。
 *
 * <p>同一标题、不同来源必须落到同一个 canonicalKey；标题里的标点、空白和
 * 全半角差异不能制造重复主题。
 */
public final class TopicNormalizer {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern HTML = Pattern.compile("<[^>]+>");
    private static final Pattern NOISE = Pattern.compile("[\\p{P}\\p{S}\\s]+");
    private static final Pattern LATIN = Pattern.compile("[a-z0-9][a-z0-9._-]{1,63}");

    private TopicNormalizer() {
    }

    public static String normalizeTitle(String title) {
        if (title == null) return "";
        String text = Normalizer.normalize(HTML.matcher(title).replaceAll(" "), Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT);
        return NOISE.matcher(text).replaceAll(" ").strip();
    }

    public static String canonicalKey(String title) {
        return DigestUtil.sha256Hex(normalizeTitle(title));
    }

    public static String angleHash(String angle) {
        return DigestUtil.sha256Hex(normalizeTitle(angle));
    }

    public static String entityKeys(String title) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode keys = root.putArray("keys");
        var matcher = LATIN.matcher(normalizeTitle(title));
        while (matcher.find()) keys.add(matcher.group());
        return root.toString();
    }

    /** 稳定输入快照：对象字段顺序固定，供 snapshotHash 复算。 */
    public static String canonicalJson(ObjectNode node) {
        return JSON.writeValueAsString(node);
    }
}
