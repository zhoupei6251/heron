# 共享视觉系统：母题清单 + 世界锚点 + 开场逐镜返工

状态：A–C 已实现，单测通过；模型是否真沿用锚点与母题画法尚待五题材真跑验收。关联基线：[creative-engine-baseline.md](../architecture/creative-engine-baseline.md)「第四轮」。

## 问题

五题材真审片 15 个镜头单镜通过，0/5 成片。镜头各自独立创作，只共享世界的三个色值；
`brief()` 已把整份 `VisualBible` 的文字描述喂给每个镜头，文字约束没挡住漂移。
开场联络表（数学）：第 1、3 镜都有"灰锥体"母题，一个是米色画廊里的渐变锥，一个是深蓝夜景里的金色尖塔，画法完全不同。
开场审片一次不过就中止整片（`requirePass`，CreativeScenes `produce`）。

## 设计

### A. 母题清单（结构化，不再只是字符串）

- `VisualBible` 新增 `List<Motif> motifs`；`Motif(id, name, drawing, states)`：
  `drawing` 是固定画法（形状、材质、比例），`states` 是有序状态（如 悬念→机制）。
  保留 `visualMotifs` 字符串列表，不动已冻结产物的读取。
- `ShotPlan` 新增 `motifRefs`（引用母题 id）。`sanitize`、`withScene` 逐字段重建 ShotPlan，必须带上它，否则静默丢失。
- 校验：`motifs` 非空时，每个 `motifRefs` 必须能解析；每个母题至少出现在 2 个镜头（同世界"至少两镜"的同一思路）。
  `motifs` 为空视为旧冻结产物，跳过母题规则；新计划在导演生成路径里强制至少 1 个。
- `CreativeDirector` 里两处重建 `VisualBible` 的方法（`readableWorlds`、`keepKnownCards`）必须透传 `motifs`。
  不留旧构造器，让编译器逼出每个调用点。
- `brief()` 只注入本镜引用的母题："画法固定：…；状态序列：…；本镜演出其中相邻一段，画法不变"。

### B. 世界锚点（两波并行，不是串行）

- 每个世界第一个过审的镜头成为锚点，记录到 `ConcurrentHashMap<worldId, Anchor>`。
- 锚点内容：该镜 `<style>` 块 + 声明式镜头的 `scene-spec` JSON，截断到 4000 字符。
  不整文件塞：HTML 镜头最多 400 行，整文件会挤占返工反馈的上下文。
- 开场镜头本来顺序执行，锚点自然产生。尾段改两波：先并行跑"尚无锚点的世界"各一个镜头，
  再并行跑其余。多出的墙钟约为一个镜头的耗时。
- 后续同世界镜头的目标里追加："同世界已过审镜头 sX 的样式如下，沿用其类名、渐变、阴影与母题画法，不要另起一套"。

### C. 开场逐镜返工 + 审片点名漂移

- 开场审片 `REPAIR` 且有 `repairTargets` 时，只重拍被点名的镜头（复用 `rerenderShot`，反馈为审片意见），
  重混开场再审，最多 `OPENING_ROUNDS = 2` 轮；`REJECT` 或没有点名仍然中止。
- `review()` 的输入补上取样镜头引用的 `motifs`；`QualityReviewer` 系统提示加一句：
  同一母题跨镜画法不一致时在 `findings` 里指出并点名漂移的镜头。漂移因此成为可返工的具名缺陷。

## 不做

- **母题 DSL：不做。** 参考仓库里没有数据化母题 DSL 的先例；最接近的 weilanx `src/library/warm-desk/motifs.tsx` 只是组件模块，huashu 的 `clip_schema.json` 是片段语法 DSL。声明式场景一次过率 1/15，再叠一层 DSL 只会更早撞墙。
- **共享绘制库：不预先建，按下面「收割规则」自下而上长。** 参考仓库的通行做法是「货架，不是清单」：vibe-knowledge-film 的 `vk-kit.js` 只收每条片都会用的件，独有道具留在每片 `film.js`；weilanx 的 `src/library` 只收跨期复用组件，且库不能 import `src/episodes/`。
- 不改声明式编译器与 `creative-scene.js`。

## 共享绘制库收割规则（2026-12-01 补充）

**触发时机**：~~五题材至少一条完整成片通过验收之后~~。已作废：第 5、6 轮真跑 0/5 出片，用户决定先建共享绘制库，架构与分阶段计划见
[2026-12-01-shared-drawing-kit-design.md](2026-12-01-shared-drawing-kit-design.md)。本节其余原则（货架不是清单、晚升规则、边界、许可）继续有效。

**收什么**
- 只收每条片都会出现的件：字幕、片名卡、章节标、光效/闪、转场、底纹。
- 独有道具与母题画法留在单镜 HTML（对应 vibe-knowledge-film 的 `film.js`），不进共享库。
- 同一画法在 ≥2 个镜头或 ≥2 条片重复，才晋升为共享件；首批只收 3–5 个。

**边界**
- 共享库不得依赖单镜/单题材代码（weilanx 规则）。
- 母题仍是 `VisualBible` 的结构化元数据（id/name/drawing/states），画法由单镜 HTML 或共享图元实现；不新增母题 DSL。
- 许可：anything2explainer 为 PolyForm NC、OpenMontage/Frametell 为 AGPL，只学方法，不收录文件。

**参考依据**

| 仓库 | 共享绘制库 | 母题/场景 DSL |
| --- | --- | --- |
| vibe-knowledge-film | `vk.js` + `vk-kit.js`，独有道具在 `film.js` | 无；worlds/visual-grammar 是文档 |
| weilanx | `src/library/`；库不得 import 单期 | `motifs.tsx` 是组件，不是 DSL |
| anything2explainer | `ui.tsx`/`fx.tsx`/`common`/`overlay` | 无；规则是文档与量化脚本 |
| vibe-knowledge | `skills/vibe-knowledge/kit/know.js`（28 个导出，`create → update(t)`） | 无 |
| huashu-art-motion | `scripts/engine/lib/`（仓库根没有 `engine/`）+ `scripts/engine/clips/` | `clip_schema.json` 是片段语法 DSL |
| video-shotcraft | `template/src/aifl/` + `themes/` | 无；卡片是 md + demo |
| openmotion | `library/components/registry` + skills | 无 |
| vibe-knowledge-video | 无（模板 + 风格指南） | 无 |

## 测试

- 契约：母题引用不存在、母题只出现 1 镜、旧产物无母题三种情形。
- 透传：`readableWorlds`、`keepKnownCards`、`sanitize`、`withScene` 后 `motifs`/`motifRefs` 不丢。
- 纯函数：锚点提取（含无 `<style>`、超长截断）、分波调度（已有锚点的世界不再占首波）、`brief()` 只含本镜母题。
- 开场返工依赖渲染与真审片，单测覆盖不到，靠五题材真跑验收。

## 风险

1. 模型是否真会沿用锚点样式是赌注，没有程序化保证；验收看开场通过率与审片 `continuity` 分数，不看代码覆盖。
2. 多一波墙钟；开场返工最多再加 2 轮 × 被点名镜头 × 4 次尝试的模型调用。
3. `ShotPlan` 增到 17 个组件，已经偏胖；这次不拆，记一笔。

## 实施顺序（同文件，串行做）

A 契约与注入 → B 锚点分波 → C 开场返工与审片提示；每步先写红灯测试、只跑受影响切片。
