# GitHub 参考项目借鉴与落地（Heron 双业务线）

> 状态：2026-12-16 按 `docs/reference/root/gpt_9.md` 专项任务核实并落档。  
> 口径：先核对 Heron 当前 `dev` 源码，再读上游真实源码；只借「保产出 / 内容质量」真正需要的能力，不整体引入上游 Agent 运行时、渲染栈或付费生成平台。  
> 相关文档：[双线目标架构](2026-12-11-two-line-architecture.md)、[图文线改造计划](../plans/2026-12-14-article-line-reader-value-plan.md)、[开源项目初核报告](../plans/2026-12-16-open-source-borrowing-report.md)、[Vibe 交付与上游源码对照](vibe-reference-evidence.md)。

## 1. 核实方法与仓库元数据

- 核实时间：2026-12-16（UTC+8 晚间）。元数据来自已登录的 `gh api repos/<owner>/<repo>` 与默认分支最新提交；源码能力结论来自下文各节列出的真实源码文件，不只读 README。
- 星数、最近推送会变化，只作当时快照。仓库都未归档（`archived=false`）。
- 未执行任何上游脚本、未安装上游依赖、未复制上游图片/音乐/示例视频/提示词全文；不接触生产环境。

| 项目 | 默认分支 | 固定提交 | License | 最近推送 | Stars | 结论 |
| --- | --- | --- | --- | --- | ---: | --- |
| [alchaincyf/huashu-design](https://github.com/alchaincyf/huashu-design) | master | `43dc901889c24750a5661fd8defdd98695c57155` | MIT | 2026-12-10 | 32,382 | 设计方法参考，不引入工作流和资产 |
| [antvis/Infographic](https://github.com/antvis/Infographic) | main | `5e456896e2c9731c5f031a9a6b50c36eb856f585` | MIT | 2026-12-02 | 7,256 | 信息图候选渲染器，P6 进入条件未满足，暂缓 |
| [JimLiu/baoyu-skills](https://github.com/JimLiu/baoyu-skills) | main | `bf1ff076e25f8da4a339eb1c8cf03361fea5ea4c` | MIT | 2026-11-20 | 28,456 | 配图规划/提示词落盘方法已被吸收 |
| [WordPress/openverse](https://github.com/WordPress/openverse) | main | `3bfeb014b8f86294226c2b51b673919ad463aa82` | MIT | 2026-12-15 | 1,204 | 已作为图源客户端接入 |
| Wikimedia Commons（服务） | — | MediaWiki live API | 每个文件自带 CC/PD | API 在线 | — | 已直连，按文件回查许可 |
| [alchaincyf/huashu-art-motion](https://github.com/alchaincyf/huashu-art-motion) | main | `ca7faa69ef7fd4e811a097ed4363d04810767157` | MIT | 2026-12-11 | 8,783 | 风格卡已收录；诊断/阈值按需参考 |
| [andyhuo520/vibe-knowledge](https://github.com/andyhuo520/vibe-knowledge) | main | `c3a13a85f7cc560e5d396f063baecea4b2748e1e` | MIT | 2026-10-28 | 1,200 | 学习笔记与卡层已收录；不引入配音/付费档 |
| [HKUDS/ViMax](https://github.com/HKUDS/ViMax) | main | `06cb0daff886cff13f94d80db3e0ca45b5dd8410` | MIT | 2026-12-16 | 13,455 | 只借「当前计划优先」等设计，不引入 Python 运行时 |
| [heygen-com/hyperframes](https://github.com/heygen-com/hyperframes) | main | `b8a50264a1fcef0b08e4d3a7ada1562fc64915b1` | Apache-2.0 | 2026-12-16 | 107,699 | 已是唯一渲染器；保持本地确定性用法 |
| [JuneYaooo/rea-video](https://github.com/JuneYaooo/rea-video) | main | `172c32da3a325fd6b3d21f579c20cab6e6bb007e` | Apache-2.0 | 2026-12-16 | 19,501 | 参考分析/审片优先级设计借鉴，未引运行时 |
| [xikhar/papercraft](https://github.com/xikhar/papercraft) | main | `0419b9c66057f4aa0a2a6e32846393755433b123` | MIT | 2026-12-15 | 4,844 | 纸艺风格母本已收录；1 条 2D 配方落地，3D 与运行时未接入 |

> 单独核实 Wikimedia Commons：不是 Git 仓库，`commons.wikimedia.org/w/api.php` 当天可用；MediaWiki 软件仓库（`wikimedia/mediawiki`）与 Heron 无关，不采用。Openverse 旧 `openverse-api` 仓库已迁入 monorepo，本报告只按 monorepo 核对。

## 2. 图文线（P0）

### 2.1 Openverse + Wikimedia Commons：许可与来源追踪

- **上游结构**：`WordPress/openverse` 是 monorepo，公开检索入口是 `https://api.openverse.org/v1/`；源码在 `api/`（Django REST API）、`frontend/`、catalog/ingestion 等目录；Heron 只需要公开 API 客户端。Commons 是 MediaWiki 服务，每个文件许可独立，必须回原文件页复核。[Openverse API 入口](https://github.com/WordPress/openverse/tree/3bfeb014b8f86294226c2b51b673919ad463aa82/api)
- **Heron 现有落点**：[ImageSourceProvider](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/image/ImageSourceProvider.java) 插件接口，[OpenverseSource](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/image/OpenverseSource.java) 只收 Wikimedia 子集并回查 Commons 原页，[CommonsSource](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/image/CommonsSource.java) 直连 MediaWiki API，[ArticleBundleService](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/pipeline/ArticleBundleService.java) 把 `license/license_url/creator/source_page_url/permission_evidence/sha256/dhash/commercial_allowed/rights_status` 冻结进 `assets.json` 与发布包；授权状态未知一律 `UNKNOWN`，发布准入拒绝。图文编辑台 [ArticlePreview.vue](../../../heron-ui/src/views/heron/article/studio/ArticlePreview.vue) + [ArticleFigure.vue](../../../heron-ui/src/views/heron/article/studio/ArticleFigure.vue) 只展示当前版本冻结图，并保留署名与许可链接。
- **本轮修改/已验证事实**：
  - 图源审核→组包不再重复下载；`VerifiedImage.verificationSha256()` 把来源页、许可、作者与原图字节摘要绑定，经阶段产物传给组包复核（[ArticleImageSources](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/image/ArticleImageSources.java)、[ArticleVisuals](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/pipeline/ArticleVisuals.java)、[ArticleStageNodes](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/pipeline/ArticleStageNodes.java)），缓存失效时重新核验，许可或字节变了返回 `article_image_changed`。
  - 组包前再次核对稿件的 `cover_rights_status` / 段落 `rights_status` 与回查许可一致，缺 `sourcePage/licenseUrl/evidence` 直接 `article_image_rights`。对应回归 [ArticleImageHandoffRegressionTest](../../ruoyi-modules/ruoyi-heron/src/test/java/org/dromara/heron/article/pipeline/ArticleImageHandoffRegressionTest.java)。
- **取舍**：不自建 catalog/索引；不把整库 Openverse 拉进 Java；Openverse 作为补充源，知识类优先 Commons 直连；新增图源只实现插件并注册，不改主流程。
- **成本/风险**：无新依赖；Openverse 匿名限额与 Pixabay 风控是外部风险，已有回退链和错误归因。上游代码 MIT；图片许可继续逐图回查，不能按站点放行。

### 2.2 JimLiu/baoyu-skills：先定配图用途，再生成，保留可复现提示词

- **上游真实源码**：
  - [baoyu-article-illustrator/SKILL.md](https://github.com/JimLiu/baoyu-skills/blob/bf1ff076e25f8da4a339eb1c8cf03361fea5ea4c/skills/baoyu-article-illustrator/SKILL.md)：v1.117.4，三维 `Type × Style × Palette`；生成前必须把完整提示词写入 `prompts/NN-{type}-[slug].md`，它是复现记录；批量失败只重试失败项一次，不重做已成功项；不接受用代码/SVG 冒充栅格图。
  - [references/workflow.md](https://github.com/JimLiu/baoyu-skills/blob/bf1ff076e25f8da4a339eb1c8cf03361fea5ea4c/skills/baoyu-article-illustrator/references/workflow.md)：先分析文章结构、确定配图位置与用途，再读 `EXTEND.md` 偏好（项目/用户/XDG 多级配置），提示词落盘后批量出图。
  - `baoyu-cover-image` 用 Type/Palette/Rendering/Text/Mood 五维决策封面；`baoyu-infographic` 管布局与风格（见报告初核）。
- **Heron 落点与吸收情况**：
  - 「先定用途」已由 [ArticlePlanner](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/pipeline/ArticlePlanner.java) 的冻结 `image_intents` 承担（`image_role` = scene/history/science/concept、`query`、`caption_hint`、`illustration_brief`），[ArticleDrafter](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/pipeline/ArticleDrafter.java) 只逐字沿用冻结意图，写稿不能临时改图源。
  - 「提示词可复现」已由 [IllustrationSource](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/image/IllustrationSource.java) 落盘到 `IllustrationProvenance.prompt`（含 model/vendor/styleCard/seed），随 `assets.json` 的 `generated` 节点与成稿产物进冻结包（见 [IllustrationProvenance](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/kernel/illustration/IllustrationProvenance.java)、[ArticleBundleService](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/pipeline/ArticleBundleService.java)）；与上游「生成前先落盘」相比 Heron 是成功后随产物冻结，但模型/风格/seed 同源可重建。
  - 「失败只重试失败项」：每个 concept 段独立生成候选、单段失败只降级该段检索链（[ArticleVisuals](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/pipeline/ArticleVisuals.java) `tryGeneratedOffer` + [IllustrationSource](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/image/IllustrationSource.java) 候选独立 seed 并发与预算）；一段图缺候选不会触发其他段重生成。
  - 封面与正文图分开决策：正文配图走段落意图，封面由 `cover_asset_id` 单独占槽（[ArticleVisuals](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/pipeline/ArticleVisuals.java) `reserveCoverAssetId`），保证封面与正文首图不共用图源。
- **不采用**：不安装 skill、不接入它的多厂商生图后端（Heron 自有 [IllustrationSource](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/image/IllustrationSource.java) 模型注册表与 [StyleCardRegistry](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/kernel/illustration/style/StyleCardRegistry.java)）；不照搬「禁止代码渲染」——Heron 仍允许系统画布叠加中文标注；不借它的发布类 skill（会绕过 Heron 发布闸）。
- **成本/风险**：无新依赖、无新模型调用；MIT 仅借方法，不复制其提示词全文/示例图。

### 2.3 alchaincyf/huashu-design：候选方向与只量事实的视觉体检

- **上游真实源码**：[SKILL.md](https://github.com/alchaincyf/huashu-design/blob/43dc901889c24750a5661fd8defdd98695c57155/SKILL.md) 描述「三套逻辑各出两个候选、六张方向卡选三张」、`appearance ledger`（外观账本避免项目反复同款）、`design_lint.py check` 只量事实（图裂、字小、对比度、控制台错误，不打风格分）、`ledger add` 记账；[scripts/design_lint.py](https://github.com/alchaincyf/huashu-design/blob/43dc901889c24750a5661fd8defdd98695c57155/scripts/design_lint.py) 与 `ref_card.py`、`polish.py` 均在 `scripts/`（源码确认）。
- **Heron 映射**：Heron 图文视觉的确定性底线已在 [IllustrationGate](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/kernel/illustration/gate/IllustrationGate.java)（白底率/空白/QA）、`ImageInspector` 与 [ArticleAuditor](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/pipeline/ArticleAuditor.java) 的视觉维度；`ArticlePreview` 的图裂兜底、alt 文本与署名展示属同思路。**本轮不引入** huashu-design 的 HTML 产物、React/Vue 工作流或 92 风格样张库（与 Vue 后台、现有插画风格卡体系不符）。
- **优先级/模式**：P2 design-borrow；待有「多设计方向候选」的明确需求时再单独立项，不改动当前质量闸。
- **License**：MIT；其 `assets/style-specimens/` 样张可能需单独核对资产许可，不复制。

### 2.4 AntV Infographic：信息图候选渲染器（暂缓，P6 条件未满足）

- **上游真实源码**：[README.md](https://github.com/antvis/Infographic/blob/5e456896e2c9731c5f031a9a6b50c36eb856f585/README.md) 的声明式语法（`infographic list-row-simple-horizontal-arrow` 等语法和数据块 → `new Infographic(...).render(syntax)`，默认 SVG、可流式容错渲染、约 200 模板/主题、内置编辑器）；[infographic-syntax.md](https://github.com/antvis/Infographic/blob/5e456896e2c9731c5f031a9a6b50c36eb856f585/site/src/content/learn/infographic-syntax.md) 给出语法与数据块；`src/` 为 TS/React 组件与设计；`skills/infographic-syntax-creator/` 是 agent 语法 skill。
- **Heron 落点/为什么暂缓**：改造计划 P6 的进入条件是 P0 人工评审证明数据类/知识类低分主要因「看不懂、没有图」；目前基线尚未产出数据（见 [reader-value plan](../plans/2026-12-14-article-line-reader-value-plan.md)）。因此不新增 npm 依赖、不接受第二渲染栈；一旦条件成立，候选做法是：Java 只生成由 `ArticleClaim` 驱动的严格数据（每个数字挂 claim id）→ Node 渲染 SVG → OSS/产物入 [ArticleBundleService](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/pipeline/ArticleBundleService.java) 的配图通道；信息图校验层必须自带 claim 引用，因为上游语法本身不携带证据。渲染能力放共用域，不能 `article` 直接依赖 `video`。
- **不采用**：不把 AntV editor/agent skill 引入生产；不为了「有信息图」提前加依赖。
- **成本/风险**：若引入，新增 Node 依赖与升级维护、SVG→PNG 与字体/标点渲染需复核；MIT 许可代码可直接依赖，模板/图标资产需核对来源。

## 3. Vibe 视频线（P1/P2）

### 3.1 heygen-com/hyperframes：保持唯一渲染器

- **上游真实源码**：[cli/check.ts](https://github.com/heygen-com/hyperframes/blob/b8a50264a1fcef0b08e4d3a7ada1562fc64915b1/packages/cli/src/commands/check.ts#L343-L387) 支持 `check --json` 输出 agent-readable envelope、失败退出码与 failure codes；[cli/render.ts](https://github.com/heygen-com/hyperframes/blob/b8a50264a1fcef0b08e4d3a7ada1562fc64915b1/packages/cli/src/commands/render.ts#L338-L345) 的 `--no-best-effort` 让缺失/未就绪媒体直接失败；渲染严格度在 1276 行附近。核心链路是无头 Chrome 逐帧截取 + FFmpeg 编码，同输入同输出。
- **Heron 落点**：`data/tools/package.json` 固定 `hyperframes@^0.10.4`；[VideoRenderStage](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoRenderStage.java#L54-L58) 的 `render` 传 `--fps 30 --quality looks --workers 1 --no-best-effort --quiet`，`check` 传 `check <composition> --json`（[L288](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoRenderStage.java)）；[ShotRenderTools](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/director/ShotRenderTools.java) 验证 `runtime=hyperframes` 元数据。
- **决定**：已落地，P0 保持不动。不把渲染升级到 0.10.46（40 多个小版本未做回归）；不引入 Studio/云渲染/HeyGen 账号；依赖保持本地、离线可复现。Apache-2.0 保留 NOTICE。
- **成本/风险**：无新增；升级需单独回归视觉夹具；上游 CLI 参数行为变化是维护风险。

### 3.2 alchaincyf/huashu-art-motion：风格卡已收录，诊断只取方法

- **上游真实源码**：`scripts/film_gate.py`（成片门禁；[L499-L518](https://github.com/alchaincyf/huashu-art-motion/blob/ca7faa69ef7fd4e811a097ed4363d04810767157/scripts/film_gate.py#L499-L518)）、`scripts/clip_lint.py`、`scripts/qa.py`（[L180-L204](https://github.com/alchaincyf/huashu-art-motion/blob/ca7faa69ef7fd4e811a097ed4363d04810767157/scripts/qa.py#L180-L204) 在切换/淡化附近排除干扰后按梯度聚合空画面时段）、`scripts/engine/` 与风格配方卡；仓库为 MIT、活跃。
- **Heron 落点**：
  - 57 份风格卡 + 9 份语法已作为母本收在 `data/creative-knowledge/reference-cards/huashu-art-motion/`，不整段搬引擎。
  - 成片信号：`VideoRenderStage.videoSignalGate` 输出 `freezeSpans`（带 `startSec/endSec/shotIds`）；[VideoProductionChecks](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoProductionChecks.java) 只接受契约内字段并按时间窗/合法镜头 ID 校验（旧版计数兼容），非法形状一律 `news_checks_invalid`；[VideoDeliveryChecksRegressionTest](../../ruoyi-modules/ruoyi-heron/src/test/java/org/dromara/heron/video/pipeline/VideoDeliveryChecksRegressionTest.java) 覆盖跨镜冻结、空列表、旧计数、音轨与封面。
  - 镜头级审片证据与失败关闭：[CreativeSceneReview](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/CreativeSceneReview.java) 按 scope 收窄、解析失败转失败关闭、单镜/整片分离；[QualityCriteria](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/quality/QualityCriteria.java) 保留静止段判据。
- **决定**：P1 已部分落地；不引入 OpenCV 或第二套动画引擎，不把上游颜色阈值当硬闸（本机未复现误报样本）；后续若真跑误报，再按持续时间聚合改 `QualityCriteria`。
- **成本/风险**：无新增依赖；MIT，卡片/资产保留上游 LICENSE 与目录说明。

### 3.3 andyhuo520/vibe-knowledge：证据、QA 联系表与逐句复核

- **上游真实源码**：[skills/vibe-knowledge/SKILL.md](https://github.com/andyhuo520/vibe-knowledge/blob/c3a13a85f7cc560e5d396f063baecea4b2748e1e/skills/vibe-knowledge/SKILL.md)（流程：没出处不上屏、facts.md、三个确认点、质检三确认）；
  [tools/qa.py](https://github.com/andyhuo520/vibe-knowledge/blob/c3a13a85f7cc560e5d396f063baecea4b2748e1e/skills/vibe-knowledge/tools/qa.py#L1-L45) 做接触表（带时间码）、OCR 回读对照事实、`freezedetect` 静止段与响度；`tools/ocr.swift` 是 Swift OCR 工具；`NOTICE.md` 明确排除演示视频、音乐、音色资产。
- **Heron 落点**：学习笔记与参考卡已收录在 `data/creative-knowledge/reference-cards/vibe-knowledge/`（钉 `c3a13a8`）；[VideoProductionPipeline](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoProductionPipeline.java) / `CreativeSceneReview` 的证据引文与逐镜审片、[VideoRenderStage](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoRenderStage.java) 的 ffmpeg 画面信号、音频响度门与 [VideoAudioStage](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoAudioStage.java) 的响度目标（−16±1 LUFS）承担同目的检查；Heron 不引入 MiMo 音色克隆、Renoise 付费档与增强生图。
- **吸收判定**：已借「facts/证据清单 + 接触表 + 静止/响度质检 + 证据引文逐句」设计；**未引** OCR 回读工具链（Swift/OCR 跨平台维护成本高于现有视觉审片与 FFmpeg 检查）；候选在 P2 后按成片人工抽样是否缺 OCR 再评估。
- **成本/风险**：无新增；MIT 但素材例外必须遵守（其样例视频、音乐、音色等资产不可复用，沿用现有基线）。

### 3.4 HKUDS/ViMax：导演/执行边界与「当前计划优先」

- **上游真实源码**：[`pipelines/script2video_pipeline.py`](https://github.com/HKUDS/ViMax/blob/06cb0daff886cff13f94d80db3e0ca45b5dd8410/pipelines/script2video_pipeline.py) 中 `_collect_priority_shot_idxs` 与 `camera_tree` 生成/重试（L56-L58、L165-L187、L284-L314）用 `asyncio.gather` 并行镜头；`agents/` 划分编剧/分镜/角色/关键帧；`agent_runtime/` 是 Python agent 运行时。
- **Heron 落点**：Java 执行内核/Run DAG 与 [VibeStageOrchestrator](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VibeStageOrchestrator.java) 已承担编排、持久化、断点恢复；[VibeFinalStages](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VibeFinalStages.java) + [VideoDeliveryOrchestrator](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoDeliveryOrchestrator.java) 的封面文案读取 `coverBrief(plan)`（**本轮修复**：cover 生成原本早于 creative.json 产出，重试会拿空文案/旧报告；现在最终阶段与普通交付都直接读本轮冻结 `plan`，类似 ViMax「恢复缓存前校验当前分镜/计划优先」）。
- **借鉴方式**：design-borrow；不引进 ViMax Python agents、Web UI 或付费视频模型；未来如跨镜头母题状态可视作数据落现有 `CreativeDirector.Plan`/镜头 DAG，不启动新服务。
- **成本/风险**：无新增；MIT；其 Python 运行时与角色长片产品不是 Vibe 知识视频的 scope。

### 3.5 JuneYaooo/rea-video：审片证据排序与 `VIDEO.md` 分层

- **上游真实源码**：[rea_video/review.py](https://github.com/JuneYaooo/rea-video/blob/172c32da3a325fd6b3d21f579c20cab6e6bb007e/rea_video/review.py#L108-L129) `_priority()` 把低置信、次选接近、转码后实拍/AI 待确认的镜头标 high；[L38](https://github.com/JuneYaooo/rea-video/blob/172c32da3a325fd6b3d21f579c20cab6e6bb007e/rea_video/review.py#L38) 要求 high 镜头必看；[L193-L201](https://github.com/JuneYaooo/rea-video/blob/172c32da3a325fd6b3d21f579c20cab6e6bb007e/rea_video/review.py#L193-L201) 把多数镜头共有的证据合并到 `common_evidence`，减少上下文重复；`docs/videomd.md` 是 `VIDEO.md` 分层说明。
- **Heron 落点**：现有参考片拆解/学习计划见 `docs/plans/done/2026-12-02-vibe-video-reference-learning-plan.md` 与 `docs/plans/2026-12-02-hypit-method-study.md`；审片证据在 [CreativeSceneReview](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/CreativeSceneReview.java) 收窄 scope、给 `samples` 带 shotId/atMs，[VideoProductionChecks](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoProductionChecks.java) 保留冻结段镜头 ID。
- **本轮决定**：`VIDEO.md` 分层、priority 排序与 `common_evidence` 去重列为 P2 design-borrow 候选；当前没接 rea-video CLI（未安装 Python 依赖），不虚构参考视频分析结果。`data/rea-video` 未运行，未新增服务。
- **成本/风险**：若后续接入，独立 venv + 超时可配 + 产物审计；Apache-2.0 需保留 NOTICE；视频分析依赖 yt-dlp/FFmpeg 等外部不稳定因素。

## 4. 按优先级的实施清单

| 优先级 | 事项 | 参考 | Heron 落点 | 状态 |
| --- | --- | --- | --- | --- |
| P0 | 图片许可/作者/来源页冻结与发布准入 | Openverse、Commons | `ArticleBundleService` `assets.json`、`ArticlePublishAdmissionService`、`ArticlePreview` | **已落地**；本轮加审核→组包指纹 |
| P0 | 配图先定用途后生成、失败只重试失败段、提示词可复现 | baoyu-article-illustrator | `ArticlePlanner.image_intents`、`ArticleVisuals.tryGeneratedOffer`、`IllustrationProvenance.prompt`、`ArticleStageFreeze` | **已落地**（既有 + 本轮冻结 handoff） |
| P0 | 成片渲染走确定性 CLI、check/render 严格失败 | HyperFrames | `data/tools/package.json`、`VideoRenderStage`、`ShotRenderTools` | **已落地**（现有用法） |
| P0 | 图文编辑台只读预览冻结图与审核定位 | 无外援，沿用产品要求 | `heron-ui` `ArticlePreview/ArticleFigure/ReviewNotes`、`ArticleStudioController.previewImages` | **本轮落地**（未提交） |
| P1 | 画面信号/冻结段保留镜头证据并按契约验收 | huashu-art-motion、vibe-knowledge | `VideoRenderStage.videoSignalGate`、`VideoProductionChecks`、`VideoDeliveryChecksRegressionTest` | **本轮落地**（未提交） |
| P1 | 封面文案读取当前冻结计划，不读旧报告 | ViMax「当前计划优先」 | `VibeFinalStages.finalize` → `VideoDeliveryOrchestrator.coverBrief(plan)` | **本轮落地**（未提交） |
| P1 | 风格卡/参考卡沉淀到共享视觉资料库 | huashu-art-motion、vibe-knowledge | `data/creative-knowledge/reference-cards/`、`docs/learning/` | **已收录**，引擎不替换 |
| P2 | 审片优先看异常镜头、公共证据去重、参考片分层 | rea-video | `CreativeSceneReview.review` 输入组装、`CreativeDirector.Plan` | **暂缓**（design-borrow，待真跑样本） |
| P2 | 多设计方向候选、外观账本与只量事实的视觉 lint | huashu-design | 图文封面/预览/编辑台；`ArticleAuditor` 视觉维度 | **暂缓**（design-borrow） |
| P2 | 镜头依赖图/母题状态持久化 | ViMax | 复用 `VibeStageOrchestrator` 状态与分镜契约，不引新服务 | **暂缓** |
| P6 | 信息图（claim 溯源 + SVG 渲染） | AntV Infographic + huashu-design 页面模块 | Java 生成 claim-bound 数据 → Node 渲染；共用域 | **未进入条件**（等 P0 人工评审数据） |
| — | OCR 回读 QA、Swift OCR | vibe-knowledge | 目前视觉审片 + FFmpeg 检查替代 | **未采用**（维护成本高） |
| — | 第二动画/agent 引擎、付费生图生视频、外部视频平台 | ViMax / baoyu / vibe-knowledge | — | **明确不引入** |

## 5. 明确不适合 Heron 的部分

- **把上游 Agent 运行时或工作流整体搬进 Java 后端**（ViMax `agent_runtime`、baoyu skill 运行时、huashu-design HTML 工作流）：Heron 已用 Java 管任务、状态、租约、持久化与闸；重复引入会多一套调度和模型预算。
- **直接引入 React/Studio/云端渲染**（HyperFrames Studio、AntV editor、huashu 网页栈）：现有的 Vue 3 + Java + HyperFrames 本地渲染是稳定基线，不为工具便利更换前端栈。
- **用上游的 Agent 编排/工作流替换 Heron 的 `EditorialSelection`/`VideoLanePipelines`**：Vibe 四类「证据来源」不是四条产品线，已有冻结快照、闸和产出验收；实际缺口（如视频选题池入口只适合 NEWS）按现有入口边界记录，不靠新框架盖住。
- **无授权资产/默认档付费**：Renoise 付费生图、MiMo 音色克隆、演示视频/BGM 等不引用；继续用 `data/creative-knowledge` 已核对许可的卡片与自有资产。
- **为了「技术先进」加依赖或做样片**：信息图、参考视频拆解、OCR 均为条件触发的 P2/P6 候选，未完成进入条件、提示词、样本与许可核对前不落地。

## 6. 成本、风险与验收

| 维度 | 评估 |
| --- | --- |
| 部署成本 | 本报告给出的 P0/P1 落地不新增常驻服务；仍只需现有 Java/Redis/MySQL/Node≥22+FFmpeg；AntV/OCR/rea-video 未引入，无新增 Python/Swift 运行时 |
| 模型调用成本 | 图片审核 handoff 命中缓存时不重新下载/调用；语义复核 v3 首批附带全文与来源（同批次数不变），新增 token 有限；候选插画仍预算内并发；封面修复不改模型次数 |
| 运行时间 | 图片 handoff 复用审核已核验字节，省去冻结阶段 4–8 次图源下载；语义复核全文只在首批下发；冻结段/封面校验为确定性检查，无网络 |
| 维护复杂度 | P0 采用现有类与资源文件；新增依赖 0；后续 P2/P6 变更须单独设计、许可与回归样本 |
| 风险 | 外部图源/模型限流与凭据仍是产线最大依赖（Pixabay 风控、Openverse 限额、模型 429/5xx）；上游代码许可虽宽松，但图标/样张/演示资产与代码许可需分开核对；纯文本/低置信视频样本未做真跑验收前不宣称稳定产能 |

已实现的改动点对应的回归/验证见 `docs/plans/2026-12-16-open-source-borrowing-report.md` 与本次 [测试与验收报告](../reports/2026-12-16-heron-test-and-acceptance-report.md)。  
未实现/暂缓项与阻塞原因见该报告「未完成事项」。

## 7. 参考源码索引（固定提交）

- huashu-design：[SKILL.md](https://github.com/alchaincyf/huashu-design/blob/43dc901889c24750a5661fd8defdd98695c57155/SKILL.md)、[scripts/design_lint.py](https://github.com/alchaincyf/huashu-design/blob/43dc901889c24750a5661fd8defdd98695c57155/scripts/design_lint.py)
- AntV Infographic：[README.md](https://github.com/antvis/Infographic/blob/5e456896e2c9731c5f031a9a6b50c36eb856f585/README.md)、[syntax doc](https://github.com/antvis/Infographic/blob/5e456896e2c9731c5f031a9a6b50c36eb856f585/site/src/content/learn/infographic-syntax.md)
- baoyu-skills：[article-illustrator SKILL.md](https://github.com/JimLiu/baoyu-skills/blob/bf1ff076e25f8da4a339eb1c8cf03361fea5ea4c/skills/baoyu-article-illustrator/SKILL.md)、[workflow.md](https://github.com/JimLiu/baoyu-skills/blob/bf1ff076e25f8da4a339eb1c8cf03361fea5ea4c/skills/baoyu-article-illustrator/references/workflow.md)
- openverse：[monorepo root](https://github.com/WordPress/openverse/tree/3bfeb014b8f86294226c2b51b673919ad463aa82)、[API README](https://github.com/WordPress/openverse/blob/3bfeb014b8f86294226c2b51b673919ad463aa82/api/README.md)
- huashu-art-motion：[film_gate.py](https://github.com/alchaincyf/huashu-art-motion/blob/ca7faa69ef7fd4e811a097ed4363d04810767157/scripts/film_gate.py)、[qa.py](https://github.com/alchaincyf/huashu-art-motion/blob/ca7faa69ef7fd4e811a097ed4363d04810767157/scripts/qa.py)
- vibe-knowledge：[SKILL.md](https://github.com/andyhuo520/vibe-knowledge/blob/c3a13a85f7cc560e5d396f063baecea4b2748e1e/skills/vibe-knowledge/SKILL.md)、[qa.py](https://github.com/andyhuo520/vibe-knowledge/blob/c3a13a85f7cc560e5d396f063baecea4b2748e1e/skills/vibe-knowledge/tools/qa.py)
- ViMax：[script2video_pipeline.py](https://github.com/HKUDS/ViMax/blob/06cb0daff886cff13f94d80db3e0ca45b5dd8410/pipelines/script2video_pipeline.py)
- HyperFrames：[check.ts](https://github.com/heygen-com/hyperframes/blob/b8a50264a1fcef0b08e4d3a7ada1562fc64915b1/packages/cli/src/commands/check.ts)、[render.ts](https://github.com/heygen-com/hyperframes/blob/b8a50264a1fcef0b08e4d3a7ada1562fc64915b1/packages/cli/src/commands/render.ts)
- rea-video：[review.py](https://github.com/JuneYaooo/rea-video/blob/172c32da3a325fd6b3d21f579c20cab6e6bb007e/rea_video/review.py)、[docs/videomd.md](https://github.com/JuneYaooo/rea-video/blob/172c32da3a325fd6b3d21f579c20cab6e6bb007e/docs/videomd.md)

## 8. 2026-12-17 复核与新增落地

- 复核口径：本节只记录 `dev` 2026-12-17 的实际代码状态；上表 1–7 的 2026-12-16 核实结论（固定提交、License、已吸收/暂缓判定）仍然有效，本轮**没有**引入新的上游运行时、依赖或资产，也没有更改任何上游固定提交。
- 本轮实际落地（均为 Heron 原生实现，用于补齐双线产出的阻塞点，不冒称上游移植）：
  - 图文题材路由：`ArticleTopicStrategy` 修复弱匹配/同分/无命中（不再默认落 `HOT_NEWS`，按来源回退 `EXPLAINER`/`DATA_STORY`/`KNOWLEDGE`），自动分类记录 `confidence` 与 `reason` 并冻结进 Run 输入；`applicableFormats` 与格式档案绑定（显式格式仍优先）。
  - 图文质量门禁：`ArticleQualityGate.Issue` 结构化问题（`issueId/severity/type/location/detail/repairGoal/needsResearch/blocksPublish`）与 `ArticleGateVerdict` 四终态（`READY/READY_WITH_WARNINGS/NEEDS_REVIEW/BLOCKED`），写进审核阶段输出；硬门/软门分离标注，未降低原有通过阈值。
  - 图文增量复审：`ArticleQualityReviewService`（`heron-article-semantic/4`）按主张稳定哈希复用上一版本未改动主张的结论；全部未变时零模型调用复用编辑结论；模型/提示词/来源变化自动退回全量复核。
  - 视频选题路由：`TopicVibeLaunchService` 按冻结 `sourceType` 映射 `NEWS_EXPLAINER/TREND_INSIGHT/KNOWLEDGE_EXPLAINER/DATA_BOARD`，支持人工 `genre` 自洽校验；数据集看板缺冻结 story 时给具名闸 `topic_vibe_story_missing`，不再固定套用新闻路径或因缺新闻 URL 误拒。
  - 前端：选题雷达支持图文题材与视频题材人工选择/自动；图文运行详情阶段弹窗展示审核终态与结构化问题计数/下一步。
- 仍未落地/暂缓：`DATASET → DATA_BOARD` 故事的自动预策划（LLM 不放在启动事务内）、AntV 信息图（P6 未进入）、huashu-design 多方向候选、ViMax 镜头依赖图、rea-video 分层证据、vibe-knowledge OCR 回读——维持上表「暂缓/未采用」判定。
- 合规：`heron` 与 `heron-ui` 均已核对为 MIT（RuoYi-Vue-Plus 上游署名保留）；不新增上游资产拷贝。本轮未引入新第三方依赖，部署仍为 Java + Node≥22 + Chromium/Puppeteer + FFmpeg（无 NVIDIA/GPU 假设）。

## 9. 2026-12-18 papercraft：纸艺立体书母本与 2D 配方

- **上游真实源码**：[SKILL.md](https://github.com/xikhar/papercraft/blob/0419b9c66057f4aa0a2a6e32846393755433b123/skills/papercraft/SKILL.md) 的材质模型 12 条；[references/motion.md](https://github.com/xikhar/papercraft/blob/0419b9c66057f4aa0a2a6e32846393755433b123/skills/papercraft/references/motion.md) 的合页数字（0.18–0.32s 到位、8–15% 过冲、4–6Hz 颤动 2–3 次、约 1s 停稳）；`assets/lib/paperkit-2d.js` 是无依赖 Canvas 2D 纸面/切边/层印实现，`paperkit-3d.js` 依赖 three r187。
- **Heron 落点**：
  - 母本收在 `data/creative-knowledge/reference-cards/papercraft/`，钉 `0419b9c`（0.8.0，MIT）：保留 SKILL.md、17 份 references、6 个运行时、2D/3D 模板与参考脚本；剔除 `assets/gallery`（约 15MB 演示媒体）与上游 `tests/`，本地 README 与 `ATTRIBUTION.md` 记明。
  - 货架卡两张：`papercraft/style/pop-up-diorama`、`papercraft/motion/hinge-motion`（`portability: reference-only`，读回剥代码，防止把 ES module / three 代码抄进 composition）。
  - 配方 `data/creative-knowledge/recipes/paper-diorama/`：Canvas 2D + GSAP，颜色只从 tokens 混出；只取法 paperkit-2d 的纸纹/切边/层印，未引上游运行时。`verify-recipes` 通过：check/render 成功，帧间差 0.4、最长近静止 0s、4.2s；卡体 14,981 字符（装载上限 16,000）。
- **不采用**：three.js / paperkit-3d 运行时与新增 three 依赖；paper-sound / paper-music 接入（heron BGM 走既有目录）；Python 截帧/审片工具链（HyperFrames + puppeteer + ffmpeg 已覆盖）；演示媒体与上游 tests；第二渲染器；图文线不适用。
- **成本/风险**：零新依赖、无 Java 改动。3D 纸艺若要做，需单独立项 vendor three 并复验无头 WebGL 确定性；本包 `scripts/` 仅作方法参考，未接入工具链。
