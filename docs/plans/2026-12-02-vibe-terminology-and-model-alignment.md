# Vibe 单线：术语与模型对齐（代码 / 表结构 / 规范）

状态：2026-12-02 定稿（与 [Vibe 单线业务设计](2026-12-02-vibe-single-line-business-design.md) 配套）。
**本文不立即改库表列名**；先统一叫法，再分阶段收敛实现，避免 Flyway 与冻结快照大面积断裂。

## 1. 为什么要单独写这一份

业务已定「只有一条 Vibe 产品线」，但仓库里仍有三套并列词汇：

| 词汇族 | 典型出现位置 | 读者容易理解成 |
| --- | --- | --- |
| **业务线 / line** | `EditorialSelection.line`、`ProductionBizType`、UI「业务线」 | 多条产品 |
| **kind** | 冻结快照 `input_snapshot.kind`、`article` / `data_board` | 又一条产线，或「写文章」 |
| **lane / biz_type** | `heron_production_*`、`vibe_video`、队列锁 | 调度队列 vs 内容来源混淆 |

后期维护困难点：**改注释/UI 用一套词，改枚举/表用另一套词，冻结 JSON 里还有第三套。** 本文给出「一个词只对应一层」的映射表与迁移动作。

## 2. 官方三层术语（以后文档、注释、UI 优先用）

| 官方中文 | 官方英文（代码内新符号优先） | 含义 | 不是什么 |
| --- | --- | --- | --- |
| **产品线** | product | 对外只有 **Vibe 知识视频**（+ 原型工坊另计） | 不是 `data_board` |
| **证据来源** | evidence source | 新闻 / 数据集 / 趋势 / 知识包等取证与闸 | 不是独立 Pipeline 产品 |
| **执行队列** | worker queue / scheduling lane | Worker 轮询与并发槽（`heron_production_lane`） | 不是栏目、不是表达方式 |
| **表达方式** | expression | 看板、大数字、动画等导演选用 | 不进 `ProductionBizType` |
| **制作单** | production brief | 制片 → 导演交接（问题、证据、必讲项、表达约束） | 不是 `EditorialStory` 全文 |

**冻结快照里保留的 legacy 键**（值不重命名，只改语义说明）：

| 键 | 对齐后的含义 | 值域（不变） |
| --- | --- | --- |
| `kind` | **证据快照形状**（决定取证与闸集） | `article`, `data_board`, `trend`, `knowledge_explainer` |
| `sourceType` | **证据渠道**（Vibe 冻结必填） | `news`, `dataset`, `trend`, `knowledge_pack`, … |
| `creativeMode` | **走创意引擎**（非旧模板导演） | 与 `CreativeDirector.MODE` 一致 |
| `selection.line` | **编辑选题时的来源偏好**（历史键名 `line`） | `DATA_BOARD`, `NEWS_EXPLAINER`, … |

> **命名坑（写入 CLAUDE.md / 业务规格）**：`kind=article` = 文稿证据驱动，**不是**「文章产品」；`data_board` = 数据证据，**不是**「看板产品线」。

## 3. 现有代码与表：读法对照表

### 3.1 Java 枚举 `ProductionBizType`

| 枚举值 | 新读法 | 角色 |
| --- | --- | --- |
| `vibe_video` | **默认执行队列**（创意引擎） | `admissionLane(creativeEnabled)` 新任务调度目标；`pipelineBean=vibeVideoPipeline` |
| `news_explainer` | 证据来源 **新闻/文稿** +（旧）独立队列 | 提交时 `bizType`；冻结后 worker 常为 `vibe_video` |
| `data_board` | 证据来源 **数据** | 同上 |
| `trend_insight` | 证据来源 **趋势** | 同上 |
| `knowledge_explainer` | 证据来源 **知识包** | 同上 |
| `music_video` | **非 Vibe** 的独立产品线占位 | 与本文无关，保持独立 |

**原则**：`bizType` on **task** = 当时 worker 用哪条队列；`bizType` on **submit** = 用户选的证据来源（将逐步弱化，见 §5）。

### 3.2 冻结与领域对象

| 位置 | 现状字段 | 对齐后注释/UI |
| --- | --- | --- |
| `EditorialSelection` | `line` | 改名为 **证据来源偏好**（Java 可保留字段名 `line`，JavaDoc/前端改文案） |
| `NewsProductionDomain.reserve` | `kind`, `sourceType`, `creativeMode` | Vibe 冻结三元组：形状 + 渠道 + 引擎 |
| `ProductionRunVo.bizType` | 运行中队列类型 | 展示时：队列 `vibe_video` + 标签「来源：数据」 |
| `HeronProductionLane` | PK `biz_type` | 表注释改为 **执行队列**，非产品线 |

### 3.3 数据库（Flyway 已存在，不重命名列）

| 表 / 列 | 物理名保留 | 逻辑含义 |
| --- | --- | --- |
| `heron_production_task.biz_type` | 是 | 任务绑定的 **执行队列** |
| `heron_production_lane.biz_type` | 是 | Worker 槽位主键 |
| `heron_video_version.input_snapshot` | 是 | 含 `kind` + 可选 `productionBrief` |
| `heron_news_candidate.source_kind` | 是 | 候选来源标签，与 `kind` 对齐，不是产线 |

**禁止**：为「表达方式」新增 `biz_type` 枚举行或 `kind` 值（与业务设计 §10 一致）。

### 3.4 前端 heron-ui

| 现状 | 目标 |
| --- | --- |
| 筛选项「业务线」并列六种 `bizType` | 主筛：**产品线 = Vibe**；次筛：**证据来源**（映射自 `kind` 或 task+快照） |
| `task-state.ts` 中文「文稿解说线」 | 「新闻证据」或「文稿证据」 |
| `analytics/buckets` `line` / `kind` | 维度改名 **证据来源**；`vibe_video` 单独维度 **执行队列**（可选） |

## 4. 新增概念：制作单在模型中的位置

不落新表亦可；**推荐冻结快照增量**（schema 小版本）：

```json
"productionBrief": {
  "question": "...",
  "evidence": [{ "ref": "...", "status": "ready|pending" }],
  "mustExplain": ["..."],
  "expressionHints": { "preference": "...", "constraints": ["..."] }
}
```

- **写入时机**：制片 Agent 完成（或人工确认题目）后，与 `editorial` / `selection` 同批冻结。
- **闸**：`pending` 证据非空 → 任务状态 `blocked`，不调用导演。
- **与现有对象**：`EditorialStory` = 策划叙事；`productionBrief` = 开拍契约（更短、可机读）。

`FrozenContext.SCHEMA` 升级策略：新字段可选；**已实现**：创意冻结路径写入 `productionBrief`（`ProductionBrief` + `NewsProductionDomain#productionBriefFrozen`）。

## 5. 分阶段收敛（推荐顺序）

### Phase A — 零破坏：术语与展示（1–2 天）

- [x] 更新 [CLAUDE.md](../CLAUDE.md)、[业务规格](2026-10-29-heron-business-spec.md) §3 开篇：Vibe 单线 + 本对照表链。
- [x] Java **JavaDoc / 接口说明**（核心 Controller/枚举/管道；运行时异常文案 `news_line_conflict` 等未动）。
- [x] heron-ui：生产/发布/分析页 label；**API 字段名未改**。
- [x] `ProductionCapabilityVo`：对外描述 Vibe + 音乐视频执行能力。

### Phase B — 提交语义：单一产品与来源标签（中等）

- [x] `ProductionSubmitBo`：提交方传**证据来源**枚举，`admissionLane` 映射 `vibe_video`；禁止直提 `vibe_video`（`ProductionServiceImpl.validate`）。UI 仍可选证据来源 + 作品。
- [x] 任务列表 API 增加 **`evidenceSource`**（`input_snapshot.kind`）；**未加** `workerQueue`（与 `bizType` 同义，避免重复字段）。
- [x] `EditorialSelection`：`line` = 证据来源偏好（Phase A JavaDoc）。

### Phase C — 队列与执行器排空（与创意引擎开关联动）

- [x] `creative-engine-enabled=true` 时新任务经 `admissionLane` **仅**入 `vibe_video`；`VideoLanePipelines` 作 **Source Adapter**（见类 JavaDoc）。
- [ ] 旧队列：`ProductionRunner` 仍轮询四条 legacy 队列直至在途清空；新入队已在提交侧阻断。Bean 别名待排空后删除。
- [x] **不删** `kind` 四值；删的是并列产品线叙事（Phase A/B）。

### Phase D — 可选物理重命名（仅当 Phase C 稳定后）

| 候选 | 风险 | 建议 | 状态 |
| --- | --- | --- | --- |
| 列 `biz_type` → `worker_queue` | 全库 + 报表 | **暂缓**；用 VO 字段别名即可 | 未做 |
| 枚举拆 `EvidenceSource` + `WorkerQueue` | 大重构 | **暂缓**；`ProductionBizType` 保留 | 未做 |
| `selection.line` → `evidenceSource` JSON 键 | 冻结历史 | **已双写** `line` + `evidenceSource`；`kindOfLine` 读新键优先 | ✅ |
| API `workerQueue` 别名 | 低 | **已加** `ProductionTaskVo.workerQueue` = `bizType`；前端 types 同步 | ✅ |

## 6. 设计规范检查清单（PR 自检）

新增或修改生产相关代码时：

1. 注释里是否误写「××线」指产品？应写 **证据来源** 或 **栏目/选题**。
2. 是否在 `ProductionBizType` 新增值表达「看板风格」？**拒绝**，放导演/配方卡。
3. API 是否把 `kind=article` 暴露为「文章」？**改为「文稿证据」**。
4. 冻结 JSON 是否同时写清 `sourceType` + `kind`（Vibe 路径）？
5. 表迁移是否只加可选 JSON 字段、不删旧枚举？

## 7. 与栏目 / Column 的关系

**Column**（全球数据图鉴等）= **选题分类 / 运营标签**，挂在数据类选题上，**不是** `ProductionBizType`，也不是 `kind` 的并列兄弟。规格与 UI 表述为：「栏目 → 帮你在同一 Vibe 产品里找数据类选题」。

## 8. 文档索引

| 文档 | 职责 |
| --- | --- |
| [2026-12-02-vibe-single-line-business-design.md](2026-12-02-vibe-single-line-business-design.md) | 产品与流程 |
| **本文** | 代码/表/前端命名对齐与迁移 |
| [creative-engine-baseline.md](../architecture/creative-engine-baseline.md) | 技术验收与引擎行为 |
| [2026-10-29-heron-business-spec.md](2026-10-29-heron-business-spec.md) | 闸与角色（待 Phase A 修订） |
