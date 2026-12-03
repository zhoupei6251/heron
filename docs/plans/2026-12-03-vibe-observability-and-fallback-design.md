# Vibe 创作链可观测与回落治理设计

> 2026-12-03 · 状态：已确认（分节评审通过）· 承接 [对象级组件库扩容](2026-12-03-vibe-component-library-design.md)

## 目标

本轮只做两件事：让每一次 Vibe 出片的回落可归因、审片可复核；把质量基线从「带红运行」拉回「默认绿」。生产平台与 DAG 改造属于另一个对话，本设计不碰。

成功标准（本轮不跑真模型）：

- 一份只读产物生成的镜头决策审计报告，能回答「哪条闸 + 哪段输入 + 为什么拒」。
- golden 登记表能直接抄报告值填「声明式占比」「回落归因」。
- 目标测试集不新增红测，已知红测修好。

## 并行避让边界

以下文件在另一个对话的 DAG/开场拆分改造手里，本轮只读、不改：

`ProductionRunner`、`VideoLanePipelines`、`NewsProductionPipeline`、`ProductionArtifactService`、`CreativeScenes`、`CreativeContracts`、`QualityReviewer`、`CreativeDirector`、`CreativeReview`、`VibeStageOrchestrator` 及新增 DAG 类。

本轮允许写：`CreativeSceneSpec`、`creative-scene.js`、`data/tools/benchmark` 新文件、`docs/`。审计所需字段若在现有产物里拿不到，先停下列冲突，不抢改运行时。

## 交付 1：镜头决策审计

新增 `data/tools/benchmark/collect-decisions.mjs`，从验收产物目录只读生成 `shot-decisions.json`。

### 输入

| 文件 | 取什么 |
| --- | --- |
| `storyboard.json` | 镜头列表、时间窗、caption、world、visualMethod、`scene` 是否绑定 |
| `shots/<shotId>.manifest.json` | `implementation`（SCENE_SPEC / HTML）、`components`、`attempt`、状态 |
| `shots/<shotId>.review.json` | 终审 `verdict`、分数、维度、findings、`repairTargets` |
| `scene-gaps.json` | 回落原因与最后一轮审片意见 |

### 输出

```json
{
  "film": {
    "shots": 12, "declared": 10, "html": 2,
    "fallbackRate": "2/12", "declaredShare": "10/12",
    "verdicts": { "PASS": 12 },
    "components": { "balance": 3, "proportion": 1 }
  },
  "shots": [{
    "shotId": "s1", "startMs": 0, "endMs": 6000,
    "caption": "…", "world": "w1", "visualMethod": "并排比",
    "declared": true, "implementation": "SCENE_SPEC",
    "components": ["balance", "load_right"], "attempt": 2,
    "verdict": "PASS", "score": 84, "failedDimensions": [],
    "findings": [], "repairTargets": [], "gap": null
  }]
}
```

### 行为与容错

- `collectDecisions(dir)` 导出函数，CLI 薄壳：`node collect-decisions.mjs <composition-dir>`；stdout 打一行摘要。
- manifest 缺失记 `implementation: unknown`；review 缺失记 `verdict: unknown`；gap 缺失记 `null`；单文件坏掉不让整份报告失败。
- 只覆盖每镜终审。中间失败轮次的 `QualityReport` 目前只在运行时内存与日志里；等 DAG 运行时有稳定落盘点再接入，报告不假装有。
- 测试：`collect-decisions.test.mjs` 在临时目录写 fixture，覆盖声明式通过、`no_scene` 回落、`repair_failed` 回落、缺文件降级。

## 交付 2：回落治理闭环

按缺口原因分三桶：

| 缺口形态 | 判断 | 动作 |
| --- | --- | --- |
| `no_scene` + 现有组件本可表达 | 导演没选对组件或没写场景 | 改选型提示，不扩库 |
| `no_scene` + 母题确实无组件 | 审片意见点名一个现有图元画不出的关系 | 进组件候选队列 |
| `repair_failed` | 重出仍不成立，多为契约/归一化/画法问题 | 先查拒绝理由与意见，不轻易加组件 |

组件候选队列写在 `docs/architecture/creative-scene-components.md`，字段：母题、证据（哪支队/哪几镜/审片原话）、频次、状态（observed / implementing / rejected）。准入不放宽：需要专属动作或参数、且跨镜画法一致；同一母题至少跨两支片或三镜出现才实现。

本轮唯一回落侧改动：`componentPrompt()` 末尾加一句选型速查——对比/构成优先 `PROPORTION`，进程/节点优先 `TIMELINE`，取舍/失衡优先 `BALANCE`；都表达不了才退回通用图元组合。只改 `CreativeSceneSpec`，措辞用「优先」不用「必须」。

下一批组件（PYRAMID / FUNNEL / CYCLE / GAUGE 等）不在本轮实现，等第一份 `shot-decisions.json` 的频次证据再排。

## 交付 3：质量基线

- 修 `NewsMetricAttributionMappingTest.readsEveryAttributeOfDataBoardVideo`：它在 HEAD 也红，属于数据看板线归因路径，留着会污染统一测试基线。先按测试里的真实构造器追根因，再改最小面。
- `CreativeSceneSpec` 守护测试补一条：`componentPrompt()` 含三个组件的选型速查。
- 默认 Node 测试集：`node --test data/tools/benchmark/*.test.mjs` 必须全绿。

## 测试与验收

- Node：新增审计 fixture 测试；现有天平、比例条、时间线测试保持。
- Java：目标模块测试不作为本轮硬门（并行对话在改同模块，避免假红）；本轮涉及的 `CreativeSceneSpec` 与归因测试单独跑绿。
- 验收：用一份已有验收产物目录（`data/it-render/work/vibe_video/8000/a1-<UUID>/`）跑审计脚本，核对镜头数、声明式/HTML 计数与 manifest 一致，回落镜带 `gap` 原因，缺文件降级不炸。
- golden 登记表新增「声明式占比」「回落归因」两列；回落率是否下降留到统一真跑验证。
- 文档同步：`creative-scene-components.md` 加候选表与选型速查说明；`golden-video-benchmark.md` 加两列。

## 实施顺序

1. `collect-decisions.mjs` + fixture 测试（先量得准）。
2. `componentPrompt()` 选型速查 + 守护断言（低风险回落侧改动）。
3. 组件候选表与 golden 两列接入。
4. 修归因红测。
5. 用现有产物目录跑一遍报告，核对字段。
6. 设计文档提交。

## 风险与未决

- 新版 DAG 流程下 `storyboard.json` 的路径与字段名是否不变，实施前拿真实验收目录跑一遍再定字段。
- `manifest/review` 是 Artifact 包装（内容在 `body`），并行对话若调整包装结构，解析器必须按 fixture 报错，不能静默归 unknown。
- 选型速查可能让导演在不适用的母题上硬套组件；缓解是「优先」措辞，并用下一次真跑报告看采用率与审片通过率。
- `NewsMetricAttributionMappingTest` 的红因可能是 `NewsProductionDomain.selectionNode` 少写 `dataSourceKey`，也可能是归因读路径改名，修前先追构造器。
