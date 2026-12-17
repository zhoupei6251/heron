# 弹药桶（风格卡 / 参考卡 / 配方卡）目录约定

静态弹药放这里，不放数据库。按消费它的产线分目录，第一层目录名就是线：

| 目录 | 归属 | 格式 |
| --- | --- | --- |
| `article/` | 热点图文线（`article`） | 图文专用卡；插画风格卡继续用 `prompt/illustration/styles/<id>/card.json` + `style.md`（`StyleCardRegistry` 自动扫描） |
| `video/` | Vibe 知识视频线（`video`） | 一张卡一个 Markdown：`<id>.md`，`id` 即相对 `video/` 的路径去掉 `.md`，例如 `video/heron-kit/stage.md` 的 id 是 `heron-kit/stage` |

`video/` 约定：

- 导演货架由 `ReferenceCardService` 扫描 `prompt/reference-cards/video/**/*.md` 装载；只认二级以上路径，id 每段 1–80 字、只含字母数字、下划线、中文和短横线，最多三级。
- 卡片头部 frontmatter 沿用现有字段：`name` 或 `title`、`一句话`、`适用`、`时长`、`能量`、`portability` 等；`portability: reference-only` 的卡读回时会剥掉可抄代码块。
- `video/_drafts/` 是未上架草稿归档目录（2026-12-17 从 `heron_reference_card` 迁入的 760 条 raw 草稿），**不进入货架**；要上架就按货架 id 路径移到 `video/` 下。
- 第三方来源保留 `source_repo` / `source_path` / `source_revision` / `source_url` 与 LICENSE 归属；风格卡样式约定、样张和可执行脚本仍按原存放位置（如 `data/creative-knowledge/`），不重复放进这里。
- 旧 `heron_reference_card` 表与工作台已删除；原货架 199 张卡的内容以 `data/creative-knowledge/reference-cards` 源文件为准迁入 `video/`。
