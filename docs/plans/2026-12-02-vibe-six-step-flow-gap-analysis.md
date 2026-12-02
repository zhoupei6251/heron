# Vibe 六步流 × Heron 核心流程差距分析

状态：2026-12-02 brainstorm 定调（分析文档，不改代码）。输入：外部「Vibe 知识大赏 6 步流」工作流（搜知识点→分幕口播文案→可商用图→3 套画风选+卡点分镜→校验分镜→10 秒样片确认再做全片，每步等确认）。关联：[Vibe 单线业务设计](2026-12-02-vibe-single-line-business-design.md)、[vibe-knowledge-film 学习笔记](2026-12-02-vibe-knowledge-film-study.md)、[审片-返工闭环](2026-12-02-vibe-review-repair-loop.md)。

## 1. 结论

六步流与 heron 核心流程**主干同构**（证据→文案→分镜→校验→样片→全片），差距分四类：

1. **已覆盖**：搜知识验出处、校验分镜、卡点节拍、无重叠出框——现有闸全接得住。
2. **按需能力**：口播、素材图不是「有没有」，是**按内容需要开关**；口播开关已有，素材图未落地。
3. **画风自动选**：不渲染 N 套给人挑；导演 Agent 从候选卡按制作单约束选一套并写理由。
4. **不采纳**：每步等人工确认。流程内全程自动续做，人只守发布闸（§3.10 不变）。

## 2. 六步逐条对照

| 步 | 6 步流 | heron 现状 | 判定 |
| --- | --- | --- | --- |
| 1 搜知识点验出处 | 检索并验证来源 | Vibe 冻结时写入 `productionBrief`；任一条 evidence `status=pending` 抛 `brief_evidence_pending` 拒冻结开拍（`NewsProductionDomain`）；各 `sourceType` 在写稿/数据集路径另有出处字段闸 | ✅ 已覆盖 |
| 2 改分幕口播文案 | 分幕口语化文案 | 分镜 `caption`/字幕烧录 + 契约字数；默认 `NO_VOICE`（`CreativeDirector`）；`voiceRequired` 时 `audioMode=VOICE` 且 `narrationReason` 非空才过 `CreativeContracts.validate` | 🔶 按需（见 §4） |
| 3 配可商用图 | 可商用素材图 | 画面全部程序化渲染（声明式场景 / HTML + `heron-kit.js`），无外部素材 | 🔶 按需未落地（见 §4） |
| 4 出 3 套画风选 + 卡点分镜 | 多套画风任人选 | `recipeCards()`（`ShotRenderTools.candidates` + DB 货架）；导演 prompt 要求选 **3–5 张**参考卡 + VisualBible **2–5 个色彩世界**（对比度闸）；卡点：`BeatAnalysis` 出 bar/拍点 + `CreativeBeatCheck` 对成片切点硬闸 | 🔶 画风自动选（见 §3）；节拍 ✅ |
| 5 校验分镜 | 分镜事实准 | 契约硬校验（world / 字幕预算 / 三问）+ 遮字幕三问 + 静态检查 | ✅ 已覆盖 |
| 6 先出 10 秒样片确认再做全片 | 样片等人点继续 | `OPENING_MS=12000`：`produce()` 先过开场镜头→`reviewOpening`→PASS/REPAIR 点名重拍（最多 10 轮）后**并行**拍 tail；非人等闸 | ⚠️ 不采纳「等确认」（见 §5）；时长不改 |

## 3. 画风怎么搞

现状：`RecipeCard` 候选卡（`CreativeContracts` 内，`ShotRenderTools.candidates()` 出带摘要的候选清单）+ 色彩世界契约。选择权在导演 Agent，不是交互界面。

定调：

- **导演自动选一套**：按制作单 `expressionHints`（preference 可偏离、constraint 硬约束）从候选卡选，契约记录选择理由；偏好了有据可查。
- **不渲染 N 套并行给人挑**：无人值守形态下没有「人选」这一步；三套全渲是三倍渲染成本。
- **多样性演进（后续项，本期不做）**：需要探索空间时，出多套开场小样 → 开场审片自动裁决选优；仅当题材真的需要再立项。
- 「3 套」数字本身不是约定，候选卡数量按题材给。

## 4. 按需能力：口播与素材

**口播（已有开关）**：基线仍是无旁白 + 字幕讲解；内容确实需要口播（复杂机制讲给听、口播更清楚）时，导演在创意契约写 `narrationReason` 开启。制作单可给 preference。不是术语差，是按需开关已存在。

**素材图（未落地，引入必须带闸）**：当前画面不使用外部素材。若按需引入（真实照片、新闻图、实拍资料）：

- 前置**授权闸**：素材必须有 license 字段（可商用 / 授权范围），无授权不开拍该镜。
- 屏上**出处闸**：沿用「来源：xxx」标注机制（数据板已有）。
- 素材走创意契约引用，**不开第二套渲染管线**。
- 本期不实现；等有真实题材需要时再立项。

## 5. 人工确认点：不采纳

六步流「每步等用户确认」与 heron 产品原则冲突，明确不采纳：

- 流程内（证据→文案→分镜→样片→全片）**全程自动续做**：开场 12 秒试片过机审即续做整片，不等人点「继续」。每一步的机审闸就是质量兜底。
- **发布闸不变**：沿用业务规格 §3.10——默认人工确认；自动模式须逐源开启 + 灰度准入。
- 若未来要人工介入点，开场试片是最自然的插入位置；当前不做。

## 6. avoid / check 逐条映射

| 外部约束 | heron 对应闸 |
| --- | --- |
| avoid：深色霓虹重 AI 风 | 色彩世界契约硬校验（未声明的 world 拒绝；镜头必须绑定已声明 world） |
| avoid：编无来源内容 | 证据闸 pending 阻断 + fact 审（数值/口径/来源不一致打回） |
| avoid：书面套话 | 文案契约口语化（字数/停留/一行放下） |
| check：知识点带来源 | 制作单 evidence；写稿/数据类另有 `source_url` 等字段（非 Vibe Brief 统一三字段） |
| check：文案口语化 | 文案契约 |
| check：图片标出处 | 素材引入时授权闸前置；数据类画面「来源：xxx」屏上标注已有 |
| check：分镜事实准、卡节拍 | 契约三问 + 世界换场落小节线；成片 `CreativeBeatCheck` 计划切点与 ffmpeg 实测对齐 |
| check：无文字重叠出框 | `text_occluded` / `content_overlap` 硬错误 + quality-review 版式审（spacing） |

## 7. 明确不做

- 不把 10 秒样片替换 12 秒开场闸（时长不迁移）。
- 不做「3 套画风全渲染给人挑」。
- 不为素材图新增渲染管线或图片素材源采购流程。
- 不在流程内新增任何人工确认点。

## 8. 代码核对（2026-12-02）

对 `dev` 工作区 Java 只读核对，**六步定调不变**；下列为表述与实现锚点修正。

| 主题 | 文档原表述 | 代码事实 |
| --- | --- | --- |
| 证据闸 | evidence 标 pending 阻断 | 冻结前 `ProductionBrief.hasPendingEvidence` → `brief_evidence_pending`（注释：冻结前拒绝，不占版本） |
| 口播 | `narrationReason` 可开 | `voiceRequired()` 为真才 `VOICE`；`validate` 要求 `narrationReason` 有字 |
| 画风 | 导演从候选卡选一套 | `CreativeDirector.plan(..., recipeCards(), ...)`；prompt 写「选 3–5 张」含 style-recipes；`expressionHints` 从 `inputJson.productionBrief` 读入 |
| 色彩世界 | 未声明 world 拒绝 | `validateVisual`：2–5 世界、每世界 3 色 #RRGGBB、fg/bg 对比度 ≥4.5:1；镜头 `shot.world` 须在 VisualBible 声明 |
| 素材 | 无外部素材 | `ShotPlan.assetRefs` 仅存契约字段，**无 license 校验实现**；新闻线 Agent 失败仍有确定性画面兜底（非 Vibe `produce` 主路径） |
| 开场 | 12 秒试片后续做 | `CreativeScenes.produce` 注释「首段 12 秒经审核通过后才投资剩余镜头」；tail 两线程池；`resume` 在 `NewsDirectorExecutionStage.creativeScenes` 固定 `false` |
| 卡点 | BeatAnalysis | BGM 低频包络峰 → `barStartsMs`；契约校验世界首次换场对齐小节线；混音后对 `creative-final.mp4` 跑 `CreativeBeatCheck` |
| 重叠 | 静态 + 版式审 | `shot-director.md` 硬错误 + `QualityReviewer` spacing/fact；开场另有 `requireOpeningLayout` |

**未改判定**：仍为「主干同构 + 口播/素材按需 + 画风自动选 + 不等人确认」。与六步流最大差仍是交互形态，不是缺闸。
