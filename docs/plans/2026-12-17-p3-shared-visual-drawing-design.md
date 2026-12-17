# P3：共享程序化绘图与按需生图路由设计

> 状态：2026-12-17 草案，已通过逐节确认；P3a–P3d 已授权实施（2026-12-17），对照实验尚未运行。
> 位置：路线 A「分层增量」的 P3 提前项。原 [花叔视觉方法借鉴设计](2026-12-17-huashu-visual-methods-borrowing-design.md) §4.5 把信息图/代码绘图列为「P3（等条件）」，进入条件沿用 [图文读者价值计划](2026-12-14-article-line-reader-value-plan.md) P6（P0 评审证明数据类/知识类低分集中在「看不懂、没有图」）。本次由用户明确决定提前做，并把范围从「图文信息图」扩成**两条业务线共用的视觉生产能力**；P6 条件未被声称已满足，后续仍以实际效果数据校准。
> 约束：[两条业务线目标架构](../architecture/2026-12-11-two-line-architecture.md)（`article` 与 `video` 互不依赖，共用能力只下沉 `kernel` / `intake` / `distribution`）、业务规格的闸纪律（每个失败回答「哪道闸 + 哪段输入 + 为什么拒」）。

## 0. 背景与判断

- 当前图文 `image_role=concept` 默认走 AI 生图链（`IllustrationSource` + `kernel.illustration.model.ModelRegistry`，运行期按模型 JSON 的 `quality.score` 排序后尝试候选）；`image_role=scene/history/science` 走检索图源（Pixabay / Commons / Openverse / Pexels）。视频线动态镜头由声明式 `SceneSpec` + HyperFrames/GSAP 代码绘制，尚未接入共享的静态信息图资产。
- 技术路线判断：**不是 AI 生图一定比代码绘图高级，而是由最终视觉效果决定使用什么技术。** 结构化视觉（图表、流程、时间轴、结构示意、知识卡、数据卡）优先程序化绘图，精确、文字清晰、可重复、可精确修改、能保证跨镜/跨段一致性；写实场景、人物、自然质感优先真实图库或高质量生图。
- 原则：**不追求 AI 生成率，追求最终作品质量。** 生图模型只按质量准入、可替换；低质量模型从默认生产链路移除，只在显式指定或对照实验时可用；代码绘图结果也过统一质量闸与语义审校，不因「代码画的」免检。
- 本设计覆盖：共享渲染域、视觉类型与路由、图文/视频数据流、统一质量闸与错误码、A/B/C 对照实验与生图模型准入、分期。

## 1. 架构与边界

- 仍走路线 A 分层增量：不改两条线的 DAG 阶段数与阶段语义，不改两线互不依赖硬规则（`article` 不依赖 `video`，`video` 不依赖 `article`）。
- 新增共享域（仍是 `kernel` 的一部分，两线都允许依赖）：
  - `domain.visual`（Java，纯 record/enum 契约）+ `kernel.visual`（Java，渲染调用、统一质量闸、主题与校验服务）：按 ArchUnit 边界，`domain` 是叶子包不能依赖任何 heron 包，所以 `VisualKind` / `VisualRoute` / `VisualDatum` / `VisualSpec` / `VisualProvenance` / `VisualRenderResult` 放 `domain.visual`，`VisualThemes` / `VisualSpecs` / `VisualRenderer` / `VisualGate` 放 `kernel.visual`；两线都允许依赖。
  - `data/tools/visual`（Node）：模板、组件库、主题令牌、渲染脚本 `render.mjs` 与自检；输入 spec 文件，输出 PNG + SVG 源 + manifest。渲染栈用 Node 22 + HTML/CSS/SVG + 无头浏览器截图；P3a 优先复用已装工具链（`data/tools/node_modules` 现有 puppeteer-core / sharp 等随 HyperFrames 带入的依赖），新增显式依赖前先评估，不引重型渲染引擎。
- 已有能力各归其位：
  - `kernel.illustration` 继续管 AI 生图模型注册表、适配器、风格卡与 `IllustrationSource` 生成链；
  - `kernel.visual` 管程序化绘图，两者并列，由业务线按路由选用；
  - `data/creative-knowledge` 继续作视频线 reference-only 素材，不把共享模板放进视频线目录，避免图文线依赖视频资产；
  - 视频动态镜头、动画与镜头语言继续走 HyperFrames / `SceneSpec`，不迁到共享渲染器。
- 明确不做：不把生图模型设为所有图/镜头的默认依赖；不改结构化稿件模型为 Markdown；不新增数据库表、不新增 Agent；不引 `om` CLI / studio / 引擎；不生成配乐；P3 首版不让 `article` 依赖 `video` 的任何类。

## 2. 视觉类型与路由

### 2.1 闭集 `visual_kind`

每张配图/镜头在规划阶段打一个闭集 `visual_kind`：

| 类别 | `visual_kind` | 含义 | 默认路线 |
|---|---|---|---|
| 结构化视觉（程序化绘图） | `chart` | 数据图表（柱/线/对比刻度） | 代码绘图 |
| 结构化视觉 | `comparison` | 并排对比/左右对照 | 代码绘图 |
| 结构化视觉 | `process` | 流程/机制分步 | 代码绘图 |
| 结构化视觉 | `timeline` | 时间轴/年代序列 | 代码绘图 |
| 结构化视觉 | `diagram` | 结构/几何/关系示意 | 代码绘图 |
| 结构化视觉 | `knowledge_card` | 知识卡/数据卡/要点卡 | 代码绘图 |
| 图像资产（检索） | `scene_photo` | 现场/纪实 | 现有检索链（通用链） |
| 图像资产（检索） | `history_photo` | 历史资料图 | 现有检索链（知识链） |
| 图像资产（检索） | `science_photo` | 真实科学/自然图 | 现有检索链（知识链） |
| 图像资产（生成或检索） | `concept_illustration` | 抽象概念插画（原 `concept` 的主要用途） | 按题材/格式定首选：代码绘图 ↔ 高质量生图 |
| 图像资产（生成或检索） | `atmosphere` | 氛围/质感/背景图 | 生图或检索，不走代码绘图 |

### 2.2 默认映射与题材偏好

- 结构化 6 类只走程序化绘图；图中的数字、单位、步骤、节点必须逐项有绑定（图文绑 `claim id` / 引文，视频绑 `fact id` / `evidence id`），无绑定拒收，不能拿无关图库图顶替。
- 检索 3 类沿用现有 `image_role` → 通用链/知识链选择逻辑（`image_role` 保留；`visual_kind` 决定实际绘制技术）。
- `concept_illustration` 按题材/格式给首选倾向：
  - 数据类、知识类、实用指南 → **代码绘图优先**，不合格或产不出可切高质量生图；
  - 故事、人物、观点、新闻 → **高质量生图优先**，不合格或产不出可切代码绘图；
  - 两条路线都产不出合格图 → 才按现有规则降级检索或具名拒绝；实际走的路由写进溯源。
- `atmosphere` 走生图（过线模型）或检索，不占代码绘图。
- 显式覆盖：允许规划给单张图写 `visual_route`（`code` / `generate` / `search`），但结构化 6 类只接受 `code`，`scene_photo` / `history_photo` / `science_photo` 只接受 `search`，越权值进修复/具名拒绝。
- 风格卡仍是风格主题依据：代码绘图用同一 `style_card` id 映射 `data/tools/visual/themes/<id>.json` 主题令牌（色板、字体、线宽、版式网格、圆角/描边规则）；没有对应主题的 `style_card` 只走生图，不能拿生图提示词硬套代码图。

## 3. 数据流与契约

### 3.1 共享契约（`domain.visual` + `kernel.visual`）

- `VisualSpec`：`kind`、`theme`（风格卡 id 或内置主题）、画幅（如 16:9 / 4:3 / 1:1 / 9:16）、标题/副标题/标签、结构化 `data`（图表 series、步骤节点、时间轴节点、对比项等按 kind 的 schema）、逐项 `refs`（claim/fact/evidence id）、`seed`。模型只填这些字段，不写自由 SVG/HTML；模板与组件由 `data/tools/visual` 固定，避免模型直接生成不可控代码。
- `VisualRenderer`：Java 把 spec 写到工作目录 → 调 `node data/tools/visual/render.mjs --spec <file> --out <dir>`（`HERON_NODE` 可覆盖）→ 读回 `image.png`、`source.svg` 与 `manifest.json`（templateId、rendererVersion、theme、specHash、seed、布局框/溢出检查结果）。失败具名：`visual_spec_invalid`、`visual_render_failed`（进程失败/超时/产物缺失）。
- `VisualProvenance`：`provider="programmatic"`、templateId、rendererVersion、theme、specHash、seed、refs；与 `IllustrationProvenance` 并列写入图文 `assets.json` 与视频资产清单/manifest。
- `VisualGate`（共享质量闸）：见 §4。

### 3.2 图文线

- `editorial.plan`：`image_intents[]` 增 `visual_kind` 与可选 `visual_route`，保留 `image_role` 与 `illustration_brief`（`concept` 的 `illustration_brief` 保留，作为概念插画的构图/标注依据；代码绘图同样消费其意图与标注）。`plan-repair` / 校验：闭集、路由越权、结构化类必须带绑定（`claim id` 或引文键）、代码类风格卡必须已有主题映射；不合格进现有 `plan-repair` 一次，修不回具名拒绝。
- `visual.acquire`（`ArticleVisuals`）：按路由分流：
  - 代码类：调 `kernel.visual` 产图，直接进入候选与后续选图/审校，不经外部图库；
  - 检索类：现有 `ArticleImageSources` provider 链；
  - 生成类：现有 `IllustrationSource`（风格卡提示词、候选、`IllustrationGate`、`CanvasComposer`、额度），但只在路由选中生成时调用，并且只走准入的模型链；
  - `concept_illustration`：先走首选路线，经质量闸/审校失败按路由切备选路线并记录实际路线；两条都失败才走现有降级（检索）或具名拒绝。
- `quality.audit`：`ArticleVisualAudit` 保留（解码/分辨率/宽高比/dHash 重复），新增程序化渲染检查（模板/主题合法、文字溢出与裁切、对比度/字号、数据点与 `refs` 数值一致、空白/纯色）；审稿 `image_findings` 可以点名「重新渲染/换路线」，换图逻辑沿用 P1 `image_findings` 换候选；`qualityReport.visual_audit` 增加路由与模板信息。
- 冻结包：`assets.json` 写 `VisualProvenance`（实际路线 `code`/`generate`/`search`、模板/主题或模型 id、specHash、refs）；发布仍走既有版权/授权闸，程序化产物来源明确为自有模板，不带第三方素材（字体只用仓库已有许可字体）。

### 3.3 视频线

- 导演/分镜可为镜头或画面元素声明 `visual_kind` + 简短 brief + `fact/evidence` 引用（如本镜要一张数据卡/时间轴/结构示意）；动态镜头不声明则维持现状。
- `kernel.visual` 按 spec 产出静态 SVG/PNG 存工作目录并登记进资产清单/manifest（`assetRefs` 可用）；`CreativeShotProduction` 只把它们当可用静态素材（信息图、知识卡、时间轴等），镜头布局、动画、转场仍由 HyperFrames / 声明式 `SceneSpec` 负责。
- 审片与质量：同一 `VisualGate` 检查文字可读、溢出/裁切、对比度、分辨率、数值与冻结 fact 一致；`CreativeReview` 继续按镜头验收单审整镜；渲染失败回退现有 SceneSpec/HTML 代码镜头路径（视频本来就是代码绘制），不默认调生图模型。

### 3.4 提示词改动面（实施阶段改）

- 图文：`prompt/article/plan.md`、`prompt/article/plan-repair.md` 增 `visual_kind` / `visual_route` 输出契约与题材默认映射；`prompt/article/editorial-review-core.md` 的配图意见支持点名重渲染/换路线。
- 视频：`prompt/video/creative/storyboard.md`（及 `visual.md` 若需）增静态视觉资产声明字段与使用规则；`prompt/video/shot-director/shot-director.md` 任务卡允许引用共享视觉资产。
- 注：提示词在 2026-12-17 并发重构中已从旧的 `prompt/toutiao-article/*`、`prompt/creative/*` 迁到 `prompt/article/*`、`prompt/video/*`、`prompt/shared/*`；上列路径为当前真实路径。

## 4. 质量闸、错误处理与测试

- 统一质量闸（`kernel.visual`）：
  - 确定性：spec schema/闭集/引用形状；渲染产物查 PNG 解码、分辨率与画幅比（目标 1920×1080 或按画幅等比）、非空白/非纯色；render.mjs 回报布局框，文字溢出/裁切直接拒；主题令牌的对比度（正文 ≥4.5:1、大字 ≥3:1）与字号；所有数字、单位、步骤逐项有 `refs`，引用的 claim/fact/evidence 必须在冻结账本存在且数值一致——结构化图没有绑定不收。
  - 语义：程序化图进候选后与检索图、生图共用现有审校——图文审稿的 `image_findings`、视频的 `CreativeReview` 都要检查「这张图是否讲清所在段落/镜头的关系、是否误导读数」，不因代码绘制免审。
  - 修复：spec 校验或渲染失败，把具体原因回灌模型修 spec 一次（每阶段有界重试）；仍失败具名拒绝或按路由切备选路线，不静默换图、不吞异常；日志带 kind/template/refs/原因。
- 具名错误码（共享层打出，图文/视频阶段按现有 `article_*` / `creative_*` 语义包装）：
  - `visual_spec_invalid`：非法 kind/spec/路由覆盖/字段形状；
  - `visual_ref_invalid`：绑定缺失、引用不存在或数字与冻结账本不一致；
  - `visual_render_failed`：渲染进程失败/超时/产物缺失；
  - `visual_gate_failed`：裁切溢出、对比度字号、空白纯色、尺寸等硬闸不过。
- 测试：
  - Node 侧 `data/tools/visual`：`render.test.mjs`（模板出图确定性、SVG/PNG/manifest、坏 spec 报错）及模板快照。
  - Java 共享侧：`VisualSpecRegressionTest`、`VisualGateRegressionTest`（闭集、refs、数值一致、裁切/对比度、畸形拒绝）。
  - 图文线：`ArticleVisualRouteRegressionTest`（kind/route 映射、题材偏好、双路线回退边界、无绑定拒收）；扩 `ArticleVisualAuditRegressionTest` 覆盖程序化渲染检查。
  - 视频线：`VideoVisualAssetRegressionTest`（静态信息图资产进清单与溯源、失败回退现有 SceneSpec/HTML、未绑定数字被拒）。
  - 合并前跑 `script/bin/guard-tests.sh`；不跑无关全量。

## 5. 对照实验、生图模型准入与分期

### 5.1 A/B/C 对照实验

- 同一组冻结输入（脚本、分镜、证据包），覆盖三类题材：数据类、知识类、叙事/人物类，建议各 2 组共 6 组；题目先从现有评测集/四题材验收里定，冻结后中途不换题。
- 每组三版走完整流水线与全部闸：
  - A 纯代码绘图（结构化图与概念插画全由共享渲染器产出）；
  - B 纯生图（现有默认链，按 `quality.score` 排序）；
  - C 混合（题材默认 + 逐图路由）。
- 指标看整片而非单图：第一眼视觉吸引力、画面艺术表现力、跨段/跨镜视觉一致性、信息表达准确性、视频动画流畅度、生成耗时与成本、修改/返工成本；审片模型打分 + 小样本人工盲评（产物不标 A/B/C）。结果落一份评估报告（含分数表与产物路径），不新增表。
- 实验中若结构化题 A/C 不输 B，或某生图模型稳定垫底/返工成本高，作为准入与移出的依据。

### 5.2 生图模型准入与默认链

- 模型 JSON 的 `quality.score` 记录实验测量（`measuredAt`）；配置增 `illustration-min-quality-score`（数值由实验结果定，设计不拍死）与可选显式名单。
- 不过线的模型：默认 `enabled=false` 或从 `illustration-models` 默认链移除，只在显式指定/对照实验可用；`IllustrationSource` 先过滤准入线再按质量分排序，跳过要记日志（模型 id、分数、门槛）。
- 架构文档写明原则：**不追求 AI 生成率，追求最终作品质量**；默认优先程序化绘图处理结构化视觉，图像资产按需用真实图库或过线生图。

### 5.3 分期

- **P3a 共享基座**：`data/tools/visual` 模板/组件/主题/渲染与自检 + `domain.visual` 契约 + `kernel.visual` 渲染调用/闸/溯源 + 单测。
- **P3b 图文接入**：`visual_kind`/`visual_route` 策划契约与校验、`ArticleVisuals` 路由分流、代码类出图与审计、双路线回退、`assets.json` 溯源、提示词。
- **P3c 视频接入**：镜头静态视觉资产声明、`kernel.visual` 出图登记、审片与回退、提示词。
- **P3d 对照实验与模型准入**：A/B/C、评估报告、`illustration-min-quality-score` 与默认链移出。

## 6. 关联文档

- [花叔视觉方法借鉴设计](2026-12-17-huashu-visual-methods-borrowing-design.md)（P0–P2 已落，P3 由本文细化）
- [图文读者价值计划](2026-12-14-article-line-reader-value-plan.md)（P6 信息图原进入条件）
- [两条业务线目标架构](../architecture/2026-12-11-two-line-architecture.md)
- [AI 插画图源](2026-12-15-ai-illustration-source.md)
- [文章线图源插件机制与授权闸](2026-12-15-article-image-source-provider.md)

## 7. P3a–P3d 落地记录（2026-12-17，未提交）

- **P3a 共享基座**：`domain.visual` 6 个契约类型；`kernel.visual` 的 `VisualSpecs` / `VisualThemes` / `VisualRenderer` / `VisualGate`；`data/tools/visual/render.mjs` + 5 套主题（`themes/*.json`）+ 7 个模板（chart / comparison / process / timeline / diagram / knowledge_card / concept_illustration）+ `render.test.mjs`。栅格化复用现有 `puppeteer-core` 驱动本机 Chrome/Edge（可用 `HERON_CHROME` 等覆盖），中文字体用仓库 `data/fonts/NotoSansSC-Regular.otf`，无新增 npm 依赖。
- **P3b 图文接入**：`ArticlePlanner` 增 `visual_kind` 闭集回填与 `visual_route` 越权/主题校验；`ArticleVisualContract` 负责题材/格式默认、spec 构造、`numbersByRef` 绑定与双路线顺序；`VisualImageSource` 缓存并包装程序化产物为 `programmatic` 候选；`ArticleVisuals` 按 code/generate/search 分流（结构化只 code、失败具名不回落；概念插画可 code↔generate 互切，双失败才降级检索）；`assets.json` 写实际路线与 `VisualProvenance`；`plan.md` / `plan-repair.md` / `editorial-review-core.md` 更新契约。
- **P3c 视频接入**：`ShotPlan.visualSpec` 可选字段（旧构造器保留），`CreativeDirector` 归一嵌套/扁平声明；`ShotVisualAssets` 渲染 + `VisualGate` + 落盘 `composition/shots/assets/visual/<shotId>/` 与候选 staging；`CreativeShotProduction` / `CreativeScenes` / `VideoDirectorExecutionStage` / `VideoDeliveryOrchestrator` 接入可选 `VisualRenderer` 与 `asset-manifest.visualAssets` / `SceneManifest.assetIds`；任何失败只 WARN 回退现有 SceneSpec/HTML 路径；`storyboard.md` / `storyboard-repair.md` / `shot-director.md` 更新声明规则。
- **P3d 准入与实验骨架**：`ArticleAutoProperties.illustrationMinQualityScore` 默认 60（`application-dev.yml` 可用 `HERON_ARTICLE_ILLUSTRATION_MIN_QUALITY_SCORE` 覆盖），`ModelRegistry.admittedChain` 过滤缺失/低于门槛/未启用模型并逐条 WARN，`IllustrationSource` 改用过滤后的链（`VERSION` 升至 `article-illustration/3`）；A/B/C 对照实验报告骨架见 [p3-visual-route-comparison](2026-12-17-p3-visual-route-comparison.md)（**实验未运行**，无实测分数）。
- **已验证（2026-12-17）**：`node --test data/tools/visual/render.test.mjs` 20/20；`VisualSpecRegressionTest` 6、`VisualGateRegressionTest` 11、`VisualRendererRegressionTest` 4、`ArticleVisualRouteRegressionTest` 10、`ArticleAutoContentTest` 77、`ArticleVisualAuditRegressionTest` 7、`ArticleVisualDirectionRegressionTest` 10、`PromptGoldenContractTest` 20、`VideoVisualAssetRegressionTest` 8、`CreativeDirectorTest` 19、`CreativeReviewTest` 15、`CreativeOpeningTest` 8、`ShotAcceptanceWiringTest` 4、`IllustrationModelAdmissionRegressionTest` 4、`IllustrationSourceTest` 9、`ModelRegistryTest` 15、`PackageBoundaryTest` 15 全部 0 失败；`script/bin/guard-tests.sh` 112/112 通过。
- **未验证 / 待续**：真实 LLM 全流程端到端（plan→draft→visual→audit 与视频分镜→渲染）未跑；视频镜头的真实 HyperFrames 渲染与静态图引用版式未端到端验证；A/B/C 对照实验未运行（门槛 60 为初值）；未跑真实 Redis 跨进程缓存恢复；未提交 git。
