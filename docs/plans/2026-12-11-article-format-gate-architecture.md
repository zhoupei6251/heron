# 文章线「格式—闸门」架构设计

> 2026-12-11 · 范围：今日头条文章线 `article-v3` 的格式档案与质量闸门。本文是设计提案，不授权实施。

## 结论

把冻结格式注入审稿提示词只是**接缝修补**，不是架构。目前格式、闸门策略、格式选择三条链路各自为政：

- **改稿侧**已按冻结格式写（plan / draft / repair 注入 `ArticleFormatProfile`）。
- **审稿侧**是单文件通用 rubric（`editorial-review.md`），编辑分权重（hook 18 / clarity 12 / specificity 18 / insight 16 / emotional 12 / readability 14 / platform 10）和通过线 78 硬编码在 `ArticleQualityGate`，所有格式共用。
- **格式选择**：接口支持 `formatProfile`，自动线未指定时经 `ArticleFormatSelector` 关键词规则选档（标题/角度命中「突发/数据/如何/为什么」等才落对应档），大多科普选题命中不了任何规则，实际落到 `standard` 按通用标准审。

要把「不同题材走不同风格闸门」做成架构，需要三个显式契约加一条显式选择路径。

## 目标架构

### 三层契约

1. **平台不变量（platform invariants）**：标题 18–30 字、首段 100–160 字、其余段 140–320 字、引文逐字、证据卡逐段对齐、3–4 个图位、发布闸。所有格式共用，任何格式不得放宽。
2. **格式档案（format profile）**：叙事、骨架白名单、段数与正文字数区间、编辑期望（各评分维度的锚点）。Run 创建时冻结。
3. **闸门策略（gate policy）**：该格式的编辑维度权重、通过线、`ai_smell` 上限。与档案同源、同版本、同 hash 冻结。

> 2 与 3 合并在一个档案资源里（同一 JSON 的 `editorial` 字段），避免两条版本轴。

### 数据化与冻结

- 档案与 rubric 资源化：`prompt/toutiao-article/article-formats.json`（单文件：每个档案的叙事/骨架/段数字数/闸门策略/选题选择规则）+ `prompt/toutiao-article/rubrics/<id>.md`，启动时加载并校验；`standard` 的 `editorial` 取当前硬编码值，保证行为不变。
- Run 创建时冻结 `formatContentHash` + `gatePolicyHash`，全部进入阶段缓存 `configHash`。改档案或阈值 = 新版本，旧缓存自然失效，不靠人工改号。
- 审稿提示词组装：`editorial-review-core.md`（事实/证据/配图/输出 schema，所有格式共用）+ `formats/<id>/editorial-rubric.md`（维度定义与锚点）。运行时按冻结格式拼接，拼接结果进提示词指纹。不再用单文件里的「若格式 X 则……」散文分支。

### 格式选择：显式、可审计、无静默默认

- 手动/接口：launch 传 `formatProfile`（已有）。
- 自动化：二选一，先做可控的那个——**topic category → format 映射表**（配置在 `maus.news.auto` 或格式档案资源里），plan 阶段校验并冻结；另可选「计划模型建议 + 白名单校验」。两者不可在没有映射时静默回退 `standard`，应失败并记账。
- 格式属于文章线自己的决策字段，不写进视频线共享字段。

### 闸门计算与观测

- `ArticleQualityGate.evaluate(..., format.limits(), format.gatePolicy())`：deterministic 平台硬检查不变；编辑分权重、通过线、`ai_smell` 上限从 policy 取。
- 闸门报告与 `production_task` 记账落 `formatId`、`gatePolicyHash`、各维度分，复盘时可按格式统计「哪档被哪道闸卡、通过率多少」。

## 验证

- 单测：同一稿件、不同格式 → 不同权重/阈值结论；拼接后的系统提示词随格式变化、指纹不同；格式选择缺失时失败而非回退。
- 回归：`standard` 行为与今日完全一致（默认档 editorial = 现值）。
- 实跑：`knowledge` 样本出包；历史 standard 样本不回归。

## 分期

| 阶段 | 内容 | 验收 |
| --- | --- | --- |
| M0 收敛契约 | `ArticleFormatProfile` 增 `GatePolicy`（默认档=现值）；审稿 prompt 拆 core+rubric；质量闸按 policy 计算；单测 | standard 回归通过；同稿异格式结论不同 |
| M1 数据化 | 档案与 rubric 资源化 JSON/MD；hash 进冻结与缓存；`ArticleFormatProfile.VERSION` 递增 | 改档案自动失效缓存；启动校验非法档案 |
| M2 自动选择与观测 | 自动线显式选格式（category 映射）；闸门账本按格式统计 | 无映射的 topic 明确失败；按格式出通过率报表 |

## 风险

- 每档的权重与通过线是编辑假设，没有传播数据支撑；先只调 `knowledge` / `deep-explainer`，`standard` 不动，用灰度与样本回归验证。
- 拆提示词会改变模型行为；用现有 SHADOW 对照与历史样本比对。
- 自动选格式是产品决策：映射表（科技/生活/通识 → 格式）需要运营拍板，不能由代码替定。
