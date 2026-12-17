# 弹药桶（风格卡 / 参考卡 / 配方卡）目录约定

静态弹药放这里，不放数据库，也不放 `prompt/`（那里只放 LLM 提示词）。第一级按消费产线分目录：

| 目录 | 归属 | 扫描方式 |
| --- | --- | --- |
| `video/reference-cards/` | Vibe 知识视频线（`video`） | `ReferenceCardService` 扫描 `classpath*:ammo/video/reference-cards/**/*.md` |
| `article/illustration/styles/<id>/` | 热点图文线（`article`） | `StyleCardRegistry` 扫描 `classpath*:ammo/article/illustration/styles/*/card.json`，同目录 `style.md` |
| `article/reference-cards/` | 图文线参考卡预留路径，目前不存在，有卡时再建 | 暂未接入服务 |

`article/illustration/styles/<id>/` 约定：`card.json` 的 `id` 必须等于目录名，`style.md` 提供 `styleDna` 说明；目录 id 用小写 kebab-case（如 `plain-sketch`）。

`video/reference-cards/` 约定：

- 一张卡一个 Markdown，`id` 即相对 `video/reference-cards/` 的路径去掉 `.md`，例如 `heron-kit/stage.md` 的 id 是 `heron-kit/stage`。只认 2–3 段路径，每段 1–80 字，允许字母数字、下划线、中文和短横线（兼容存量卡）。
- 新卡命名：`<来源或能力>/<子类>/<slug>.md`，每段小写 kebab-case（`[a-z0-9]+(-[a-z0-9]+)*`），不加编号前缀、下划线或中文；存量卡（如 `01_cave.md`、`t1_3b1b.md`）保留原 id，不改名。
- 卡片头部 frontmatter 沿用现有字段：`name` 或 `title`、`一句话`、`适用`、`时长`、`能量`、`portability` 等；`portability: reference-only` 的卡读回时会剥掉可抄代码块。
- 未上架草稿归档在仓库数据目录 `data/creative-knowledge/reference-cards/_drafts/`，不随资源打包、不进入货架；要上架就按货架 id 路径移入本目录。
- 第三方来源保留 `source_repo` / `source_path` / `source_revision` / `source_url` 与 LICENSE 归属；风格卡样式约定、样张和可执行脚本仍按原存放位置（如 `data/creative-knowledge/`），不重复放进这里。
- 旧 `heron_reference_card` 表与工作台已删除；原货架 199 张卡以 `data/creative-knowledge/reference-cards` 源文件为准迁入，其中迁移测试卡 `_转场_迁移测试.md` 已移除，现存 198 张。
