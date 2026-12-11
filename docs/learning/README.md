# 学习目录

这里收录对 Heron 有直接借鉴价值的外部工程资料。只记录可迁移的结构、判断方法和验证方式，不复制原文，也不把外部项目的业务规则带进 Heron。

## Agent 与提示词工程

- [Agent Skills 与提示词工程仓库索引](agent-skills/README.md)：9 个公开仓库的原文入口、迁移取舍、生产示例与评测方式。
- [Heron 提示词工程指南](../prompt-engineering/prompt-engineering-guide.md)：本项目自己的 Markdown 规范、示例规范、工作流与回归要求。

## 使用方式

1. 先读仓库笔记里的“值得学 / 不要照搬 / 落到 Heron”。
2. 改提示词前，对照 `prompt-engineering-guide.md` 的 Markdown、示例与检查点规范。
3. 改完先跑 `PromptGoldenContractTest` 和相关定向测试，再跑全量测试。
4. 外部仓库的许可各不相同；引用原文、脚本或素材前先看对应 LICENSE，默认只借结构，不复制内容。
