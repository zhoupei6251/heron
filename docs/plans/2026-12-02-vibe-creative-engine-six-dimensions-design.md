# Vibe Creative Engine 六维收尾：叙事语法 / 输出规格 / Recipe Runtime / Golden 基准

状态：2026-12-02 brainstorm 定稿。输入：[gpt_3.md](../reference/root/gpt_3.md)（外部架构建议）。关联：[Vibe 单线业务设计](2026-12-02-vibe-single-line-business-design.md)、[术语对齐](2026-12-02-vibe-terminology-and-model-alignment.md)、[六步流差距分析](2026-12-02-vibe-six-step-flow-gap-analysis.md)、[视觉上限三件事](2026-11-30-creative-world-and-review-design.md)。

## 1. 背景与范围

gpt_3.md 提出六维创作模型（证据来源 × 叙事语法 × 口播模式 × 视觉世界 × 镜头技法 × 输出规格）。对照仓库现状：

| 维度 | 现状 | 判定 |
| --- | --- | --- |
| ① 证据来源 | `kind`/`sourceType` 双写、`productionBrief`、pending 证据闸、单线收敛 Phase A–D | ✅ 已落地 |
| ② 叙事语法 | 契约无 `storyGrammarId` | ❌ 本轮补 |
| ③ 口播模式 | `audioMode(NO_VOICE/VOICE)` + `narrationReason` 按需开关 | ✅ 已落地 |
| ④ 视觉世界 | `World` 契约、2–5 个硬校验、对比度校验、逐镜绑定 | ✅ 已落地 |
| ⑤ 镜头技法 | `RecipeCard` + `recipeRefs` + 声明式场景 + heron-kit | 🔶 本轮升级为目录式 Recipe |
| ⑥ 输出规格 | `VideoSpec` 只有宽高/fps，非导演可组合维度 | ❌ 本轮补 |

另有 Golden 成片基准（gpt_3 Phase 0）未建立。Reference Intelligence 已有独立计划（[vibe-video-reference-learning-plan](done/2026-12-02-vibe-video-reference-learning-plan.md)），不并入本轮。

**事实修正**：gpt_3 假设 heron 是横屏、竖屏是「后置项」；实际 `VideoSpec.VERTICAL_NO_VOICE` = 1080×1920，`CreativeTimeline` 模板写死竖屏。本轮后置的是**横屏 16:9**。

## 2. Block 1：叙事语法 + 输出规格进契约

### 2.1 叙事语法（Story Grammar）

- `CreativeBrief` 增加 `storyGrammarId` 字段。
- 八种语法 id 作为 `CreativeContracts` 内白名单常量：`mystery` / `dilemma` / `mechanism` / `story-journey` / `challenge` / `investigation` / `comparison` / `scale-journey`。
- 硬校验：`storyGrammarId` 必填且在白名单内；契约校验失败照例抛 409 `creative_contract_invalid`。
- 导演提示词（`CreativeDirector`）要求：从八种中选一个 + 一句话理由（理由进 brief 现有字段，不新增）。
- 制片侧偏好走 `productionBrief.expressionHints.preference`（已有通道），不新增字段。

### 2.2 输出规格（Output Profile）

- 契约新增 `OutputProfile` record：`profileId / width / height / fps / durationRangeMs / narrationPolicy / enabled`。
- 白名单表：V1 只启用 `vertical-60-90s`（数值等值现状 1080×1920 / 30fps / 60–90s / NO_VOICE）；`landscape-16-9` 登记但 `enabled=false`，导演选它即契约拒绝（理由：规格未启用），横屏渲染适配后续立项。
- `durationMs` 的 60–90s 硬校验改为按所选 profile 的 `durationRangeMs` 查。
- `VideoSpec.VERTICAL_NO_VOICE` 保留为旧产物兼容读回；新冻结一律带 profileId。

### 2.3 审片挂钩

- `QualityCriteria` 增加一条语法兑现检查：按所选语法的最小承诺抽查（如 `mystery`：画面是否真的先藏后揭）。不做按语法定制的全套审片维度。

### 改动面

`CreativeContracts`（字段 + 校验）、`CreativeDirector`（提示词）、`QualityCriteria`（一条）、`CreativeContractsTest` / `CreativeDirectorTest` 夹具补字段。

## 3. Block 2：Recipe Runtime（目录式五件套）

现状：`data/creative-knowledge/reference-cards/heron-recipes/` 已有 4 张卡（单文件：frontmatter + 意图 + 完整 HTML 骨架），`data/tools/benchmark/verify-recipes.mjs` 已能提取骨架跑 check + draft 渲染 + measure。本轮把卡片仓库升级为目录式五件套。

### 3.1 目录结构 `data/creative-knowledge/recipes/<recipeId>/`

| 文件 | 五件套 | 说明 |
| --- | --- | --- |
| `recipe.json` | Metadata | id、version、category、supportedWorlds、inputSchema、runtime=hyperframes、deterministic、qualityChecks |
| `index.html` | Executable Component | 调 HeronKit 原语，token 驱动不写死色值（与 verify 脚本 TOKENS 约定一致） |
| `preview.png` | Preview | verify 脚本 draft 渲染自动产出，不手工画 |
| `assert.mjs`（可选） | Tests | 共享 check/render/measure 之外的本卡断言（如 reveal：遮罩确实移动、count 到达终值） |
| `NOTES.md` | Quality Notes | 什么情况好用、什么情况容易失败 |

### 3.2 首排 8 张 P0

kinetic-typography、number-counter、chart-growth、object-morph、multiply、particle-flow、camera-push-pull、match-transition。全部用 HeronKit 现有原语组合实现；现有 4 张（reveal/fork/entropy/scale-cross）迁移进新目录计入批次，不重做。

### 3.3 接线（两处，不改 SceneCompiler）

1. `ShotRenderTools.candidates()`：recipes 目录成为候选源之一，读 `recipe.json` 生成 `RecipeCard`（id + summary）。
2. 镜头 `recipeRefs` 命中 recipe 时，shot director 经 `read_reference_card` 读到 `index.html` 骨架作底版——沿用现有读卡机制。

### 3.4 质量闸

`verify-recipes.mjs` 指向新目录并产出 `preview.png`；改 kit 或加卡必须全绿（现有约定延续）。

## 4. Block 3：Golden 成片基准（机制 + 2 题材首轮）

### 4.1 基准登记册 `docs/architecture/golden-video-benchmark.md`

固定 schema（对齐 gpt_3 Phase 0）：日期 / 题材 / 叙事语法 / 视觉世界 / 输出规格 / 任务 ID / 成片 MP4 路径 / `measure.mjs --gate` 结果 / 单镜通过率 / 每镜重试次数 / 模型与渲染耗时 / 失败定位 / 结论（基线达标 or 待修）。

每轮真实跑批追加一条，不覆盖历史——基线是序列，不是单点。

### 4.2 首轮 2 题材

数学 + 心理（11-30 验收 psychology 已过、math 有 75.1s 样片底子；history/economics 的 LUFS 限幅已修但排第二批）。走现有真实管线提交，成片过 `measure.mjs --gate`，结果写入登记册。

### 4.3 明确不建

自动化基准 dashboard、按题材固定判定脚本。登记册 + measure gate 够用，五题材跑齐后再议自动化。

## 5. 实施顺序与提交切分

1. `feat(heron)`: Block 1 契约两维度 + 校验 + 提示词 + 测试（独立提交）
2. `feat(heron)`: Block 2 recipes 目录迁移 + 8 张 P0 + candidates 接线 + verify 更新（独立提交）
3. `feat(heron)`: Block 3 基准登记册 + 数学/心理首轮实测（实测与文档可同提交）
4. 每块完成即跑对应验证：Block 1 编译 + 契约测试；Block 2 `verify-recipes.mjs` 全绿；Block 3 measure gate + 登记册完整。

## 6. 明确不做

- Reference Intelligence 并入（已有独立计划）。
- 横屏 16:9 渲染适配、字幕版式、审片采样适配（契约登记但不启用）。
- 素材图授权闸（六步流差距分析已定：等真实题材需要再立项）。
- 自动化基准 dashboard / 题材判定脚本。
- 按语法定制全套审片维度。
