# 声明式场景组件库

场景是数据，不是提示词。每个镜头用 `CreativeSceneSpec` 描述实体与动作，由 `creative-scene.js` 在同一套 Canvas 运行时里逐帧重绘；组件库是「带专属动作和参数的形状」，用来保证跨镜画法一致。

## 登记表

| 形状 | 专属动作 | 参数 | 说明 |
| --- | --- | --- | --- |
| `BALANCE` | `LOAD_LEFT` `LOAD_RIGHT` `UNLOAD_LEFT` `UNLOAD_RIGHT` `TILT_LEFT` `TILT_RIGHT` `LEVEL` | `balance{leftLoaded,rightLoaded,tiltDegrees}` | 双盘天平。梁、吊臂、盘、砝码同一套几何；`tilt` 只转梁和连接在梁上的盘，支柱和底座固定 |
| `PROPORTION` | `SET` `PART_GROW` `PART_SHRINK` | `proportion{segments,filled}` | 部分-整体比例条。1–12 段，已填段数按事件推演；越界增减直接拒 |
| `TIMELINE` | `MARK` `ADVANCE` `HIGHLIGHT` | `timeline{nodes,current}` | 时间线。2–8 个节点，标记按节点推进；越过末节点直接拒 |
| `GLOBE` | `SPIN` `ZOOM` `LIGHT_POINT` | `globe{points[{lat,lon,value}]}` | 三维球面。只画经纬网格与数据点，不画大陆轮廓；只允许 `depth=3d` 且镜内只有这一个实体 |
| `AXIS_3D` | `EXTEND` `TILT_3D` `COMPARE` | `axis{values,max}` | 三维柱阵。等轴测视角由渲染器固定，1–24 根柱，柱宽必须小于柱距 60% |
| `LAYER_3D` | `EXPLODE` `ASSEMBLE` `FOCUS_LAYER` | `layer{weights}` | 三维分层剖面。1–8 层，靠层间距拉开层次，不用透明度压暗 |

未登记的形状只接受通用动作（`SHIFT_X` `PUSH` `GROW` `FOLD` 等）；组件动作挂到普通形状、或通用动作挂到组件上，都会在契约层被拒。

`GLOBE` / `AXIS_3D` / `LAYER_3D` 是**三维组件**：只能出现在 `depth=3d` 的镜头，一镜最多一个，且镜内不得混排平面实体。这条门控在 `CreativeSceneSpec.validate()` 里硬校验——`CreativeSceneCompiler.compile(ShotPlan)` 拿不到 profile，不能靠 profile 判断能力。

`componentPrompt()` 末尾带选型速查：对比/构成优先 `PROPORTION`，进程/节点优先 `TIMELINE`，取舍/失衡优先 `BALANCE`，地理分布优先 `GLOBE`、分项量级优先 `AXIS_3D`、多层构成优先 `LAYER_3D`（这三个只在 3d 镜头里出现）；都表达不了才退回通用图元组合。

## 候选队列

按 `shot-decisions.json` 的回落归因排序，登记即排队，不提前实现。

| 母题 | 证据（哪支队 / 哪几镜 / 审片原话） | 频次 | 状态 |
| --- | --- | --- | --- |
| 层级 / 金字塔 | 待首份报告 | — | observed |
| 漏斗 / 逐级筛除 | 待首份报告 | — | observed |
| 循环 / 闭环 | 待首份报告 | — | observed |
| 刻度环 / 仪表 | 待首份报告 | — | observed |

准入：需要专属动作或专属参数、且跨镜画法必须一致；同一母题至少跨两支片或三镜出现才实现。

## 约束

- 组件必须用满声明盒子：天平横梁约 `0.8 × width`，整体高度约 `0.95 × height`。画得比声明小会被审片判「主体过小」，而这是组件的问题，不是镜头的问题。
- 动作时刻来自分镜事件；`LOAD`/`UNLOAD` 的落点和回弹由组件自己算，镜头只声明「哪个盘、什么时候」。
- 装载状态按事件顺序推演，空盘卸载是静默无效动作，直接拒。
- 同一母题跨镜只用同一个组件，不靠每镜提示词重画。
- 返工也走声明：声明式镜头审片不过时，用同一份 `SCENE_PLAN` 带意见重出场景再编译，不在 HTML 里重画组件；重出失败才回落镜头 Agent 写 HTML。

## 新增一个组件

1. 在 `CreativeSceneSpec.Shape` 加形状，在 `COMPONENTS` 登记专属动作、参数校验与 `guidance`（提示词由 `componentPrompt()` 自动生成，登记即对模型可见）。
2. 在 `creative-scene.js` 里实现绘制与状态推演，遵守「声明盒子」「任意时刻可 seek」「不读时钟」。
3. 单元测试覆盖：空状态/边界值、两个时刻的姿态、同一时刻重复 seek 结果相同；守护测试会检查每个枚举形状都有绘制 `case`。
4. 在本文档登记表补一行。

## 现有测试

- `CreativeSceneCompilerTest`：归一化、时长裁剪、组件动作配对、空盘卸载、组件几何、注册表守护（每个形状都有绘制 `case` 且进入提示词）。
- `data/tools/benchmark/creative-scene-balance.test.mjs`：天平落盘接触、抽离、倾斜联动，以及反向 seek 的确定性。
- `data/tools/benchmark/creative-scene-proportion.test.mjs`：比例条段级增减与反向 seek。
- `data/tools/benchmark/creative-scene-timeline.test.mjs`：时间线节点推进、末节点对称与高亮脉冲。
- `data/tools/benchmark/collect-decisions.test.mjs`：镜头决策审计的回落归因与缺文件降级。
