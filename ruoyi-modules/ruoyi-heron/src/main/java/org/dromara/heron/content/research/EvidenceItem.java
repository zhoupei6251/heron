package org.dromara.heron.content.research;

/**
 * 一条可回看的证据定位：出处、定位符与可摘录内容。
 *
 * @param kind     证据类型：url / item / artifact / citation
 * @param locator  定位符：条目 ID、URL 或产物 ID
 * @param label    人可读标签，例如“正文链接”“知识引用”
 * @param body     证据摘录或引用文本；原文 HTML / 快照 JSON 留在研究包字段里回看
 * @param position 可选位置：正文选择器、段落号或章节标题
 */
public record EvidenceItem(String kind, String locator, String label, String body, String position) {

    public EvidenceItem {
        kind = kind == null ? "item" : kind.strip();
        locator = locator == null ? null : locator.strip();
        label = label == null ? null : label.strip();
        body = body == null ? null : body.strip();
        position = position == null ? null : position.strip();
    }
}
