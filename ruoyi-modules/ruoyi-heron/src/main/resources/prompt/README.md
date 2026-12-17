# Prompt 资源约定

本目录只放 LLM 提示词模板（system 与 user 模板），不放弹药桶卡、样张或脚本。弹药桶见 `ammo/README.md`。

## 目录分层

- `shared/`：两条业务线共用的上游能力，目前为 `shared/research/`（`researcher.md`、`verifier.md`、`data-summary-l1.md`）。
- `article/`：热点图文线（`article`）专用：`plan.md`、`writing-style.md`、`draft-contract.md` 等，`rubrics/` 按文章格式 id 一份，另含 `article-formats.json`、`topic-strategies.json`。
- `video/`：Vibe 知识视频线（`video`）专用，按能力与阶段分目录。

`video/` 下目录：

| 目录 | 作用 |
| --- | --- |
| `contracts/` | 跨阶段共用标准：`shot-acceptance.md`（分镜、镜头导演与审片）、`script-contract.md`（资讯与知识包稿件） |
| `creative/` | 创意叙事、视觉、分镜、场景与旁白 |
| `treatment/`、`shot-director/` | 制作单与单镜 HTML 导演 |
| `editorial/`、`review/` | 每日总编辑、故事改写、审稿与修复诊断 |
| `data-board/`、`news-explainer/`、`knowledge-explainer/`、`trend-learn/` | 各证据来源的选题、写稿与学习 |
| `strategy/`、`publish-curator/` | 策略假设与发布库存策展 |

## 命名规则

- 目录名与文件名一律小写 kebab-case（`[a-z0-9]+(-[a-z0-9]+)*`），文件名不加下划线或中文。
- 阶段专属提示词放对应能力目录；被同线多个阶段共用时放 `video/contracts/`；被两条线共用时放 `shared/`。
- Java 通过 `resource("/prompt/...")` 加载；路径缺失会启动或调用失败，不静默降级。
- 模板变量用 `{{snake_case}}`，由 Java 注入，不要让 Markdown 经过 `String.format`。
- 新增提示词同步 `PromptGoldenContractTest` 与 `docs/prompt-engineering/prompt-inventory.md`。

## 格式

Markdown 文件以 `#` 标题开头，标题前后保留空行，行尾不留空白，不用制表符，文件以换行结尾；`PromptGoldenContractTest` 会检查本目录全部 `.md`。
