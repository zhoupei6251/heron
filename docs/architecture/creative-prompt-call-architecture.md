# Vibe 视频线：提示词与调用架构（2026-12-11）

关联：[创意引擎基线](creative-engine-baseline.md)、[单线业务设计](../plans/2026-12-02-vibe-single-line-business-design.md)、[学习索引](../learning/agent-skills/README.md)、[Prompt Inventory](../prompt-engineering/prompt-inventory.md)。

## 1. 结论

最近一轮真跑（第 12 轮，2026-12-02，数学、心理、历史、经济、AI 五题材）**五条都停在 s1/s2**。问题不在某一份提示词写得差，而是三处调用架构叠加：

1. **拍的人和审的人不看同一张单**：主体多大算够、停多久算静止、首镜要演到哪一步，分镜、声明式场景、镜头导演和审片各有一套说法。
2. **镜头导演被告知了不存在的程序闸**：提示词写着“程序按面积 ≥18% 判主体”“ΔE ≤18 判漂移”，这些只在旧新闻链路执行；创意链路实际只查时长、黑场、超过 3 秒的静止和开场版式。
3. **返工协议松散**：历轮意见原样拼接、不分先后；返工轮没有“先交付”的约束，Agent 可以把全部迭代花在读卡上。

本轮把这三处收口：新增《镜头验收单》作为单镜合格的唯一口径，四个生成与审片 system 统一拼接；审片里的逐题补丁收成规则和判例。事实闸、审片分数门槛和硬伤定义都没有放宽。

## 2. 证据：第 12 轮失败归类

| 题材 | 停在 | 审片主诉 | 根因 | 本轮对策 |
|---|---|---|---|---|
| 经济 | 开场组审 | s1 账户卡与币环远小于画面一半；s2 像静态配图；s3 回路画法与母题不符 | 主体尺度口径不一，单镜审过、组审又打回；母题 geometry 只有形容词 | 验收单 A1 同时进入生成与审片；visual 的 geometry 写宽高比与相对尺寸 |
| 心理 | s2 第 4 次 | 天平只占局部，四次返工都是“主体过小” | 声明式契约的“任一实体一边 ≥50”可以由底板满足 | 场景契约只认被动作作用的实体 |
| AI | s1 第 4 次 | 600ms 后到 3600ms 几乎不变，末两帧重合；方块 4:1，偏离“扁平近方形” | 导演被要求“结果停住”，审片却把未声明的停留判成静止；母题几何是形容词 | A4：未声明停住不超过 1.2 秒，长停留在分镜里声明；geometry 写比例 |
| 数学 | s1 第 4 次 | 层缝、刻度都成立，但“超过地月距离”没出现 | 首镜字幕带着钩子终局，审片按字幕要求首镜演完；findings 混入合格项 | 字幕可先说结论，画面只对本镜 actions 负责；「看到」只写缺陷 |
| 历史 | s1 第 4 次 | 镜头 Agent 未交付代码 | 返工轮读了 4 张卡，输入涨到约 11.5 万 token，6 轮迭代用尽 | 返工轮第一次工具调用就是 `write_shot_html`，交付后再按需读卡 |

另：第 10–12 轮日志里，声明式场景作为首轮候选 16 次只过 1 次，HTML 返工的通过率明显更高。本轮不改这条路由，留作 P1 由数据决定。

## 3. 调用链

```
制片：来源 lane（选题 → 脚本 → 编辑/证据审）→ brief / evidence 冻结 KnowledgeBrief
导演：narrative → visual → music（实测）→ storyboard ⇄ storyboard-repair → scene-plan
镜头（逐镜）：编译声明式 / 镜头 Agent 写 HTML → 渲染 → 程序检查 → 单镜审片 → 返工意见
开场 12s：AttentionContract → 版式闸 → 组审 → 定点返工
后段：2 槽并行 → 整片审片 → 定点返工 ≤2 轮 → 定稿（CREATION_COMPLETE ≠ PUBLISH_ELIGIBLE）
```

| 调用 | system 组成（本轮后） | 职责边界 |
|---|---|---|
| `creative-narrative` | `creative/narrative.md` | 语法、钩子、叙事拍；首帧承诺要能在首镜开头拍出，终局留给 revelation |
| `creative-visual` | `creative/visual.md` | 世界与母题；geometry 写宽高比、相对尺寸、基线或锚点、连接方式 |
| `creative-storyboard` | `creative/storyboard.md` + 验收单 | composition 首句写主体与尺度；超过 1.2 秒的停留声明「停住：」 |
| `creative-scene-plan` | `scene-plan.md` + 组件目录 + `scene-rules.md` + 验收单 | 主体实体就是被动作作用的实体 |
| 镜头 Agent | `shot-director.md` + 验收单 | 首轮最迟第 4 次工具调用交付第一版；返工先交付、后细修 |
| `creative-qa`（shot / shot-group / opening / full-film） | `review/creative-review.md` + 验收单 | 按范围审；只有三种硬伤；按 actions 声明判，不按字幕终局或偏好判 |

### 3.1 一张单，多处消费

`prompt/video/contracts/shot-acceptance.md` 定义 A1–A6：主体尺度、可见事件、结束状态、停留与静止、镜内文字、连续性。拼接点只有三处：`CreativeDirector.storyboard()` / `scenePlan()`、`ShotDirectorAgent.systemPrompt()`、`QualityReviewer.CREATIVE_REVIEW_SYSTEM`。`PromptGoldenContractTest.shotAcceptanceIsTheSharedShotStandard` 守住四份提示词都引用它、镜头导演不再声称创意链路不执行的阈值；`ShotAcceptanceWiringTest`、`CreativeReviewSystemTest`、`ShotDirectorSystemPromptTest` 守住拼接。

### 3.2 返工协议

- 返工意见：最近一次放最前并声明以它为准；更早的意见去重后最多带 3 条，只用来防止改回旧问题（`CreativeScenes.reworkNotes`）。
- 有上一版可改时，目标里追加“第一次工具调用就用 `write_shot_html` 交付修改稿，交付后再按需读卡”；上一轮未交付时仍禁止再读卡。普通返工不禁止读卡，只要求先交付。
- 返工素材的说明从“上一版已过单镜审查的 HTML”改为“实际渲染过的 HTML”——单镜循环里的上一版恰恰没过。

### 3.3 程序检查

- 已在执行：成片时长 ±1 帧、黑场、静止超过 3 秒；开场版式闸。
- 本轮新增：单镜版式检查结果**只记录、不拦截**（日志关键字 `创意镜头版式检查未过（仅记录）`）。开场已按它卡住，单镜要不要卡，先看真跑的误报率。

## 4. 下一步（未做，按数据决定）

| 编号 | 做什么 | 依据与前置 | 验收 |
|---|---|---|---|
| P1-a | 声明式场景从“首轮候选”改为“交给 Agent 的草稿” | 首轮 16 次只过 1 次；先在新验收单下复跑一轮确认 | 首镜平均尝试次数下降，母题漂移不增加 |
| P1-b | 单镜版式检查由记录改为拦截 | 新日志里的误报率 | 误报率低于 10% 再开 |
| P1-c | 主体尺寸实测：HTML 约定 `data-role="subject"`，渲染侧量外框，审片输入带实测值 | A1 目前仍靠审片目测 | 审片的“主体过小”与实测一致 |
| P2-a | 母题定稿：首个通过镜头的母题 DOM/SVG 抽出，后续镜头复用 | 跨镜漂移目前只能靠文字描述约束 | 同一母题的跨镜漂移意见归零 |
| P2-b | ShotPlan 增加结构化 `subject` / `endState` / `holdMs` | 目前靠 composition 首句与「停住：」约定 | 契约可以机器校验 |

## 5. 不做

- 不再为单个题材往审片里加例外条款。新题材误判时，先查分镜有没有声明，再决定要不要泛化成验收单规则。
- 不放宽审片分数门槛、硬伤定义或事实闸。
- 不改上游选题与脚本提示词：五题材的失败都发生在镜头层，没有一条落在证据或事实上。

## 6. 下次真跑看什么

同五题材复跑，与第 12 轮对比：首镜通过所需尝试次数、“主体过小”与“画面静止”出现次数、Agent 未交付次数、开场组审通过率、单镜与组审结论相反的次数。这些指标改善才算改造有效；单测通过只证明契约与接线正确。
