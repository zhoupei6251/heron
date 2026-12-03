# 头条图文成稿契约（模型输出）

只输出**一个 JSON 对象**，无 Markdown 包裹、无注释。

## 字段

```json
{
  "title": "1–30 字",
  "category": "technology|life|knowledge|reject",
  "paragraphs": [
    {
      "text": "纯文本段落，无 HTML/Markdown",
      "image_query": "可选，英文 1–5 词"
    }
  ]
}
```

## 约束

- `paragraphs` 长度 **4–6**。
- 有 `image_query` 的段落 **3–3**（恰好 3 段需要配图意图；其余段落不得出现 `image_query`）。
- 除 `title`、`category`、`paragraphs`、`text`、`image_query` 外不得有其他字段。
- `image_query` 匹配 `[a-z0-9][a-z0-9 -]{2,79}`。
