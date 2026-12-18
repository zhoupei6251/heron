# creative-knowledge · 镜头创作知识底座与弹药库

> 2026-11-26 由模板产线拆除迁移（拆除清单 `docs/plans/done/2026-11-26-video-director-demolition.md` C 类）。
> 定位：**知识与参照资产，不是可直接渲染的模板**。导演系统（ADR
> `docs/architecture/heron-video-director-adr.md` §七）按阶段过滤注入 prompt；
> 镜头创作 Agent 从这里取参照，生成代码必须适配 VisualDesignProfile 令牌，不许自带皮肤。

## 目录角色

| 目录 | 角色 | 来源与许可 |
| --- | --- | --- |
| `behaviors/` | 已过闸的动效手法实现（chart/race/compare/globe/focus/headline/mood/fill + skeleton.js，配 mood.card.md、race.card.md 卡片）。旧 `data/templates/_gen/behaviors/` 原样迁入。生成代码可适配复用，须适配 `data/profiles/<id>/tokens.css` 令牌 | heron 自研（仓库自有） |
| `reference-cards/` | 参考配方母本：`hyperframes-registry/`（31 件官方组件，镜头组件弹药库，优先 `components/`）、`video-shotcraft/`（125 张镜头配方卡）、`huashu-art-motion/`（57 张风格配方 + 9 份解说语法）、`mg-styles-15/`（15 套 MG 风格完整源码 + 提示词 + cues.json 帧级 cue 表）、`vibe-knowledge/`（know.js 组件、qa.py 冻结/响度质检、fit_bgm.py 节拍表、facts/sources schema）、`papercraft/`（纸艺立体书风格：SKILL.md + 17 份 references + 6 个 JS 运行时 + 2D/3D 模板 + 参考脚本，剔除演示媒体）。旧 `data/reference-cards/` 整目录迁入 | Apache-2.0（hyperframes、video-shotcraft）与 MIT（huashu-art-motion、mg-styles-15、vibe-knowledge、papercraft），每目录随附 LICENSE，收录义务见其 `ATTRIBUTION.md`；hypit 为修改版 Apache-2.0 不收录，仅方法笔记 |
| `reference-cards/three-reference/` | 退出渲染链路的 Three.js 参考实现（`three.min.js`、`globe.js`）与 `NOTICE.md`：说明为何不参与出片、来源与回归条件。只作手法参照，构建与渲染都不引用 | MIT（three.js） |
| `styles/` | 风格归属与叙事词汇：`template-styles.json` 为旧 `data/templates/_shared/styles.json` 原样收录——五套风格的 name/label/role 与 narratives 归属（`DatasetStoryContract.NARRATIVES` 六项词汇的模板侧登记）。叙事词汇正演进并入 `NarrativeTreatment`/`Storyboard` 契约语义层，`sceneType` 退役 | heron 自研（仓库自有） |
| `kit/` | 镜头货架 HeronKit：`heron-kit.js` 单文件 ES5（≤ 25 KB），`CreativeScenes` 把它复制进每个候选镜头的 `vendor/` 外链加载，不经 Agent 转抄。内容哈希并入续跑缓存键。配套卡片在 `reference-cards/heron-kit/`，部署时随旧货架导入，保留 `heron-kit/` 开头的工具 ID。方案与契约见 `docs/plans/2026-12-01-shared-drawing-kit-design.md` | heron 自研（仓库自有），全部自写，参考仓库只借方法 |
| `recipes/` | 目录式可执行配方（五件套）：每张 `recipes/<id>/` 含 `recipe.json`（元数据与输入参数）、`index.html`（HeronKit 骨架）、`preview.png`（verify 自动抽帧）、可选 `assert.mjs`（本卡断言）、`NOTES.md`（适用与坑）。生产经 `ShotRenderTools` 以 `recipes/<id>` 工具 ID 列卡、读卡；不依赖数据库上架。改 kit 或加卡后必须跑 `node data/tools/benchmark/verify-recipes.mjs` 全绿 | heron 自研（仓库自有） |

## 导演读卡与部署

生产分镜、`list_reference_cards` 与 `read_reference_card` 共用一份任务内的数据库快照。表 `heron_reference_card` 里有旧货架 ID 的卡继续可用；新导入的 `raw` 卡不进快照，调和卡需设为 `adapted` 且有正文才会出现。下架和软删在后续任务生效。HeronKit 脚本仍走 `kit/` 文件目录。

新库或部署切换前，先用 Flyway 应用参考卡迁移，再从仓库根目录导入旧货架：

```powershell
python -I data/tools/import_reference_cards.py --legacy-root data/creative-knowledge/reference-cards
```

命令默认目标为本地 `heron_dev`。允许显式选择 `--database heron_prod` 供授权部署使用，默认不触碰生产。命令可重跑：只补缺失记录和旧卡 ID，保留卡片现有正文、调和状态。`--dry-run` 可核对 199 张切换基线，无需连接数据库。

## 使用约束

- `behaviors/` 与 `hyperframes-registry/` 进镜头创作时必须适配 Profile 令牌（`@import` tokens.css、本地 `@font-face`），禁止硬编码色值/字号/间距——HyperFrames 硬性契约见 `docs/plans/2026-11-26-video-director-contracts.md` §五。
- 爆款学习成功时，以 `trend-learn/<platform>/<作品 ID>` 往 `heron_reference_card` 登记一张 `raw` 草稿，重试不改已有卡。原片 OSS ID 和拆解产物键在草稿的 `source` 中，具体时间码仍以 `breakdown.json` 为准；原有 Markdown 和汇总继续输出。
- 待调和草稿人工确认后才可加入导演货架。发布表现反哺见 ADR §七。
