# 图文爆款链路：GitHub 项目调研与借鉴清单

- 调研日期：2026-12-04
- 目标：为 Heron 头条图文自动线补上“策划 → 初稿 → 事实/质量双审 → 定向修复 → 冻结包”的质量层
- 边界：只借鉴公开项目的流程、契约和检查项，不复制代码；不采用洗稿、AI 检测规避、无审核自动发布

## 一、结论

值得直接借鉴的是三类能力：

1. **分步生产 SOP**：先选题策划、再写稿、再审稿，而不是让模型一次生成全文。
2. **可执行的发布契约**：标题长度、段落数、段长、配图节奏、图注格式、来源引文，全部变成代码校验。
3. **写作与审稿分离**：事实核验、质量评分、AI 味检测、定向修复各自独立，避免“自己写、自己夸”。

不采纳的是：多平台一键群发、洗稿改写、绕过平台 AI 检测、无人审核直接发布。

## 二、项目清单

| 项目 | 调研时 stars | 许可证 | 可借鉴内容 | Heron 采纳情况 |
| --- | ---: | --- | --- | --- |
| [aiworkskills/wechat-article-skills](https://github.com/aiworkskills/wechat-article-skills) | 786 | Apache-2.0 | 分步人机协作、标题/结构预设、审稿报告（敏感词、错别字、AI 味）、封面与正文图、对标风格提炼 | 采纳“分步 + 审稿报告”结构；未接公众号排版 |
| [isjiamu/gzh-design-skill](https://github.com/isjiamu/gzh-design-skill) | 4525 | AGPL-3.0 | 公众号 HTML 排版、视觉层级、手机端阅读节奏 | 只借鉴排版思想，重写为头条竖屏预览页；不复制代码 |
| [jhwreal/wechat-article-pipeline-skill](https://github.com/jhwreal/wechat-article-pipeline-skill) | 25 | MIT | Markdown 单一源、先文后图、可编辑 HTML 工作台、平台预览切换、增量修改、质量检查 | 采纳“单一源 + 先文后图 + 质量检查”；未做工作台 |
| [aby-aby111/toutiao-article-creator](https://github.com/aby-aby111/toutiao-article-creator) | 10 | GPL-3.0 | 头条标题公式、手机端短段落、每 500–1000 字 4–5 图、互动结尾 | 采纳标题公式与配图节奏；只学规范，不抄代码 |
| [lonehsigle/wechat_hot_article_agent](https://github.com/lonehsigle/wechat_hot_article_agent) | 264 | MIT | 原创分析 → 风格提取 → 大纲 → 重写 → 润色 → 质量评分 → 去 AI 味 → 终稿的 8 步 SOP；多源热点、账号定位闭环 | 采纳 8 步中的“大纲、质量评分、去 AI 味、终稿”；保留 Heron 自己的取证与发布闸 |
| [veeicwgy/ip-publisher](https://github.com/veeicwgy/ip-publisher) | 29 | MIT | 知识库优先、审计闸、`audit_report.json` / `publish_package.json` 多平台发布包 | 采纳“审计报告 + 发布包”思想；落为 `quality-report.json` + ZIP |
| [iniwap/AIWriteX](https://github.com/iniwap/AIWriteX) | 2369 | Apache-2.0 | 热点聚合、标题/内容生成、配图、多平台发布 | 只取“流水线 + 多平台”思路；不接多平台群发 |
| [BigPengSays/bigpeng-hot-gzh](https://github.com/BigPengSays/bigpeng-hot-gzh) | 293 | MIT | 从 100+ 爆款总结 7 种标题/结构公式 | 采纳标题公式白名单，写入策划闸 |
| [yuyuanweb/ai-passage-creator](https://github.com/yuyuanweb/ai-passage-creator) | — | — | Java / Spring AI 多 agent：选题 → 标题 → 大纲 → 正文 → 配图 | 作为 Java 架构参照；Heron 保持单服务内分步编排 |
| [sour4bh/auto-seo](https://github.com/sour4bh/auto-seo) | — | MIT | SERP 分析、编辑简报、混合质量评分、多模型共识、自动编辑循环 | 采纳“编辑简报 + 混合评分 + 编辑循环” |
| [skyf0xx/hedgehog-core-copywriting-prose-engineering](https://github.com/skyf0xx/hedgehog-core-copywriting-prose-engineering) | 23 | MIT | 写作与审稿分离、AI Slop 检测、质量闸 | 采纳“写作/审稿分离 + AI 味硬闸” |
| [chloehan-ai/viral-hook-title-generator](https://github.com/chloehan-ai/viral-hook-title-generator) | 50 | — | 50 种钩子/标题技巧 | 只作为标题公式来源；未逐条落地 |
| [ZJU-REAL/Easel](https://github.com/ZJU-REAL/Easel) | 报道口径近 2000（2026-09） | Apache-2.0 | 账号画像（定位、风格、受众、红线、长期记忆）作为所有技能的前缀；发现→策划→创作→发布→归因五层闭环，归因结论回写画像 | 采纳“栏目画像作为策划与写稿共同前缀”（`account-profile.md`）；归因回写等真实发布后再接 |
| [imraywang/wewrite](https://github.com/imraywang/wewrite) | — | MIT | 7 套写作骨架；文章任务书先定读者、问题、交付、核心判断、反方和边界；五项编辑判断不过就改稿复审 | 采纳“结构骨架 + 反方/边界（`counter`）”；未接微信发布与 SEO |

> stars 为 2026-12-04 调研时的近似值，会随项目变化；许可证以各仓库当前 LICENSE 为准。另有 X article toolkit 的做法（标题 10 候选按手法评分并标记失败模式、开头按信息流卡片截断方式预览）来自公开文章而非仓库，本轮只借鉴思路：标题候选保留 6 条并要求公式各异，正文首段按头条首屏约 4 行控制。

## 三、落进 Heron 的具体设计

### 1. 五段式生产

`ArticleAutoContent` 从“两次模型调用”改为五段：

1. `plan.md`：选题策划，输出读者、承诺、角度、钩子事实、利害、提纲、6 条标题候选、3–4 个配图意图。
2. `writing-style.md` + `draft-contract.md`：按简报写初稿，4–6 段、850–1200 字目标、3–4 个 `image_query`。
3. `editorial-review.md`：事实核验（逐段原文引文、数字依据）+ 8 维质量评分 + 发布阻断项/润色建议。
4. `article-repair.md`：只改问题清单，不新增事实；最多 2 轮。
5. `ArticleQualityGate`：确定性结构分 + 编辑分 + AI 味硬闸，综合 ≥75 才放行。

### 2. 两类闸门

- **事实闸**：标题、每段正文都必须有原文引文；数字/日期必须能在引文或标题引文中找到；引文允许“多句各自逐字有据”，不允许改写。
- **质量闸**：标题 18–30 字、4–6 段、正文 800–1500 字、每段 80–240 字、首段 ≤140 字、3–4 张正文图、首图 ≤第 3 段、最大间隔 ≤2；AI 味 >4 直接拒绝。

### 3. 发布包

`ArticleBundleService` 产出：

- `article.md`：Markdown 单一源
- `article.html`：手机竖屏预览页（内联 CSS、封面、标题、AI 声明、来源、质量徽章、图注）
- `assets.json`：图片与图注
- `quality-report.json`：`heron-article-quality/1`，含 brief、review、scores、dimensions、checks、must_fix、repair_hints、source_url

`ArticleSandboxPublisher` 校验三件套必选、质量报告可选，ZIP 条目上限 11；沙箱通过只记 `sandbox_completed`，不等于真实发布。

## 四、明确不采纳

- 洗稿、同义改写、绕过原创检测。
- 绕过平台 AI 内容检测或伪装人工。
- 无审核自动发布到头条。
- 用“网友评论/专家观点”补足原文没有的细节。
- 多平台一键群发；Heron 当前只保留头条单出口。

## 五、参考用法

- 改提示词：`ruoyi-modules/ruoyi-heron/src/main/resources/prompt/toutiao-article/`
- 改结构/质量闸：`ArticleAutoContent.java`、`ArticleQualityGate.java`
- 改发布包：`ArticleBundleService.java`、`ArticleSandboxPublisher.java`
- 真实预演：`ArticleLivePreviewTest`，需 `-Dheron.article.live=true`
