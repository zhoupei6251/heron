# Vibe 对象级组件库扩容设计

> 2026-12-03 · 状态：已确认（分节评审通过）· 承接 [声明式场景组件库](../architecture/creative-scene-components.md)

## 目标

Vibe 视频走声明式场景生成：新题材只从组件库挑组件、给动作，不写、不改 JS/HTML。组件是对象级的——一镜由多个带专属动作与参数的形状拼成，不是模板填空。

成功标准：一支新题材真跑，回落镜头在缺口台账里都有明确归因；组件缺口按频次补库后，同题材回落率下降。

## 非目标

- 不做画面级模块（开场/对比/时间线整镜模块），仍是对象级组件。
- 不拆插件化运行时，绘制仍留在 `creative-scene.js` 单运行时里。
- 不做跨镜组件复用的新层、不加新表、不加新服务。
- 不让模型自动扩展组件库。

## 设计

### 1. 注册表成为唯一来源

现状：`CreativeSceneSpec.COMPONENTS` 只登记「形状 → 专属动作」，提示词里的组件说明硬编码在 `CreativeDirector.SCENE_PLAN`。

改为每个组件一条完整描述：

- `shape`、专属动作集合、参数对象（沿用现有 per-shape record，如 `Balance`）、给模型的 `guidance` 字符串。
- `typedMotions` 从描述读取；契约校验语义不变。
- `CreativeSceneSpec.componentPrompt()` 按枚举顺序生成提示词组件段落；`SCENE_PLAN` = 固定通用规则 + 生成段落。模型看到的就是整个库，未登记组件对模型不存在。
- 天平那段现成说明（落点、回弹、TILT/LEVEL 语义）原样搬进 `guidance`，行为不变。
- `CreativeSceneCompiler` 不改。
- 加组件从五处降到四处：枚举、注册表（含 guidance）、JS 绘制、测试。文档登记表随后补行。

守护测试：`Shape` 枚举每个值在 `creative-scene.js` 里有对应 `case`；每个注册组件 `guidance` 非空；生成段落包含全部 shape 与专属动作，且不包含未登记动作。

### 2. 缺口台账

触发点只有一个：`attemptShot` 里 `typed == null` 的两条路——首轮没有场景草稿（`shot.scene() == null`）、返工 `repairScene` 返回 null。

- 每镜一条：`shotId`、原因（`no_scene` / `repair_failed`）、审片意见、镜头目标摘要。
- 整片结束追加到该次运行产物的 `scene-gaps.json`。
- 写失败只 warn，不影响出片——记账是观测，不是闸门。
- `compile` 抛契约错误不记账：那是模型笔误或契约问题，不是组件缺口。
- `golden-video-benchmark.md` 指标表加「回落率」：回落镜数 / 总镜数，附原因摘要。

### 3. 组件准入与批次

准入标准：**需要专属动作或专属参数、且跨镜画法必须一致**的母题才登记。通用图元 + 通用动作能表达的（单纯生长、位移、显隐）不登记，避免库膨胀。

顺序由台账频次决定，不拍脑袋。首批候选：

- `PROPORTION`：部分-整体比例条，数据图鉴与经济类常用；动作 `SET` / `PART_GROW` / `PART_SHRINK`，参数带总量与分段。
- `TIMELINE`：时间线，历史类常用；动作 `MARK` / `ADVANCE` / `HIGHLIGHT`，参数带节点序列。

每批 2–3 个，配套单测 + 一支新题材真跑。组件画得不够好，修组件不修镜头；镜头只负责选组件、给时刻和幅度。未覆盖母题照旧回落 + 记账，频次上来再补。

### 4. 数据流

1. 导演构建 `SCENE_PLAN` = 固定通用规则 + `componentPrompt()`（按枚举顺序，稳定可测）。
2. 模型按批产出 `SceneDraft[]`；`bindScenes` 归一化 + 校验（形状/动作配对、参数、主体放大与声明盒子）；不成立的镜头保持 `scene == null`。
3. `CreativeSceneCompiler` 再校验并编译：内联同一份运行时 + 场景 JSON；`Compiled.components` 记录用到的形状与动作。
4. 审片不过 → `repairScene` 带意见重出，仍是声明式；再失败才回落镜头 Agent 写 HTML。
5. 回落点写台账；整片结束追加 `scene-gaps.json`。

### 5. 错误处理

- 契约错误语义不变（409 `creative_contract_invalid`），只是提示词来源换了；台账不改变任何控制流。
- 台账写失败 warn 后继续出片，绝不因为记账失败让整片失败。
- 未知形状、拼错动作：归一化能吸收的照旧吸收；吸收不了的镜头回落并记账（原因 `no_scene`，细节留日志）。
- 组件 `guidance` 为空或缺失 → 构建测试失败，不允许「登记了但模型看不见」的组件上线。

## 测试与验收

测试：

- 注册表守护（Java 单测），见第 1 节。
- 每个新组件单测：填满声明盒子、两个时刻的姿态、重复 seek 结果一致、空状态与边界值；组件动作挂到普通形状必须在契约层被拒。
- 原生 JS 测试沿用 `creative-scene-balance.test.mjs` 模式，每组件一份。
- 现有 `CreativeSceneCompilerTest` 和天平测试全过，注册表改动不许改变已验证行为。

验收：

- `mvn -pl ruoyi-admin -am package` 通过。
- 拿一支没跑过的新题材真跑（`HERON_REAL_VISION` 开）：golden benchmark 登记回落率、单镜通过率、成片结论与新组件使用情况。
- 第一轮建基线，不冲零。达标线是「每个回落镜头在台账里都有明确归因」：属于组件缺口的进下一批，属于模型笔误的修提示词或归一化。
- 连续两轮补库后同题材重跑，回落率应下降；不降说明归因错了，回台账重判。

## 实施顺序

1. 台账先行：触发点、产物文件、benchmark 列——可观测性先落地。
2. 注册表描述 + 提示词生成 + 守护测试（天平 guidance 原样迁移，行为不变）。
3. 第一批组件（`PROPORTION`、`TIMELINE`）+ 单测 + 文档登记。
4. 新题材真跑，登记 golden；按台账补下一批。

## 风险与未决

- `attemptShot` 外层对 `compile` 契约异常的捕获路径未核实；实施前先读那段循环，确认台账不与重试计数脱节。
- 组件 `guidance` 每条控制在两三句，避免挤占提示词上下文。
- `CreativeSceneSpec` 属 domain 层，承载提示词片段会让 domain 带文案职责；与现有「登记即约束提示词」的设计意图一致，接受。
- 回落率是真跑指标，单靠单元测试证明不了零代码目标，必须至少跑一支新题材才算验收。

## 文档同步

- 更新 `docs/architecture/creative-scene-components.md`：登记表补新组件；「新增一个组件」步骤改为四处。
- 更新 `docs/architecture/golden-video-benchmark.md`：指标表加回落率。
