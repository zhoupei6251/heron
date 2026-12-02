# Vibe 成片质量三闸立项（冻结定位 / 事实对账 / 音画事件同步）

状态：2026-12-02 定稿（在六维收尾 + Recipe Runtime + Golden 基准合入后修订）。输入：三份抄作业笔记（[mg-styles-15](2026-12-02-mg-styles-15-study.md)、[vibe-knowledge](2026-12-02-vibe-knowledge-study.md)、[hypit 方法](2026-12-02-hypit-method-study.md)）与 [六维收尾设计](2026-12-02-vibe-creative-engine-six-dimensions-design.md)。关联：[画面信号闸已定稿口径](2026-11-23-video-signal-gate-design.md)、[Golden 登记册](../architecture/golden-video-benchmark.md)。

## 1. 结论

把抄作业发现收成 **三条增量闸**，不重复六维收尾已落地能力：

| 闸 | 一句话 | 与现网关系 |
| --- | --- | --- |
| **冻结定位** | 成片冻结段写入起止秒 + 涉及镜头，供审片/返工消费 | 不重复 `VideoSignalCheck`、不抬高阈值；不新增整片硬拒（黑场仍只拦致命黑场） |
| **事实对账** | 冻结后、渲染前：字幕/数字类 **主张** 必须能追到 `KnowledgeBrief` 证据链 | 不碰入口 `brief_evidence_pending`；不做 OCR 出口；动画中间值不算事实 |
| **音画事件同步** | 需要卡点的音效通过 **同一分镜事件索引** 与画面/声明式场景对齐 | 不引入 mg-styles 的 `cues.json` 第二时间轴；不宣称替代 `CreativeBeatCheck` 的硬切检测 |

**实施顺序**：冻结定位 → 音画事件同步 → 事实对账（Recipe `number-counter` 与滚动读数接口稳定后再硬拦数字）。

## 2. 已落地、本轮不重复

以下能力在 `dev` 已合入（`3d86c856c` / `8042f0bdb` / `80858771c` / `f1dc9f8f6` 等），立项 **只做接线或报告增强**，不平行造轮子：

- 叙事语法 `storyGrammarId`、输出规格 `outputProfileId`、`CreativeBrief` 校验（`CreativeContracts.validate`）。
- 八种画法 `visualMethod`、遮字幕三问审片、jev 仲裁 / `reflectFeedback` 返工诊断。
- 单镜：`VideoSignalCheck` + 黑场或冻结 >3s → `creative_scene_motion`（`CreativeScenes`）。
- 成片：致命黑场硬拦；冻结 **只记不拦**（[画面信号闸设计](2026-11-23-video-signal-gate-design.md)）。
- 审片：`QualityCriteria.pictureMotion` 读 `longestFreezeSeconds` / `longestBlackSeconds`。
- Recipe：`data/creative-knowledge/recipes/` 目录式五件套 + `verify-recipes.mjs`（帧间差、最长近静止）。
- 卡点：分镜 `VisualAction.beatAnchorRef` + `CreativeBeatCheck` 硬切/小节 **记录**；声明式 `CreativeSceneCompiler` 用 `shot.actions[event].timeMs`。
- 母题跨镜：`Motif` + `motifRefs`（≥2 镜）；与 hypit `continuityObjects` **方法对照** 在 trend-learn 笔记，不进本期 Java。
- Golden 登记册机制；真实跑批仍待密钥注入。

## 3. 闸一：冻结定位（成片）

### 3.1 问题

单镜过闸后，整片 `video_signal` 闸只有 `longestFreezeSeconds`，返工不知道 **哪一段、哪几镜**。上游笔记建议 >3s 创作返工、>10s 录制事故分流——heron **单镜已用 3s**，成片端不宜未经放量直接硬拦。

### 3.2 做法

1. **不**再跑 ffmpeg；复用 `NewsRenderStage.videoSignalGate` 已得到的 `VideoSignalCheck.Result`。
2. 在 `ProductionGate` 的 `measured` 中增加（示例键名）：
   - `freezeSpans[]`：`{ startSec, endSec, shotIds[] }`，按 `ShotPlan.startMs/endMs` 映射；
   - 保留现有 `freezeSpans` 计数、`longestFreezeSeconds`。
3. `QualityCriteria.pictureMotion`：证据中追加 **第一段冻结** 的起止（若有），理由可写「静止段 12.0–15.2s 涉及 s3、s4」。
4. `CreativeScenes.repairGroups` / 审片 `findings`：**消费**上述定位（P1：仅报告，不自动选镜）。

### 3.3 明确不做

- 不把成片冻结改为硬拒（与 2026-11-23 设计一致；有意静帧叙事保留）。
- 不用 >10s 自动判「录制事故重渲」——缺少独立「并行写坏 mp4」信号，易误杀长定格。

### 3.4 改动面

`NewsRenderStage`（measured 组装）、可选小工具 `Storyboard.freezeShotIds`；`QualityCriteria`；测试：`VideoSignalCheckTest` 已有解析，补映射单测。

### 3.5 验收

构造含 4s 冻结的 fake `Result` + 分镜表 → gate JSON 出现 `shotIds`；`mvn -pl ruoyi-modules/ruoyi-heron test` 相关类绿。

## 4. 闸三（先做）：音画事件同步

### 4.1 问题

画面：`CreativeSceneCompiler` 已将 `CreativeSceneSpec.actions[].event` 绑到 `shot.actions[event].timeMs`。音效：`NewsAudioStage.renderCreativeSound` 仍读 `SoundCuePlan.timeMs`，与 `beatAnchorRef` **不共享解析**。导演 `normalizeActions` 会去掉无效拍点引用；`normalizeCues` 只做窗内裁剪，**无**与动作/拍点/事件的统一。

mg-styles 的「cues.json 双读」在本仓库应落为：**扩展分镜契约**，而非新文件格式。

### 4.2 契约（最小）

在 `CreativeContracts` 扩展 `SoundCuePlan`（兼容旧 JSON）：

```
SoundCuePlan(
  Integer timeMs,           // 与 eventRef 二选一；都有时以解析后时刻为准
  String assetRef,
  Integer eventRef,         // 0-based，对应本镜 shot.actions 下标
  String beatAnchorRef      // 可选；与 VisualAction 同规则
)
```

校验（`validate` 内，渲染前）：

- `eventRef` 越界 → `creative_contract_invalid`。
- `beatAnchorRef` 存在但不在本镜拍点窗 → 同 VisualAction 规则拒绝（**禁止** sanitize 时静默置 null）。
- 解析规则与 `normalizeActions` 共用一处（抽 `CreativeDirector.resolveEventTime(shot, music, eventRef, beatAnchorRef, fallbackMs)`），sanitize 对 **明确要求同步** 的 cue（带了 eventRef 或 beatAnchorRef）调用同一函数。

混音：`renderCreativeSound` 使用 **解析后的绝对 timeMs**（shot.startMs + 相对或拍点对齐结果）。

声明式场景：现有 `event` → `timeMs` 链路不变；音效与同一 `event` 的 `VisualAction` 时刻差 ≤34ms（与拍点对齐容差一致）或在契约为「同 event」时强制相等。

### 4.3 明确不做

- 不新增 `cues.json` / 不 vendor mgaudio。
- 不新增「visual hits 对齐 audio onsets」的成片后仪器闸（成本高；先契约层保证）。
- `CreativeBeatCheck` 仍只负责硬切；downbeat 仍只记不拦。

### 4.4 改动面

`CreativeContracts`（record + validate）、`CreativeDirector`（normalize + 共享解析）、`NewsAudioStage`、`CreativeSceneCompiler`（可选：文档注释 event 与 cue 对齐）；`creative-engine-artifact.schema.json` 的 `soundCues`；`CreativeDirectorTest` / `CreativeContractsTest`。

### 4.5 验收

夹具：一镜两 action、cue 绑 `eventRef=1` → 混音入参时刻等于 `actions[1].timeMs`；非法 `eventRef=9` → validate 409。

## 5. 闸二：事实对账（渲染前）

### 5.1 问题

入口：`NewsProductionDomain` `brief_evidence_pending` 已拦证据不齐。缺口：**出口**——字幕/读数与 `KnowledgeBrief.Fact`/`Evidence` 无结构化对账（vibe-knowledge 的 facts/sources schema 是参考母本，已收录于 `reference-cards/vibe-knowledge/`）。

**冲突**：`number-counter` recipe 从 0 滚到终值；若凡数字必出处，会拦动画过程。**只拦「主张」终值**。

### 5.2 对象与规则

新增（或扩展）冻结产物字段 **`DisplayClaim`**（片级列表，来自导演或分镜汇总）：

| 字段 | 含义 |
| --- | --- |
| `claimId` | 稳定 id |
| `shotId` | 出现镜 |
| `kind` | `caption_number` / `caption_year` / `caption_quote` / `recipe_readout` |
| `literal` | 屏上主张文本或规范化数字（如 `47%`） |
| `factRefs` | 非空时必须 ⊆ `KnowledgeBrief.facts[].id` |
| `evidenceIds` | 可选，⊆ `Evidence.id`；由 fact 展开也可 |

硬校验（新步骤 `CreativeContracts.validateDisplayClaims`，在 `validate(knowledge,…,storyboard)` 之后）：

1. 每条 `displayClaims`：`factRefs` 非空且可解析；`literal` 非空。
2. **字幕年份**：延续现有 `YEAR` 正则 + `frozenKnowledge`，不重复造轮。
3. **字幕内明确数字**（可选 V1）：与 `facts` 中某条 `statement` 子串或规范化值一致；不一致 → 409 并带 `claimId`。
4. **`recipe_readout`**：仅当 `recipe.json` 声明 `qualityChecks` 含 `count_reaches_target` 且镜头 `recipeRefs` 命中时，要求 `inputSchema.to`（或冻结参数）对应一条 `DisplayClaim` + factRefs；**不要**求 `from` 有出处。
5. 自由 HTML / 未声明 recipe 参数的镜头：**无** `recipe_readout` 规则；仍依赖字幕与审片。

复用：`ProductionGates.storyGate` / `DatasetStoryContract.evidenceViolations` 的「路径解析」思路，但 Vibe 用 `Fact.id` 而非 dataset 路径。

### 5.3 明确不做

- OCR / `ocr.swift` 替代（Windows 无 Vision；审片层可后续另立项）。
- 不要求旁白句 ↔ quote 级对账（无旁白基线）。
- hypit / trend-learn 字段 (`continuityObjects` 等) **不并进**本期契约。

### 5.4 改动面

`CreativeContracts` + validate；`CreativeDirector.storyboard` 提示词要求输出 `displayClaims` 或从 caption 机抽候选（V1 可机抽年份+百分数）；`ShotRenderTools` recipe 元数据只读；测试：无 factRef 的 `47%` 被拒；`0→47` 滚动仅终值绑定 f1 通过。

### 5.5 验收

`CreativeContractsTest` 三例：缺引用、错误单位、recipe 终值绑定正确。

## 6. 提交切分

| 提交 | 范围 |
| --- | --- |
| `feat(heron)`: 成片冻结定位写 gate + 审片证据 | §3 |
| `feat(heron)`: SoundCue 事件/拍点解析与混音对齐 | §4 |
| `feat(heron)`: DisplayClaim 事实对账校验 | §5 |

每提交独立跑 `mvn -pl ruoyi-modules/ruoyi-heron -am test`（改 Java 模块）；不改 `verify-recipes` 阈值除非 Golden 登记有新数据支撑。

## 7. 风险与依赖

- **并行会话**：实现前确认 `CreativeContracts` / `CreativeDirector` 无未合并大 diff。
- **旧冻结产物**：`SoundCuePlan` 仅 `timeMs` 的旧 JSON 必须可读；新字段 optional。
- **模型负担**：`displayClaims` 若全靠模型易漏——V1 允许 Java 从 caption 正则补数字类 claim，模型只补 quote。
- **Golden**：三闸合入后应用 math/psychology 真跑写入 [golden-video-benchmark.md](../architecture/golden-video-benchmark.md)，观察冻结定位是否减少返工轮次（指标：repairRounds、首个 REPAIR 维度）。

## 8. 明确不做（本期）

- trend-learn 技法卡增字段（hypit 生命周期四段等）——另开「参考片拆解」立项。
- BGM 目录小节元数据 / `fit_bgm.py` 移植。
- 成片冻结硬拒、录制事故自动重渲。
- 同单多版小样（hypit 变体机制仅方法笔记）。
