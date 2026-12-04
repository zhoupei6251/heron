# 输出契约

只输出一个 JSON 对象，不要 Markdown 代码块，不要解释，不要额外字段。

{
  "title": "18-30 字",
  "category": "technology|life|knowledge",
  "title_formula": "数字清单|反转结论|对比站队|疑问悬念|情绪共鸣|实用指南",
  "hook_type": "fact|contrast|question|scene",
  "paragraphs": [
    {"text": "80-240 字，目标 90-180 字", "image_query": "可选，2-5 个英文视觉词"}
  ]
}

约束：

- `paragraphs` 必须 4-6 段，按编辑简报的 `skeleton` 推进；首段不超过 120 字；正文合计 850-1200 字，不要贴着 800 字下限写。
- 每段只承载一组事实：一段最多两个数字，数字放在句子前半段；一段里的每个数字都必须能被该段的一条引文覆盖。
- 至少一段回应编辑简报的 `counter`，说清这件事不意味着什么、读者最容易误读成什么；只能用 `body` 能支持的事实。
- 最后一段的最后一句必须是编辑简报的 `ending_question` 原句，前面先给一句读者现在就能做的提醒或判断。
- 全文至少一处用“你”或“您”写到读者自己的处境，用条件句，不替读者的经历下断言。
- 带 `image_query` 的段落必须 3-4 个；其余段落不得出现 `image_query`。
- `image_query` 只能是 2-5 个英文单词，使用具体、可拍摄的名词；不要抽象概念、品牌 Logo、真人特写、图内文字。
- `title_formula` 必须与实际使用的标题公式一致。
- `title` 必须从编辑简报的 `title_candidates` 中选择，或做不超过 4 个字的微调；不能换成一个原文没有支持的新结论。
- 标题、正文、配图意图之间必须互相对应；不要在正文里重复标题原句。
- 不要在 JSON 里写 `cover_asset_id`、`image`、`asset_id`、`caption`，这些字段由系统在审核后生成。
