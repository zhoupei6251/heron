# 视觉能力架构：声明真实化、参考卡契约与三种投影

> 2026-12-04 · 状态：设计稿，未实现
> 承接 [2026-12-01 视觉上限三件事](obsolete/2026-12-01-visual-ceiling-split-design.md)、[2026-12-03 组件库扩容](2026-12-03-vibe-component-library-design.md)、[2026-12-03 回落治理](2026-12-03-vibe-observability-and-fallback-design.md)
> 本文承接并取代 `2026-12-04-runtime-truth-and-card-contract.md`（原稿只覆盖 A、B 两块）

## 0. 六块总览

| 块 | 解决什么 | 主要交付物 | 前置依赖 |
| --- | --- | --- | --- |
| **A** 声明真实化 | profile 承诺了不存在的渲染器 | `profile.json` 三字段 + 能力门控 + 608 KB 资产归档 | 无 |
| **B** 参考卡契约 | 模型抄到跑不动的代码 | frontmatter 运行时分层 + 读卡剥离 + 适配器文档 | 无 |
| **C** 3D 投影 | `data-board-3d` 名不副实；geo 选题画不出空间 | 透视摄像机 + 深度排序 + 三个 3D 组件 | A 的 `renderMode` |
| **D** 视觉节奏 | 帧级落点全靠模型手填时刻 | cue 两级接入（先零契约） | 无（二级等契约释放） |
| **E** 风格令牌 | 72 套外来风格无法复用 | `compose-tokens.mjs` 编译期合成 | C 完成后再做 |
| **F** 回读质检 | 没有任何环节能证明数字没编 | `ocr-readback.mjs` | OCR 引擎选型 |

前两块是止血，后四块是扩张。A、B 可独立交付；C 依赖 A 的 `renderMode` 语义；E 依赖 C 的组件稳定；D 一级与 F 独立。

## 1. 现状（已核实，不是推断）

| 事实 | 证据 |
| --- | --- |
| `visualMode` 不参与渲染，只进提示词 | `NewsDirectorExecutionStage` 约第 92 行；`creative-scene.js` 664 行不读该字段 |
| `data-board-3d` 与 `data-board` 差异只在令牌 | `tokens.css` 第 1–2 行注释自述「三维差异在 visualMode 不在令牌」，实际相反 |
| `three.min.js`（608 KB）零生产引用 | `THREE.` 只剩 `behaviors/globe.js`（无引用）与 `reference-cards/mg-styles-15`（母本） |
| 摄像机是 2D 仿射，不是透视 | `draw()` 第 617–622 行：`translate + scale + rotate` 三件套 |
| Canvas 里没有一个字 | `creative-scene.js` 全文 `fillText` 零命中——文字全在 DOM 层 |
| 实体绘制无深度排序 | `draw()` 第 623 行按 `spec.entities` 数组顺序串行绘制 |
| `ORBIT` 动作已存在但语义是 2D | `Motion` 枚举第 19 行；`at()` 里按平面旋转处理 |
| 参考卡无运行时约束 | `readReferenceCard` 原样返回全文（约第 276 行）；`recipes/` 却强制 `runtime=="hyperframes"` 且 `deterministic==true` |

## 2. 目标 / 非目标

**目标**

1. profile 的声明与渲染能力一一对应，越权声明在加载期就被拒。
2. 参考卡按执行契约分层，`reference-only` 的卡不再交出源码。
3. 兑现 `data-board-3d`：Canvas 2D 上手写透视投影，支持三种真实空间语义。
4. 帧级落点从「模型估时刻」变成「配方给节奏 + 契约校验」。
5. 外来风格可编译成令牌，跨片一致。
6. 出片后能证明屏幕上的数字来自冻结快照。

**非目标**

- 不引入 WebGL、Three.js、Lottie、任何 rAF 驱动渲染。
- 不做自由搭建 3D 场景（模型只能选组件、给动作和参数）。
- 不引入 GeoJSON 级地理数据，`GLOBE` 只画经纬网格与数据点。
- 不改 `recipes/` 契约。
- 不碰并行对话在改的文件（见 §10）。

## 3. 块 A：运行时声明真实化

### A1 三字段分工

```json
{
  "profileId": "data-board-3d",
  "version": 2,
  "visualMode": "3d",
  "visualStyle": "dimensional",
  "renderMode": "canvas3d"
}
```

| 字段 | 回答什么 | 取值 | 谁决定 |
| --- | --- | --- | --- |
| `visualMode` | 数据形态**需要**空间关系吗 | `2d` / `3d` | `VisualMode.of(story)` 机器判定 |
| `visualStyle` | 画面**长什么样** | `flat` / `dimensional` / … | 风格库（块 E） |
| `renderMode` | **谁来画，画到哪一维** | `canvas2d` / `canvas3d` | profile 声明，加载期校验 |

### A2 能力门控（这是 C 块的前置契约）

`CreativeSceneSpec.depth` 是镜头级投影选择；profile 是能力上限。

| profile `renderMode` | 允许的 `spec.depth` | 拒绝时 |
| --- | --- | --- |
| `canvas2d` | `2d` | 403 `creative_contract_invalid`：「该 profile 未开启 3D 能力」 |
| `canvas3d` | `2d` 与 `3d` 皆可 | — |
| `webgl` / 其它 | 永不 | 加载期 503 `news_profile_invalid` |

这条门控让 `data-board-3d` 第一次名副其实：它成为唯一允许 3D 镜头的 profile，而 `data-board` 会被硬拒。

### A3 校验

`ProfileRegistry.load()` 约第 96–109 行：

- 读 `renderMode`，缺省 `canvas2d`，白名单 `Set.of("canvas2d","canvas3d")`。
- `Profile` record 加 `String renderMode`；构造调用在同文件第 110 行，测试需同步（实施前 `grep -rn "new Profile("`）。
- `visualStyle` 本轮只读不校验（避免七个 profile 同批改），等块 E 上枚举。

### A4 提示词

`NewsDirectorExecutionStage` 约第 92 行：

```java
"profileId", profile.id(),
"canvas", profile.width() + "x" + profile.height(),
"visualStyle", profile.mode(),
"renderMode", profile.renderMode(),   // 新增：canvas2d / canvas3d
"line", profile.line()
```

`TrendDistillService` 约第 85 行模板补 `"renderMode":"canvas2d"`。

### A5 资产归档

| 源 | 去处 | 说明文件 |
| --- | --- | --- |
| `data/profiles/_shared/vendor/three.min.js` | `data/creative-knowledge/reference-cards/three-reference/` | 来源 three@0.149.0、为何不用、什么条件下才回来 |
| `data/creative-knowledge/behaviors/globe.js` | 同目录 | 「历史实现；手法可参考，需改写为 `project` 纯函数」 |

`ProfileRegistry.load()` 的 `files` 映射只登记 `gsap.min.js` 与字体，归档不影响指纹。

## 4. 块 B：参考卡执行契约

### B1 frontmatter 两字段

```yaml
runtime: three-rAF          # gsap | canvas-seek | three-rAF | css | none
portability: reference-only # direct | rewrite-required | reference-only
```

| portability | 读卡行为 |
| --- | --- |
| `direct` | 返回全文 |
| `rewrite-required` | 全文 + 首行改写清单指针 |
| `reference-only` | **剥离全部代码块**，只留意图、参数表、已知坑 |

### B2 打标矩阵

| 目录 | runtime | portability |
| --- | --- | --- |
| `video-shotcraft/**` | `none` | `direct` |
| `huashu-art-motion/**` | 按是否含 `<script>` 判 | `direct` / `rewrite-required` |
| `hyperframes-registry/**` | `gsap` | `rewrite-required`（外链 CDN 需换本地 vendor） |
| `mg-styles-15/**` | `three-rAF` | `reference-only` |
| `vibe-knowledge/**` | `canvas-seek` | `reference-only` |
| `heron-kit/**`、`heron-recipes/**` | `gsap` | `direct` |

一次性脚本 `data/tools/tag-card-runtime.mjs`，`--dry-run` 先出分布表，人工核对后落盘。只动 frontmatter，正文一字节不改。

### B3 摘要透出

`ShotRenderTools.cardSummary` 约第 410 行白名单加 `runtime`、`portability`。必须先于 B4 落地，否则剥离后模型连「这张要改写」都看不见。

### B4 读卡剥离

`readReferenceCard` 约第 276 行，返回前：

```
原文 → 解析 frontmatter → portability == reference-only ?
      → 剥 ```html / ```js / ```css 围栏与 <script>…</script>
      → 原位替换为「[代码已剥离：本卡为手法参照，实现须按 tokens.css 与 GSAP 时间轴重写]」
      → 其余正文原样返回
```

只剥代码不删正文。`glow-flyline-moves` 那 40 行坑清单才是真正值钱的部分。

### B5 适配器文档

`docs/reference/adapters/renderAt-to-timeline.md` 一份服务三家（mg 的 `renderAt(t)`、vibe 的 `seek(t)`、官方 composition 契约）：两种契约的时序模型对照表、改写四步、一个最小完整例子。

## 5. 块 C：3D 投影架构

### C0 为什么不是 Three.js

| 维度 | Three.js | 本方案 `project()` |
| --- | --- | --- |
| 确定性 seek | `WebGLRenderer` 走 rAF，`requestanimationframe_in_composition` 直接 Error | 纯函数，给定时刻算姿态 |
| 体积 | 608 KB vendor + 每镜一个 WebGL context | 零依赖，约 30 行 |
| 跨镜一致 | 模型可自由搭场景，画法不可控 | 组件库保证同一母题同一画法 |
| 冷 worker | 每帧新 context，GPU 内存不可控 | 复用现有 Canvas 2D 管线 |
| 审片 | 新增一类「渲染黑屏」失败面 | 输出仍是 Canvas 像素，闸不变 |

`mg-styles-15/22-hud/holo.js` 用 1 个 `PerspectiveCamera`、2 个 `ShaderMaterial`、`BufferGeometry` 画的只是一个点阵球——同样的画面用 Canvas 2D 投影更短、更可控。

### C1 摄像机模型

`at('camera', ms)` 的返回值扩展（2D 模式字段不变，向后兼容）：

```js
// 2D：{x, y, scale, rotate}
// 3D：{x, y, scale, rotate, yaw, pitch, dist, fov, tx, ty, tz}
var cam = { x: 0, y: 0, scale: 1, rotate: 0,
            yaw: 0, pitch: 0, dist: 3.2, fov: 1.0,
            tx: 0, ty: 0, tz: 0 };
```

`spec.camera3d` 给出初值；`camera` target 的动作在 3D 模式下映射为：

| Motion | 3D 语义 | 约束 |
| --- | --- | --- |
| `ORBIT` | 绕世界 Y 轴转动 `yaw` | — |
| `PUSH` / `PULL` | `dist` 减小 / 增大 | `dist ≥ 1.5` |
| `SHIFT_X/Y` | 平移 `tx` / `ty` | 世界单位，非像素 |
| `ROTATE` | 改 `roll`（画面自转） | ±15°，超过读作晕 |
| `PULSE` | `fov` 微涨一拍 | 幅度 ≤ 8% |

约束进契约：`pitch` 限 ±60°（超 90° 会翻面），`dist ≥ 1.5`（穿模），一镜只允许一组 camera 动作（防多写者）。

### C2 投影与深度排序

```js
// 世界坐标 → 屏幕。ES5，无依赖，纯函数。
function project(p, cam, w, h) {
    var x = p[0] - cam.tx, y = p[1] - cam.ty, z = p[2] - cam.tz;
    var cy = Math.cos(cam.yaw), sy = Math.sin(cam.yaw);
    var rx = x * cy - z * sy, rz = x * sy + z * cy;
    var cp = Math.cos(cam.pitch), sp = Math.sin(cam.pitch);
    var ry = y * cp - rz * sp, rz2 = y * sp + rz * cp;
    var depth = rz2 + cam.dist;
    if (depth <= 0.05) { return null; }              // 相机后方，丢弃
    var k = cam.fov * Math.min(w, h) / depth;
    return { x: w * 0.5 + rx * k, y: h * 0.46 - ry * k, s: k, depth: depth };
}
```

`Math.min(w, h)` 保证横竖屏同一世界尺度；屏幕 y 向下、世界 y 向上，故 `- ry * k`。

**深度排序用 painter's algorithm**：把每个图元投影成 `{depth, paint}`，按 `depth` 降序（远的先画）排序后逐个绘制。ES5 的 `Array.prototype.sort` 稳定，同深度保持声明顺序——这保证重复 seek 结果完全一致。

### C3 `draw()` 分支改造

```js
function draw(ms) {
    backdrop(ms);
    var camera = at('camera', ms);
    if (spec.depth === '3d') {
        draw3D(ms, camera);   // 自己管投影与排序，不走全局仿射
        return;
    }
    ctx.save();
    ctx.translate(width * 0.5 + camera.x, height * 0.46 + camera.y);
    ctx.scale(camera.scale, camera.scale);
    ctx.rotate(camera.rotate);
    ctx.translate(-width * 0.5, -height * 0.46);
    /* …现有 2D 循环，一行不改… */
}
```

关键：3D 分支**不能**先应用全局 `translate/scale/rotate`，否则双重变换。`backdrop(ms)` 两条路径共用。

### C4 三个 3D 组件

准入标准沿用 `creative-scene-components.md`：需要专属动作或专属参数、且跨镜画法必须一致。

#### C4.1 `GLOBE` — 球面（地理）

| 项 | 内容 |
| --- | --- |
| 参数 | `globe{points:[{lat,lon,value}], grid:true, radius:1}` |
| 专属动作 | `ROTATE`（经度自转，amount 1–100 → 0–360°）、`MARK_POINT`（点亮第 n 个点）、`ZOOM_TO`（推近到某点） |
| 图元 | 经线 12 条 × 纬线 6 条，每条采样 48 段；数据点阵 ≤ 2000 |
| 画法 | 网格线按段中点 `depth` 排序；背面点（`depth > cam.dist`）alpha 降到 0.15，形成实体感 |
| 坑 | **不画大陆多边形**。没有 GeoJSON 就画不出真大陆，画假轮廓会把「地球」读成「塑料球」。宁可只留经纬网格 + 数据点，让它读作「球面坐标系」 |

#### C4.2 `AXIS_3D` — 柱阵（多变量对比）

| 项 | 内容 |
| --- | --- |
| 参数 | `axis{categories:[…], series:[{values:[…]}], max, depth:0.6}` |
| 专属动作 | `EXTEND`（柱高，amount 1–100）、`TILT`（视角微调）、`COMPARE`（两组柱对撞高亮） |
| 图元 | 每柱 = 顶面菱形 + 左前面 + 右前面，共 7 个顶点 3 个可见面；柱阵 ≤ 24 柱 |
| 画法 | 真等轴测（`yaw=45°`, `pitch=35.26°`），三面用 `tones` 的三档明度：顶最亮、左中、右暗 |
| 坑 | 柱宽必须小于柱距的 60%，否则重叠读作一团；标签不进 3D，由 DOM 层另出 |

#### C4.3 `LAYER_3D` — 分层剖面（结构/堆叠）

| 项 | 内容 |
| --- | --- |
| 参数 | `layer{layers:[{weight}], gap:0.12}` |
| 专属动作 | `EXPLODE`（层间距拉开）、`ASSEMBLE`（合拢）、`FOCUS`（某层高亮、其余压暗） |
| 图元 | 每层 = 顶面平行四边形 + 左前侧面 + 右前侧面，层数 2–8 |
| 画法 | 层厚按 `weight` 归一化；`EXPLODE` 用 `gap` 倍增推层，不用透明 |
| 坑 | 层数 > 6 时每层厚度低于可辨识阈值，必须合并；`FOCUS` 不要用 alpha 压暗（会跌到 3:1 以下），用 `--muted` 明度替换 |

### C5 约束与闸门（进 `CreativeSceneSpec` 校验）

| 约束 | 理由 |
| --- | --- |
| 一镜最多一个 3D 组件 | 对齐「一个镜头只讲一件事」 |
| 3D 镜内不得混排 2D 实体 | 避免 billboard 与投影的深度关系失序 |
| 点阵 ≤ 2000、柱 ≤ 24、层 ≤ 8 | 冷 worker 逐帧重绘的性能上限 |
| `pitch ∈ [-60, 60]`、`dist ≥ 1.5` | 翻面与穿模 |
| 3D 组件**不承载任何文字** | 文字在 DOM 层，本轮不进 canvas |

### C6 与审片的关系

`creative-scene.js` 全文 `fillText` 零命中——**投影只影响图形，不影响文字**。所以 3D 不会引入 `text_occluded`、`text_box_overflow` 这类硬错误的新来源，这是这一方案能成立的最重要前提。

新增的失败面只有两个，都可量：

- **静止**：3D 组件若只做一次静态投影，`VideoSignalCheck` 会判最长静止超标。对策：`GLOBE` 默认带 `ambientPush`（现有机制），`AXIS_3D` / `LAYER_3D` 必须声明至少一个 `EXTEND` 或 `EXPLODE`。
- **遮挡错**：深度排序错误会让近处图元被远处盖住。对策：抽帧断言「球体正面的数据点亮度 > 背面」，作为 `creative-scene-globe.test.mjs` 的一条。

## 6. 块 D：视觉节奏（cue 两級接入）

### D1 为什么不能直接搬 `cues.json`

`mg-styles-15` 的 `cues.json` 是**成片时刻**（秒），Heron 的 `Action.event` 是 `ShotPlan.actions` 的零基下标（`CreativeSceneSpec` 第 108 行注释）。两者不是一个坐标系：一个在成片上，一个在镜头计划里。直接搬会造出第二套时刻源。

### D2 第一级（零契约改动，本轮做）

把 `cues.json` 提炼成**节奏模板**，进配方卡：

```markdown
## 节奏模板
| 归一化时刻 | 角色 | 含义 |
| 0.00 | enter | 主体入场 |
| 0.28 | build | 数据开始生长 |
| 0.72 | land | 数字落定 |
| 1.00 | settle | 收尾静止 |
```

落点：`data/creative-knowledge/reference-cards/*/` 的配方卡正文加一节。`read_reference_card` 原样返回，零 Java 改动。模型据此把 `durationMs` 按比例换算成绝对时刻。

价值：把「模型估时刻」变成「照模板算」，且完全不动契约。

### D3 第二级（等 `CreativeContracts` 释放）

`VisualAction` 加 `String role`（`enter` / `build` / `land` / `settle` / `cut`），`Action.event` 不变。`CreativeSceneSpec` 校验：声明的 role 必须存在于本镜所引用的节奏模板里。

此级要改 `CreativeContracts`（在并行对话手里），本轮只写设计不实现。

### D4 数据形态

模板存 `data/creative-knowledge/reference-cards/<集>/<卡>.md` 正文，不新建表、不新建服务。`StoryBeat.intensity` 与节奏模板**暂不挂钩**——曲线管整体起伏，模板管单镜落点，两者不互相推导。

## 7. 块 E：风格令牌编译

### E1 机制

风格不是形容词，是令牌集。`data/profiles/_shared/styles/<styleId>.json` 存语义槽取值：

```json
{
  "styleId": "editorial-forest",
  "source": "huashu-art-motion/style-recipes/editorial-forest",
  "license": "MIT",
  "slots": {
    "bg": "#0f1a14", "fg": "#f2f5ef", "muted": "#7d8f81",
    "body": "#b8c7ba", "legend": "#dbe6dc", "down": "#c9765f",
    "panel": "rgba(242,245,239,0.06)"
  },
  "typography": { "fontBody": "Noto Sans SC", "fontNum": "Noto Sans SC", "scale": 1.0 }
}
```

`compose-tokens.mjs`：`styleId` + 基础 profile → 生成完整 `tokens.css`（构建期产物进 git）。

### E2 不碰 `--accent`

`tokens.css` 第 4–6 行注释：`--accent` 由 HyperFrames 从 composition 的 color 变量注入，手写会冲突。编译器**永不输出** `--accent`，只输出其余槽位。

### E3 为什么用编译期合成而不是 `@import`

`ProfileRegistry.load()` 只认 profile 目录下四个文件（`profile.json` / `tokens.css` / `caption.css` / `skeleton-rules.json`）。`@import` 会让令牌分散到目录外，校验与指纹都覆盖不到。编译成单文件后，指纹天然包含风格，跨片一致性可哈希验证。

### E4 批次

先做机制 + 3 套（`editorial-forest`、`blue-professional`、`code-editorial`）验证，再按 `visualStyle` 枚举扩容。72 套全量翻译是人工活，不设期限，按 `visualStyle` 被真跑选中的频次排。

## 8. 块 F：OCR 回读

新增 `data/tools/benchmark/ocr-readback.mjs`，仿 `measure.mjs`（导出纯函数 + CLI 薄壳 + `node --test` fixture）。

| 步骤 | 做法 |
| --- | --- |
| 抽帧 | ffmpeg `fps=1/2`，8–12 帧，跳过片头 0.5s 与末帧 |
| OCR | 接口 `recognize(pngPath) -> string[]`，引擎未定（见 §12） |
| 提取 | 数值 token：整数、小数、百分号、千分位、年月日；排除纯序号 |
| 比对 | 与 `dataset.json` 数值集合（含派生值）做差 |
| 输出 | `readback.json`：`{frames, onScreen[], matched[], orphanNumbers[], engine}` |

告警语义：`orphanNumbers` 非空写 WARN 并入审计产物，**不拦出片**（对齐 11-30 教训）。等真跑统计误报率再决定是否升闸。

## 9. 实施批次与依赖

| 批次 | 内容 | 可独立交付 | 依赖 |
| --- | --- | --- | --- |
| **P0** | A5 归档 → A1/A2/A3 字段与门控 → A4 提示词 | ✅ | 无 |
| **P0** | B2 打标 dry-run → B1 落盘 → B3 摘要 → B4 剥离 | ✅ | B3 必须先于 B4 |
| **P1** | B5 适配器文档 | ✅ | 无 |
| **P1** | C1 摄像机 + C2 `project` + C3 `draw` 分支（不注册组件） | ✅ | A2 |
| **P1** | C4.1 `GLOBE` + 单测 | ✅ | C1–C3 |
| **P2** | C4.2 `AXIS_3D`、C4.3 `LAYER_3D` | ✅ | C4.1 的绘制管线 |
| **P2** | D2 节奏模板（先 10 张高频卡） | ✅ | 无 |
| **P3** | E1–E3 编译器 + 3 套试跑 | ✅ | C 完成 |
| **P3** | F OCR 回读 | ✅ | 引擎选型 |
| **P4** | D3 `VisualAction.role` | ❌ | `CreativeContracts` 释放 |

P0 两块不依赖 3D，可先落地止血。C 块的每一步都能独立渲染验证，不必等全部组件齐全。

## 10. 并行避让

以下文件在另一条对话手里，本轮**只读不改**：
`ProductionRunner`、`VideoLanePipelines`、`NewsProductionPipeline`、`ProductionArtifactService`、`CreativeScenes`、`CreativeContracts`、`QualityReviewer`、`CreativeDirector`、`CreativeReview`、`VibeStageOrchestrator`。

本轮可写：`ProfileRegistry`、`CreativeSceneSpec`、`creative-scene.js`、`CreativeSceneCompiler`（仅在序列化需显式透传时）、`ShotRenderTools`、`NewsDirectorExecutionStage`、`TrendDistillService`、`data/profiles/*`、`reference-cards/**` frontmatter、`data/tools/*.mjs`、`docs/`。

`CreativeSceneCompiler` 若直接序列化 record，加字段自动透传，不需要改——实施前先读 20 行确认。

## 11. 测试与验收

**Java**

- `ProfileRegistryTest`：`renderMode` 缺省 `canvas2d`；`webgl` 被拒；七个 profile 全过既有画幅校验。
- `CreativeSceneSpecTest`：`canvas2d` profile + `depth=3d` 被拒；一镜两个 3D 组件被拒；`pitch`/`dist` 越界被拒；3D 镜混排 2D 实体被拒。
- `ShotRenderToolsTest`：`reference-only` 卡读回不含 `<script>`；`direct` 卡逐字一致；`cardSummary` 透出两字段。

**Node**

- `creative-scene-globe.test.mjs`：正面点亮度 > 背面；`ROTATE` 反向 seek 一致；2000 点边界不超时。
- `creative-scene-axis.test.mjs` / `-layer.test.mjs`：等轴测三面明度序；`EXPLODE` 单调；重复 seek 像素哈希一致。
- `tag-card-runtime.test.mjs`：三种 portability 的 dry-run 分布快照。
- `ocr-readback.test.mjs`：已知数字 PNG 提取；缺 `dataset.json` 降级不炸。
- `compose-tokens.test.mjs`：生成物不含 `--accent`；同一 style 两次生成字节一致。

**验收（不跑真模型）**

1. `mvn -pl ruoyi-admin -am package` 通过。
2. `node --test data/tools/benchmark/*.test.mjs` 全绿。
3. 手工验：`read_reference_card` 读 `mg-styles-15/22-hud` 返回文本不含 `new THREE.`；读 `video-shotcraft/effects/glow-flyline-moves` 正文完整。
4. 手工验：`data-board-3d` profile 下渲染一镜 `GLOBE`，抽 3 帧目视确认为球面、非平面圆。
5. `grep -rn "three.min.js" --include=*.java --include=*.mjs` 只剩归档目录与文档。

## 12. 风险与未决

1. **`Profile` 与 `CreativeSceneSpec` 的 record 构造器变更是编译期破坏**。实施前各跑一次 `grep -rn "new Profile("` / `new CreativeSceneSpec(`，拿全部调用点。两处都可加保留旧签名的紧凑构造器降低面。
2. **数据库货架可能不带 frontmatter**。`import_reference_cards.py` 的写入形态未核实；若剥了 frontmatter，B4 对数据库卡失效，需按卡 ID 前缀建兜底映射。这是 B 块最大不确定项，先用一条真卡验证。
3. **打标 200+ 张是人工核对工程**。`reference-only` 标错 = 白丢一张好卡；`direct` 标错 = 模型抄了跑不动。宁可保守往 `rewrite-required` 标。
4. **3D 遮挡错比 2D 难自查**。深度排序的 bug 只在特定角度显现，靠抽帧断言覆盖不全。缓解：`GLOBE` 先只做 `yaw` 单轴旋转（`pitch` 固定 12°），把可变维度压到一个。
5. **OCR 引擎未定**：tesseract（离线、中文数字一般）、PaddleOCR（准、依赖重）、Windows 自带 OCR（免装、仅本机）。本轮不为此引入 Python 运行时；三者都不可接受则 F 顺延。
6. **点阵性能未实测**。2000 点 × 每帧重投影在冷 worker 的实际耗时没有数据，C4.1 落地后必须先跑一次 `hyperframes check` 计时，超 8 秒/镜就砍到 1200 点。
7. **`visualStyle` 只读不校验**，可能拼写漂移。可接受到块 E 上枚举为止。
8. **E 块 72 套翻译是长期人工活**，机制先行、批次推进，不承诺全量。

## 13. 文档同步

| 文档 | 改什么 |
| --- | --- |
| `docs/architecture/heron-video-director-adr.md` | 新增「渲染器白名单与三维投影」一节：`canvas2d` / `canvas3d` 两档、为何不用 WebGL、能力门控 |
| `docs/architecture/creative-scene-components.md` | 登记表加 `GLOBE` / `AXIS_3D` / `LAYER_3D` 三行；「新增组件」步骤补 3D 分支说明 |
| `docs/architecture/golden-video-benchmark.md` | 指标加「3D 镜占比」「回读孤儿数字数」 |
| `data/creative-knowledge/README.md` | 目录角色补 `three-reference/`；`reference-cards/` 行补运行时分层 |
| `docs/reference/video-craft/README.md` | 第 45 行「固定 GSAP，其余不引入」改为「固定 Canvas 2D（含手写透视），其余不引入」 |

## 14. 实施状态（2026-12-04）

| 块 | 状态 | 落地位置 | 验证 |
| --- | --- | --- | --- |
| A | 已落地 | `ProfileRegistry.renderMode`、8 份 `profile.json`、`NewsDirectorExecutionStage`、`TrendDistillService`、`three-reference/` 归档 | `ProfileRegistryTest` |
| B | 已落地 | `ShotRenderTools` 剥代码、`tag-card-runtime.mjs` 打标 220 张 | `ShotRenderToolsTest` + dry-run 幂等 |
| C | 已落地 | `creative-scene.js` 投影层与三个组件；`CreativeSceneSpec` 的 `depth` 门控与三个 record | `CreativeSceneSpecTest` + `creative-scene-3d.test.mjs` |
| D | 已落地（第一级） | `heron-recipes/rhythm-templates.md`、`extract-rhythm-cues.mjs` | 15 套 demo 归一化统计 |
| E | 机制已落地 | `compose-tokens.mjs` + `_shared/styles/` 三套 | `compose-tokens.test.mjs` |
| F | 接口已落地 | `ocr-readback.mjs`（引擎外挂，未配则 `skipped`） | `ocr-readback.test.mjs` |
| D3 | 已落地 | `VisualAction.role` + `CreativeSceneSpec.ROLES` 白名单校验；`CreativeDirector.rhythmRole` 按归一化时刻 0.15 / 0.60 / 0.85 填值 | `CreativeSceneSpecTest` + `CreativeDirectorTest` |

### 与设计的偏差（实施后修正）

1. **3D 动作名改了**：`ROTATE` / `MARK_POINT` / `ZOOM_TO` → `SPIN` / `LIGHT_POINT` / `ZOOM`，`TILT` → `TILT_3D`，`FOCUS` → `FOCUS_LAYER`。`ROTATE` 是 2D 通用动作、`MARK` 已被 `TIMELINE` 占用，同名会让 `COMPONENT_MOTIONS` 的配对校验串味。
2. **`spec.camera3d` 未开放**：初值固定在渲染器（`yaw=45°`、`pitch=12°`、`dist=3.2`），视角由 `ORBIT` / `TILT_3D` 调整。组件库要保证同一母题同一画法，开放初始视角等于把构图交回模型。
3. **像素必须先换世界单位**：三个 3D 组件的尺寸乘 `3.2 / min(width,height)` 再投影。漏乘会让 `k≈min(w,h)/dist` 把图形放大数百倍，且一半顶点落到相机后方被判 `depth<=0.05` 整批丢弃——这条是实施时真踩到的，已由 `creative-scene-3d.test.mjs` 守住。

## 15. 返工载体：从「猜上一版是什么」到「读它留下的账本」

### 15.1 问题

第一版落地时，返工预算写成一个三元表达式：

```java
int repairSourceLimit = previousHtml != null && previousHtml.contains("id=\"scene-spec\"")
    ? (previousHtml.contains("\"depth\":\"3d\"") ? 56_000 : 32_000) : 24_000;
```

这一行里塞了三种互相独立的知识：

| 知识 | 现在的来源 | 该由谁决定 |
| --- | --- | --- |
| 上一版是哪种模式产的 | 嗅探 HTML 里的 `id="scene-spec"` / `"depth":"3d"` | 产物自己的谱系 |
| 上一版有多大、其中运行时占多少 | 三个魔法数字 24K / 32K / 56K | 编译器实测算出来 |
| 返工送 HTML 还是送别的 | 隐含在「体积够不够」里 | 载体类型显式分派 |

三条失效路径：

- **序列化配置一变就静默回落**：`JSON.writeValueAsString` 只要开启缩进，`"depth":"3d"` 变成 `"depth" : "3d"`，`contains` 立刻失配，3D 镜掉回 32K，返工退化成从零重画，而且**不报错**。
- **字符数冒充 token**：中文 HTML 与纯 ASCII 代码的字符/token 比差三四倍，同一个阈值对两类内容含义完全不同。
- **只有体积、没有结构**：超限时只能打一条「超过上下文上限」，说不清超的是运行时还是声明，也不知道该裁哪一段。

### 15.2 设计

**产物自带谱系，返工读账本；声明式返工送声明，不送编译产物。**

三件东西：

1. **`CreativeSceneCompiler.Provenance`**：`producer`（`compiler` / `agent`）、`depth`、`htmlChars`、`runtimeChars`、`sceneChars`、`scene`。`scene` 是编译时喂给运行时的声明原文——它是 HTML 的源，比 HTML 小一个数量级。
2. **`index.provenance.json`**：与 `index.html` 同目录同生命周期，编译或 Agent 交付后立刻写。写失败只告警，不阻断出片。
3. **`CreativeScenes.RepairSource`**：`html` + `provenance` 一起作为返工素材。载体按 `producer` 分派，预算按账本算。

载体规则：

| 上一版 | 送什么 | 预算 |
| --- | --- | --- |
| `producer=compiler` | `provenance.scene()`，声明原文 | 不按 HTML 体积算；声明正常 2–3K |
| `producer=agent` 或账本缺失、且本镜无 `scene` | HTML 全文 | `24_000` |
| 账本缺失、但本镜有 `scene` | HTML 全文 | `2_000 + runtimeChars(depth)` |

最后一行是安全阀：账本丢了不该让声明式镜头掉档，用本镜的 `depth` 兜底问编译器要运行时体积。

### 15.3 实测数字（`creative-scene.js` 当前版本）

| 项 | 字符数 |
| --- | --- |
| 全量运行时（含 3D） | 44_533 |
| 2D 裁剪后 | 30_243 |
| 3D 段（`#region 3d`） | 14_290 |

所以 2D 档 = `2_000 + 30_243 = 32_243`，与旧常量 32_000 基本重合；3D 档 = `2_000 + 44_533 = 46_533`，比旧常量 56_000 收紧约 9.5K——**旧值是拍的，新值是量的**，而且 3D 稿实测 45_196 仍装得下。

### 15.4 收益

- 删掉两处字符串嗅探（`id="scene-spec"`、`"depth":"3d"`）和两个魔法数字（32_000 / 56_000）。
- 声明式镜头返工的上下文从四五十 K 降到两三 K，**降一个数量级**；模型改的是源，不是一段生成的运行时。
- 超限日志带 `producer` / `chars` / `limit`，能直接看出是运行时变大还是声明变大。
- 自洽性有测试守着：`spatialRepairSendsTheSceneInsteadOfTheCompiledPage` 断言「预算公式必须装得下它自己编出来的 3D 稿」，运行时再长 10K 这条会先红。

### 15.5 同一个缺陷的第二半：返工锁不住投影维度

账本解决的是 HTML 侧的身份，spec 侧还有一处同源问题：

`CreativeSceneSpec` 的紧凑构造器会把缺失的 `depth` 折成 `"2d"`（第 156 行），
于是「模型没写」和「模型明确写了 2d」在类型里已经不可分。`repairScene` 走 `bindScenes` 时，
三维镜的返工草稿只要没重复声明 `depth`，就会被当成二维镜编译——**球面变平面，画面仍能过闸，没人会发现**。

修法：`bindScenes` 加重载 `(shots, drafts, keepProjection)`，返工传 `true`，投影维度以原镜为准；
初次生成仍传 `false`，维度是模型这一轮的创作决定。
`aRepairDraftWithoutDepthInheritsTheShotProjection` 两头都守：返工时继承 3d，初次生成时 3d 镜收到 2d 草稿必须判不成立、退回 Agent。

### 15.6 未解决

`repairSourceLimit` 仍然用**字符数**而不是 token 数。真正的口径应该由模型侧给出「这张任务卡还能放多少 token」，再由编译器按内容类型估算换算。当前模型客户端没有暴露剩余预算，所以这里保留字符口径，并把换算点收敛到 `DECLARATIVE_SOURCE_BASE` 一个常量上，等预算接口开放后只改这一处。

> 已在第 16 节修复：口径改为 token，字符常量废弃。

## 16. 预算口径：从字符改成 token

### 16.1 为什么字符口径是错的

同样 24_000 字符：

| 内容 | 估算 token | 相对 |
| --- | --- | --- |
| 中文文案为主 | ≈ 24_000 | 4× |
| HTML / CSS / JS 代码为主 | ≈ 6_000 | 1× |

按字符设限等于让中文内容偷偷多用四倍上下文；反过来，英文代码明明装得下却被判超限，退回从零重画。阈值没变，判定却随语言漂移。

### 16.2 做法

`RepairBudget.tokens(String)`：CJK 字符与全角标点各算 1 个 token，其余每 4 字符算 1 个（向上取整）。HTML 的标签、CSS、JS 都是 ASCII，中文只在文案和注释里，混合内容能算得比较准。

两档预算改成 token：

| 档 | 值 | 依据 |
| --- | --- | --- |
| 手写稿整份 HTML | `SOURCE_TOKENS = 9_000` | 原 24_000 字符档按约 20% 中文折算 ≈ 9_600 token，取保守值 |
| 声明式稿 = 余量 + 运行时 | `RUNTIME_BASE_TOKENS + runtimeTokens(depth)` | 余量 1_200，运行时由编译器自述 |

实测（`creative-scene.js` 当前版本）：

| 项 | 字符 | 宽字符 | token |
| --- | --- | --- | --- |
| 2D 运行时 | 30_242 | 587 | 8_001 |
| 3D 运行时 | 44_533 | 900 | 11_809 |
| 3D 段 | 14_290 | 313 | 3_808 |

所以二维档 9_201、三维档 13_009，仍保持「手写档 ≤ 二维整页」的原关系，3D 实测稿 11_974 token 也仍装得下。

### 16.3 为什么还是估算

AgentScope 的 `Model` 只暴露 `modelName`，拿不到上下文窗口；真实 `inputTokens` 要等一轮跑完才由 `PostReasoningEvent.getChatUsage()` 给出。

所以这一版是「口径正确 + 保守档」，不是「精确账单」。校准入口已经存在：`ShotDirectorAgent` 的用量钩子每轮都拿得到真实 `inputTokens`，将来要做「上次实测比例修正本次估算」，从那里接即可，不必再动调用方。

判定仍留一条 `chars / tokens / limit / producer` 四元日志，超限时能直接看出是内容变多还是估算偏差。
