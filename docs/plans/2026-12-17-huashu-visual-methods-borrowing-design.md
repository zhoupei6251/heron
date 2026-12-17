# 花叔视觉方法借鉴：双线分层增量改造设计

> 状态：2026-12-17 草案，已经对话逐节确认；**只授权落文档，不授权改业务代码、加依赖或启用上游流程**。
> 位置：路线 A「分层增量」。在 [huashu 仓库登记](../../reference/root/huashu-repositories.md)（12-09）与 [GitHub 参考项目借鉴与落地](../architecture/github-reference-adoption.md)（12-16）的结论上增量，不推翻；补齐 `huashu-motion`、`huashu-md-html` 的源码级核实。
> 约束：[两条业务线目标架构](../architecture/2026-12-11-two-line-architecture.md)（`article` 与 `video` 互不依赖，共用能力只下沉 `kernel` / `intake` / `distribution`）、[图文读者价值计划](2026-12-14-article-line-reader-value-plan.md)（P6 信息图进入条件）、业务规格的闸纪律（每个失败回答「哪道闸 + 哪段输入 + 为什么拒」）。

## 1. 上游核实（2026-12-17，GitHub API）

| 仓库 | 默认分支 | License | 最近推送 | Stars | 本轮结论 |
| --- | --- | --- | --- | ---: | --- |
| [alchaincyf/huashu-design](https://github.com/alchaincyf/huashu-design) | master | MIT | 2026-12-10 | 32,382 | 沿用 12-16 结论：借「多方向候选、只量事实的体检、外观账本」方法，不引工作流与样张资产 |
| [alchaincyf/huashu-art-motion](https://github.com/alchaincyf/huashu-art-motion) | main | MIT | 2026-12-11 | 8,783 | 沿用：57 张风格卡 + 9 份解说语法已收录为 reference-only 母本；不引自带引擎 |
| [alchaincyf/huashu-motion](https://github.com/alchaincyf/huashu-motion) | main | MIT | 2026-12-10 | 3,745 | **新核实**：借「三方向候选等选定、三问、反幻灯片、指点改画面定位、接触表自检」方法；不引 `om` CLI / studio / 引擎 / 模板 / 音乐生成 |
| [alchaincyf/huashu-md-html](https://github.com/alchaincyf/huashu-md-html) | main | MIT | 2026-12-08 | 959 | **新核实**：借「内容源与交付物分离、设计师模式（3 个不同流派方向再选一）、4 套主题设计哲学、反 AI slop 清单、版式体检只量事实」；不改数据模型为 Markdown、不引转换流水线 |
| darwin-skill / nuwa-skill | — | — | — | — | 沿用 12-09 结论：只借盲评与「主张—证据—反例」提炼方法，不装自动进化流程 |

上游核实范围：README、`SKILL.md`、目录清单与部分参考文档（`huashu-motion` 的 `skills/huashu-motion/SKILL.md`、`docs/CONTRACT.md`；`huashu-md-html` 的 `SKILL.md`、`references/visual-designer-mode.md`、`md-to-html-themes.md`、`anti-ai-slop.md`）。未克隆、未跑上游脚本、未逐条核对 LICENSE 正文与第三方资产例外；若将来复制任何代码或素材，按固定提交复核许可并保留声明（本设计不自带上游代码或素材）。

## 2. 差距清单（对照当前 `dev` 源码）

路径前缀 `H = ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron`，`R = ruoyi-modules/ruoyi-heron/src/main/resources`。

| 线 | 已有 | 真正缺的 |
| --- | --- | --- |
| 图文 `article` | 六阶段 DAG（`H/article/pipeline/ArticleStageService`）；`editorial.plan` 冻结 `image_intents`（`image_role` = `scene/history/science/concept`）；concept 走 AI 插画（`H/article/image/IllustrationSource`），风格卡只扫 `R/prompt/illustration/styles/*/card.json`（当前仅 `plain-sketch` 一张）；`IllustrationGate` 查白底率/墨迹/密度；成品预览页用写死 CSS | ① 逐段「该用哪种视觉表达」只有 4 个 role，没有代码绘图/时间轴/数据卡；② 没有多方向候选与风格选择，全篇默认一张风格卡；③ 没有成品配图体检；④ `data/creative-knowledge` 不进图文线（现状只被 `video` 引用） |
| 视频 `video` | 11 阶段 DAG（`H/video/pipeline/VibeStageOrchestrator`）；风格卡只读参考、`recipes/` 与 `kit/` 可执行；HyperFrames + GSAP 唯一渲染器；审片 = 技术闸 + `ObjectiveVisualChecks` 8 项 + `QualityCriteria` 10 条判据（含 `hook_3s`、`pacing_variation`）+ 镜头验收单 A1–A6；BGM 授权曲库选曲 + edge-tts | ①「能量曲线 / 反幻灯片 / 每段自有镜头尺度」未进提示词与审片口径；② `visual.bible` 一次生成，没有多方向候选；③ 返工定位停在段级；④ 审片缺「反 AI slop」findings 项；⑤「先配乐后画面」不借（不生成音乐） |

## 3. 架构与边界（路线 A）

不新建「视觉智能层」大模块，不改两条 DAG 的阶段数与阶段语义，不动两线互不依赖规则。

- **共用仅下沉两处，且都已存在**
  - `H/kernel/illustration`：`StyleCardRegistry` 已按目录扫卡，`StyleCard` 已有 `styleDna` / `promptFragments` / `GateThresholds` / `LabelRules`；扩风格库=加卡，不改注册逻辑。图文线经 `H/article/image/IllustrationSource` 继续调用。
  - `data/creative-knowledge`：视频线继续 reference-only；不进图文线依赖。
- **图文线**：只改 `editorial.plan` 契约、`visual.acquire` 取图链，`quality.audit` 追加配图体检；事实/编辑/格式/发布闸不碰。
- **视频线**：只改导演/审片/返工口径与审片证据；HyperFrames 仍是唯一渲染器。
- **明确不做**：不以 Markdown 替换现有结构化稿件模型；不新增表、不新增 Agent；信息图渲染器仍等 P6 条件；不引 `om` CLI、studio、引擎、`OM.*` 运行时；不生成配乐。

## 4. 图文线（article）改造

改动面三处：策划侧 `image_intents` 契约、取图侧 `visual.acquire`、审核侧补「配图体检」。

### 4.1 风格卡库扩容（`kernel.illustration`）

- 在 `R/prompt/illustration/styles/<id>/` 新增 4–6 张自写风格卡（如扁平矢量信息图、编辑漫画线描、暖色水彩笔记等），字段沿用现有 `card.json` 四段结构；题材适配写进卡内 `style.md`。
- 不复制上游样张/资产，不新增注册代码。

### 4.2 策划阶段加「视觉方向」：多候选、选一、防重复

- `editorial.plan` 新增输出 `visual_direction`：
  - `candidates`：2–3 个方向，每个 = 风格卡 id + 一句话构图/母题方向 + 适用理由，要求方向分属不同流派（不许同一方向的三种微调）；
  - `selected`：选定 1 个并写取舍理由；
  - 同篇所有 concept 插画默认沿用该方向；单条 `image_intents[].illustration_brief.style_card` 仍可显式覆盖（保持现有可插件语义）。
- 随 `plan-repair` 校验：所选 id 必须在风格卡库存在、候选 ≥2 且互不相同、理由非空，否则进修复；修不回具名拒绝。
- 不新增模型调用：候选与选定在策划同一轮产出；候选先是文字方向，选定后才出图，不为「多候选」增加出图成本。
- 防千篇一律（借 huashu-design 外观账本）：把近期稿件插画溯源 `IllustrationProvenance.styleCard` 统计成「已用方向摘要」随策划输入下发；同一方向短期反复出现时，策划必须写理由说明为何仍选。不新增表。

### 4.3 逐段表达判断收严（不改枚举）

- 保留 `image_role` 四值：`concept` = 示意插画（生成链）、`scene/history/science` = 资料图（检索链）。
- 策划提示词（`R/prompt/toutiao-article/plan.md`）补一条：先判断该卡需要哪种表达、还是不需要图，并写清理由；数据说明类卡不配图的既有规则保留。
- 生成链校验收紧：`style_card` 非空时必须命中风格卡库，否则 `article_illustration_style_card_unknown`。

### 4.4 审核阶段加配图体检（`quality.audit` 内新增）

- 确定性项：最终选图的解码、分辨率下限、宽高比/裁切安全、重复图；生成图已有 `IllustrationGate`，不重复。
- 语义项：审稿看「最终选图是否兑现所在卡的表达意图」，问题定位到卡，走现有局部修复换图/降级。
- 缺图、图裂、授权不明确按既有规则拒绝，不减配过关。

### 4.5 代码绘图（信息图 / 时间轴 / 数据卡）—— P3 延后

- 进入条件沿用 12-14 计划 P6：P0 基线证明数据类、知识类低分集中在「看不懂、没有图」。
- 2026-12-17 更新：P3 已另立 [共享程序化绘图与按需生图路由设计](2026-12-17-p3-shared-visual-drawing-design.md)（用户决定提前做并扩为两线共用；P6 条件不声称已满足，后续以对照实验数据校准）。
- 届时：Java 只传绑 `claim id` 的严格数据；渲染在 Node 侧（`data/tools`）；渲染器在 AntV Infographic 与现有图表组件间二选一；不依赖 `video` 包、不改 Markdown 数据模型。

## 5. Vibe 视频线（video）改造

不改 11 阶段、不引 `om` CLI / studio / 引擎、不生成配乐、不换 HyperFrames。只改导演、审片、返工三处。

### 5.1 导演阶段：多方向候选再选定，不新增阶段

- `director.main` 的 treatment 输出要求 2–3 个**实质不同**的视觉方向（每个 = 视觉母题 + 色彩世界 + 参考卡组合 + 一句话体验弧，分属不同流派），并写明每个方向如何对应冻结证据。
- `visual.bible` 之前自动择优（依据现有 `QualityCriteria` 10 条判据 + 镜头验收单 A1–A6 的静态自评），选中方向与落选理由冻结进 visual bible 输入。无人值守流程是「候选 → 自动选」，不设等人拍板的闸。

### 5.2 提示词与审片口径：借「三问」与「反 slop」

- 把 huashu-motion 的三问写进 `R/prompt/treatment/treatment.md`、`R/prompt/creative/visual.md`、`R/prompt/review/creative-review.md`：
  1. 是不是这道题（用冻结证据与真实环节，不是题材模板）；
  2. 能量有没有形状（3 秒钩子、推进、一个停顿、峰值、落地）；
  3. 有没有哪段是幻灯片（每段有自己的镜头尺度与动作，不是一个物件配字幕）。
- 把 huashu-design / md-html 共有的「反 AI slop」清单转成审片 findings 项（紫渐变、emoji 当图标、圆角卡片 + 左色条、装饰堆砌等），只压审片维度、不作硬闸；色彩/对比度沿用 `visual.md` 已定的 4.5:1 / 3:1 与 A5。
- 已有卡片（huashu-art-motion 57 卡 + 9 语法、mg-styles-15 等）继续作 reference-only 选卡素材，不新收录、不把上游代码编进渲染链。

### 5.3 审片证据与返工定位

- `data/tools/benchmark/measure.mjs` 报告补「每秒运动曲线 + 寻峰」（哪段平、哪里是峰值）与 4fps 接触表，一起进 `final.review` / `creative-review` 输入，让审片与返工看整体能量形状，不只看单镜。
- 返工意见契约允许可选 `atSec`（镜头内时间码）；审片/返工时自动抽该时刻帧 + 局部特写作证据。仍保持「标记问题」入口，不造点选元素编辑器（12-09 结论：段级定位反复不够用才升级）。

### 5.4 明确不借

- 「先配乐后画面」：BGM 是授权曲库选曲 + edge-tts，不新增生成音乐链；节拍对齐沿用现有节拍网格口径。
- huashu-motion 的 11 个模板与 `OM.*` 运行时、three/rAF 组件：现有 `recipes/`、`kit/`、HyperFrames 组件足够，不重复导入。

## 6. 数据流与契约变化

| 线 | 变化点 | 具体 |
| --- | --- | --- |
| 图文 | `editorial.plan` 输入 | 增「可用风格卡清单」+「近期已用方向摘要」（从现有 `IllustrationProvenance.styleCard` 统计，不新建表） |
| 图文 | `editorial.plan` 输出 | 新增 `visual_direction`（候选 2–3、选定 1、理由）；`image_intents` 结构不变，`style_card` 非空须命中卡库 |
| 图文 | `quality.audit` | 新增配图体检 findings（确定性项 + 审稿语义项），定位到卡，走现有局部修复换图/降级 |
| 图文 | `bundle.freeze` | 冻结包已有 `assets.json` 插画溯源；`visual_direction` 随 PLAN 产物落盘 |
| 视频 | `director.main` 输出 | treatment 增候选方向与选定；随 PLAN 冻结 |
| 视频 | 审片证据 | `measure.mjs` 报告增每秒运动曲线/寻峰 + 4fps 接触表；`creative-review` / `final.review` 读取 |
| 视频 | 返工契约 | 返工意见增可选 `atSec`；缺省按原样兼容 |

兼容性沿用现有做法：提示词/契约版本随指纹升版本（缓存自动失效），旧在途 Run 按原契约版本继续，不破坏旧产物读取（与 `article-v3/2`、`vibe-dag/2` 同套路）。

## 7. 错误处理（失败关闭）

每条失败回答「哪道闸 + 哪段输入 + 为什么拒」：

- `article_visual_direction_*`：候选不足/雷同、所选风格卡不存在、理由缺失 → 进 `plan-repair`，修不回具名拒绝。
- `article_visual_audit_*`：图裂/分辨率不足/宽高比违规/重复图 → 拒绝；缺图、授权不明照旧拒绝，不减配。
- 视频候选方向不足/雷同 → 修复提示词一次，仍不行具名拒绝；`atSec` 越界或抽不到帧 → 拒绝该条意见，不静默丢弃；`measure` 新字段按现有 `validMeasurement` 同套路校验，畸形拒收。
- 不吞异常、不静默重试、不静默降级。

## 8. 测试（按仓库约定 `*RegressionTest` / `*GuardTest`）

- `ArticleVisualDirectionRegressionTest`：候选校验、未知风格卡拒、同篇统一与单条覆盖、摘要输入。
- `ArticleVisualAuditRegressionTest`：四类确定性 findings 与拒稿码。
- `IllustrationStyleCardRegistryRegressionTest`：新卡可被扫描、提示词片段/阈值/标注规则齐备。
- `VideoDirectionCandidatesRegressionTest`：候选不足/雷同拒收、择一冻结、落选理由。
- `VideoReviewEvidenceRegressionTest`：运动曲线/接触表字段校验，畸形形状拒收（沿用 `VideoDeliveryChecksRegressionTest` 套路）。
- `VideoReworkLocatorRegressionTest`：`atSec` 越界/缺帧拒、旧无 `atSec` 兼容。
- 合并前跑 `script/bin/guard-tests.sh`；不跑无关全量。

## 9. 分期

- **P0（先做，提示词/配置/小契约）**：图文风格卡库扩容 + `visual_direction` 多候选 + 风格卡校验 + 防重复摘要；视频「三问 + 反 slop + 反幻灯片」进提示词与审片口径。
- **P1**：图文配图体检进 `quality.audit`；视频 `measure.mjs` 运动曲线/接触表进审片证据；返工 `atSec`。
  - 落地记录（2026-12-17）：图文 `ArticleVisualAudit`（分辨率/宽高比/dHash 重复/解码/空集）+ 审稿 `image_findings` 换下一候选，写进 `qualityReport.visual_audit`；视频 `measure.mjs` 与 Java `VideoMotionProfile` 同口径产出 `motionCurve` / `motionPeaks` / `flatSeconds`，进 `video_signal` 闸 measured（`validMeasurement` 白名单）与整片审片输入 `motionProfile`，返工后重算；返工 finding 行首支持 `shotId@atSec`，越界/非法按解析失败重问，开场与整片复审经 `CreativeReview.withFindingTimes` 把点名时刻补成联络表取样帧。
  - 取舍：单图联络表 + 6MB 上限下不另起 4fps 密接触表或局部特写图；能量形状用运动曲线文本给，时刻证据用 `atSec` 追加取样帧给。
- **P2**：视频导演多方向候选 + 自动择优冻结。
  - 落地记录（2026-12-17）：Vibe `director.main` 的实际产物是 `CreativeBrief`（`prompt/creative/narrative.md`）：新增 `visualDirections` 2–3 个实质不同方向（id/school/motif/world/recipeRefs/experienceArc/evidenceFit/scores），缺项或雷同进 `brief()` 既有一次重试，修不回 `creative_contract_invalid`；`visual.bible`（`CreativeDirector.visual`）按 16 项静态自评（QualityCriteria 10 条 + 镜头验收单 A1–A6）总分自动择优（同分取声明顺序），选中方向与落选理由随 `creative-visual` 输入下发，并冻结在 `VisualBible.directionChoice`；旧冻结方案无候选时跳过择优按旧输入照常执行。旧非 Vibe 的 `TreatmentDirector` 仍只服务 data-board 渲染回退，未改契约。
- **P3（等条件）**：信息图/代码绘图，进入条件沿用 12-14 计划 P6；「先配乐后画面」不排期。2026-12-17 另立 [共享程序化绘图与按需生图路由设计](2026-12-17-p3-shared-visual-drawing-design.md) 细化并扩为两线共用。

## 10. 关联文档

- [huashu 仓库登记（12-09）](../../reference/root/huashu-repositories.md)
- [开源项目借鉴报告（12-16）](2026-12-16-open-source-borrowing-report.md)
- [GitHub 参考项目借鉴与落地（12-16）](../architecture/github-reference-adoption.md)
- [两条业务线目标架构](../architecture/2026-12-11-two-line-architecture.md)
- [图文线读者价值改造计划](2026-12-14-article-line-reader-value-plan.md)
- [图文与视频交付架构](../architecture/2026-12-16-article-video-delivery-architecture.md)
