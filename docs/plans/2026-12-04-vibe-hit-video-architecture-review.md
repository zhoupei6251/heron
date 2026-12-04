# Vibe 视频线体检与爆款架构升级设计

状态：2026-12-04 体检 + 设计（分析文档，不改代码）。
核对范围：`dev` 分支 `486325c6e`，工作区有未提交的图文/OSS 改动，不在本文范围。
关联：[Vibe 单线业务设计](2026-12-02-vibe-single-line-business-design.md)、[术语与模型对齐](2026-12-02-vibe-terminology-and-model-alignment.md)、[创意引擎基线](../architecture/creative-engine-baseline.md)、[Golden 成片基准](../architecture/golden-video-benchmark.md)、[爆款学习闭环](2026-11-24-burst-learning-loop-design.md)。

## 0. 一句话结论

**生产架构已经成型，但「能稳定出片」尚未达成，「爆款」更不在当前能力范围内。**
现在的系统是一台合格的质量闸机器：证据、契约、分镜、审片、返工、成本、可观测都在；缺的是**注意力工程**——前 3 秒钩子、微节拍、结尾回环、封面标题、发布后留存信号，以及把这些信号接回选题的飞轮。

判断依据不是感觉，是 Golden 登记册：math 跑了 28 轮才出 1 条完整验收片；psychology 跑了 15+ 轮仍是 0 条；history / economics / ai 没有完整成片记录。

## 1. 现状体检

### 1.1 产品与流程（已定，不再摇摆）

对外只有 **Vibe 知识视频**一条产品线。`kind` / `sourceType` 是证据来源与取证闸，看板/动画是表达方式，`vibe_video` 是执行队列。三层模型（作品 → 证据 → 表达）和制作单（question / evidence / mustExplain / expressionHints）已经写进代码：`ProductionBrief` 与 `CreativeBrief` 都在冻结路径上。

端到端闭环：

```
候选 / 人工题目
  → 制片 Agent 出制作单（证据 pending 则冻结前拒：brief_evidence_pending）
  → 导演出创意契约 + 12s 开场试片
  → 开场审片 PASS 后并行拍剩余镜头
  → 单镜审片 / 镜头组审片 / 整片审片
  → 混音（-16 LUFS）+ 卡点校验 + 封面
  → 人工发布闸（自动模式只按 §3.10 逐源开启）
```

### 1.2 代码架构（已落地）

按域分包的模块化单体，500+ Java 文件、6 万行：

| 域 | 职责 | 体量 |
| --- | --- | --- |
| `kernel` | Run/Task/Attempt/Event、租约、恢复、成本、产物 | 22 文件 / 2,712 行 |
| `content` | 选题、来源、研究、数据集、知识包、图文、趋势 | 122 文件 / 20,378 行 |
| `studio` | 导演、分镜、渲染、审片、媒体资产 | 77 文件 / 21,552 行 |
| `distribution` | 发布适配、库存、回执 | 10 文件 / 1,115 行 |
| `app` / `api` / `domain` / `persistence` | 入站、用例接口、模型、Mapper | 293 文件 |

依赖方向有 `PackageBoundaryTest` 固化。已知债务：`studio.production` 仍有约 52 个类同包，`content -> studio` 和 `studio -> distribution` 还有反向依赖。

**这是一套能长期维护的骨架**，比 GitHub 上多数「一句话出片」项目的工程完整度更高。问题不在骨架。

### 1.3 产能与质量实测（关键）

Golden 登记册截至 2026-12-03：

| 题材 | 有效跑次 | 结果 | 主要卡点 |
| --- | ---: | --- | --- |
| math | 28 | **1 条验收通过**（75.1s / 1080×1920 / 30fps / 13 镜 / 248s 生产 / 审片 score 84.25） | 母题几何、层数递进、版式闸打地鼠 |
| psychology | 15+ | 0 条 | 天平跨镜漂移、砝码数量接续、开场联审、整片比例呼应 |
| history | 0 条完整片 | — | 2026-12-01 开场审片结果解析失败 |
| economics | 0 条完整片 | — | 同轮未完成 |
| ai | 0 条完整片 | — | 同轮未完成 |

细节必须说清：

- math 那条「验收通过」的 measure gate 实际是 **exit 1**，只有响度没过（-16.2 vs 默认 -14 口径冲突）。按登记口径它算通过，但不是全绿。
- psychology 从 12-03 第 10 跑起改用固定分镜 + 组件库，开场 4/4 首次过单镜、开场闸 1 轮 PASS，**说明组件化方向有效**；倒在整片闸的「比例横条不可见 / 同质复读 / 结尾缺两倍元素」。
- 失败原因高度集中，不是随机：**跨镜母题一致性、主体尺度可读性、动作是否真的发生、审片意见是否可执行**。这四类占了绝大多数返工。

换算成产能：一条 75 秒片约 4 分钟渲染+审片，但**有效出片率约 3.6%（1/28）**。这个数字决定了「爆款实验」现在做不起来——没有足够样本，任何选题/钩子结论都是噪声。

### 1.4 爆款相关能力盘点

已有的，比很多人以为的多：

| 能力 | 现状 | 位置 |
| --- | --- | --- |
| 选题六维评分 | 受众价值 25 / 故事张力 20 / 证据 20 / 新颖 15 / 时效 10 / 视觉 10；三条硬门禁（重复、样本不足、合规） | `OpportunityScoringConfig`、`OpportunityGate` |
| 钩子字段 | `CreativeBrief.hook` 已存在，契约要求非空 | `CreativeContracts` |
| 情绪节拍 | `StoryBeat(purpose, audienceEmotion, intensity)` | `CreativeContracts` |
| 爆款拆解 | `heron_trend_video` → 选样 → 下载 → `rea-video decompose` → ReActAgent 归纳技法卡 → `heron_reference_card` raw 草稿 | `TrendLearnService` |
| 表现归因 | template / line / angle / source / column / kind / chart / duration / weekday / signal 十维；L0–L4 证据等级；中位数 + 离群样本单列 | `MetricInsightAnalyzer`、`NewsPerformanceInsightVo` |
| 封面 | 首屏运动最大帧 → 原比例封面 + 1080 方图，纯色/尺寸闸 | `NewsCover` |
| 成本与刹车 | 模型调用成本闸、发布回执告警（2026-12-04 提交） | 9b27d6084 |

缺的，也明确：

1. **钩子没有类型、没有评分、没有首帧承诺**。`hook` 只是一句话，契约只校验非空。写「一个反常识问题」和写「你以为 X，其实 Y」在系统里没有区别。
2. **节奏只有卡点，没有微节拍**。现有 `BeatAnalysis` 管的是「切点落在 BGM 小节线」，不是「每 2–3 秒必须换一次信息/主体/问题」。前者是音画同步，后者才是留存。
3. **结尾没有回环设计**。`endingIdea` 有，但没要求结尾回扣开头。爆款短片的 completion > 100% 靠的就是这个。
4. **封面是抽帧，不是钩子封面**。现在选「运动量最大的一帧」，但爆款封面要的是「标题 + 反差数字 + 一眼看懂的利益点」。抽帧只能保证不糊，不能保证想点。
5. **反馈信号太薄且靠人工**。`RawSample` 只有 plays / completionRate / likes，且注释写明「人工回填的采样行」。没有 5s 留存、分享、评论语义，就无法判断是「标题骗进来」还是「内容真留人」。
6. **学习闭环只到技法，不到因果**。TrendLearn 学的是镜头/节奏/信息密度（技法卡 8 字段），没学「什么钩子 × 什么结构 → 什么留存」。技法卡进导演货架还要人工确认，目前没有批量跑通的证据。

## 2. 判断：为什么「过闸」不等于「爆款」

把一条 Vibe 视频的生死拆成三层漏斗：

```
可生产  ──技术闸──→  可发布  ──注意力──→  可传播
（渲染成功）        （合规/质量/响度）      （前3秒/节奏/情绪/分享）
```

现有系统的全部闸都在前两层，而且做得很好。第三层几乎没有可执行定义。

这不是「再加几个 prompt」能解决的。第三层需要**和现有契约同级的结构化对象**，否则导演每次都自由发挥，审片也无从判定。

外部证据也指向同一结论。Pixo 对 50+ 开源视频流水线的评测原话：*one-click output is watchable, not publishable；跨镜一致性、音画同步、叙事节奏正是全自动崩掉的地方*。ViMax 的论文同样把「跨镜一致性」当核心问题，而不是生成质量。

所以路线必须是：**先修出片率（工程），再加吸引力层（内容），最后接反馈飞轮（数据）**。顺序不能反——出片率 3.6% 的时候做爆款实验，等于用一条样本猜规律。

## 3. 外部对标：GitHub 上取什么

star 数为 2026-11 至 12 搜索快照，仅表示关注度，不是质量认证。

### 3.1 已经在用 / 已评估

| 项目 | 规模 / 许可 | 我们已取什么 | 结论 |
| --- | --- | --- | --- |
| [HyperFrames](https://github.com/heygen-com/hyperframes) | ~82–93k / Apache-2.0 | 渲染引擎 + 31 件组件 + 镜头货架 | **继续用**，不换 |
| [video-shotcraft](https://github.com/Vincentwei1021/video-shotcraft) | ~7–24k / Apache-2.0 | 125 张镜头配方卡 | 已收录 |
| [huashu-art-motion](https://github.com/alchaincyf/huashu-art-motion) | MIT | 57 张风格配方 + 9 份解说语法 | 已收录 |
| [mg-styles-15](https://github.com/Vincentwei1021/mg-styles-15) | MIT | 15 套 MG 风格源码 + cue 表 | 已收录 |
| [vibe-knowledge](https://github.com/andyhuo520/vibe-knowledge) | ~446–842 / MIT | 组件、质检、节拍表、facts/sources schema | 已收录 |
| [rea-video](https://github.com/JuneYaooo/rea-video) | ~14–15k / Apache-2.0 | 逐镜拆解 + 复刻计划 | 已接入 TrendLearn |
| [OpenMontage](https://github.com/OpenMontageInc/OpenMontage) | ~84k / AGPL-3.0 | 预算、墙钟、返修上限、review_focus / success_criteria | 方法已借，成本闸已落地；**代码不碰**（AGPL） |
| [vibe-knowledge-film](https://github.com/HeyChengC/vibe-knowledge-film) | ~1.6k | 视觉风格、导演分镜 | 已评估 |
| [hypit](https://github.com/hypit-ai/hypit) | ~32k / 修改版 Apache | **只借方法，不收录任何文件** | 换脸/搬运/洗稿与原创边界冲突，红线不动 |

### 3.2 新增值得取（按对我们的价值排序）

| 项目 | 规模 / 许可 | 它解决什么 | **我们取什么** | 不取什么 |
| --- | --- | --- | --- | --- |
| [ViMax](https://github.com/HKUDS/ViMax) | ~5.6–12.3k / MIT | 9 层 agentic 长片：脚本理解 → 分镜 → 资产索引 → 一致性追踪 → 合成；依赖图暴露镜头级并行 | **镜头依赖图 + 一致性状态追踪**：把「母题/世界/道具」做成可查询状态，而不是每镜重新描述；并行调度按依赖图而不是按段 | 角色/小说长片、多机位模拟、视频模型后端 |
| [Jellyfish](https://github.com/Forget-C/Jellyfish) | ~5.1–6.5k / Apache-2.0 | 竖屏短剧工厂：global seed + 资产复用，解决角色漂移 | **global seed + 母题资产库**：同一母题跨镜/跨世界只换配色与光照，几何与连接方式锁死 | 短剧产线、ControlNet/口型、时间线编辑器 |
| Edit Master Skill（`dani-devlop/edit-master-skill`，仅媒体报道，仓库与许可待核实） | 报道称 v1.0.0 | 47 个 hook 公式 + 5 维 hook 评分（specificity / address / stakes / curiosity / brevity）+ retention cliff/slide 检测 + EDL | **hook 评分五维 + retention 三分类（leak / cliff / slide）**，改写成我们自己的契约和审片口径 | 不引它的工具链；核实前只作方法参考，不收录文件 |
| [youtube-video-analyst](https://github.com/shipshitdev/library)（skill，仓库 ~30 star） | 无独立 star | 爆款 transcript 四层拆解：hook / retention / payoff / share trigger，输出 scorecard | **把 TrendLearn 技法卡从 8 字段扩成四层**：钩子类型、留存机制、情绪 payoff、分享触发 | 不引 5000+ 样本的营销话术；不把「模式」当因果 |
| [explainroo](https://github.com/vincentsch/explainroo) | 无 star 数据 / 开源 | 本地一句话科普：Kokoro TTS + Whisper 词级对齐 + Rough.js + 虚拟相机 | **词级对齐 + 虚拟相机推拉**：字幕/动作绑定到具体词，而不是整镜时间窗 | 本地小模型 TTS、Chrome 逐帧截图的性能路径 |
| [explainer-video](https://github.com/manoletre/explainer-video) | 无 star 数据 / 开源 | 论文 → 3b1b 风格 Manim 视频；语音回读算 WER，超 15% 打回 | **语音回读质检**：TTS 后回转录，WER 超标重合成 | Manim 引擎（与 HyperFrames 双引擎是负资产） |

补充判断：

- **MoneyPrinterTurbo（~120k）不取**。素材拼接 + 文案洗稿，是上一代形态，和「程序化原创画面」的定位冲突。
- **Remotion（~72–76k）/ Motion Canvas（~19.8k）/ Revideo（~4.2k）不引**。不是不好，是我们已经有 HyperFrames + GSAP + 声明式场景；再加一套 React 渲染等于维护两条 Profile，而当前连一条的跨镜一致性都没收敛。
- **OpenMontage 的「参考视频 → 多套提案」暂不做**。它是新产品能力，不是补现有链路；等 TrendLearn 的技法卡能稳定反哺导演再说。

### 3.3 结论：该学的不是「生成」，是「注意力」

GitHub 上真正稀缺的不是视频生成器（50+ 条流水线），而是**可判定的注意力方法**：hook 五维、retention cliff、四层拆解、词级对齐、loop ending。这些恰好是 Heron 当前最缺、且不需要换引擎就能加的东西。

## 4. 目标架构：Vibe Attention Layer

### 4.1 总图

```
L0 证据与选题（已有）
  候选池 → 六维评分 → 制作单（question / evidence / mustExplain）
        │
        ▼
L1 注意力设计（新增，纯契约，不渲染）
  HookPlan → BeatMap → PayoffPlan → LoopEnding → CoverBrief
        │
        ▼
L2 创意契约与分镜（已有）
  CreativeBrief → VisualBible → Storyboard → ShotPlan
        │
        ▼
L3 生产与质量（已有）
  声明式场景 / HTML → 单镜审片 → 整片审片 → 混音 → 卡点 → 封面
        │
        ▼
L4 发布与反馈（补信号）
  5s 留存 / 完播 / 分享 / 评论语义 / 播放 → ViralAttribution
        │
        ▼
学习飞轮（已有 TrendLearn，扩四层）
  爆款拆解 → 技法卡 → 参考卡 → 导演货架 → 下一批选题
```

关键原则：**L1 只产出结构化契约，不产出画面**。它必须能在写稿阶段就否决，而不是渲染完再打回。

### 4.2 新增契约（与现有对象对齐，不另起一套）

**1. `HookPlan`（挂到 CreativeBrief，替换裸 `hook` 字符串）**

```json
{
  "type": "counterintuitive | number_shock | identity_callout | conflict | visual_spectacle",
  "firstFramePromise": "第一帧观众看到的具体画面/数字",
  "curiosityGap": "观众此刻想知道但还不知道的那一件事",
  "score": {
    "specificity": 0,
    "address": 0,
    "stakes": 0,
    "curiosity": 0,
    "brevity": 0
  },
  "hookText": "前 3 秒字幕原文"
}
```

闸：五项各 0–5，总分 < 18 退回重写；`hookText` 与 `firstFramePromise` 必须能被首镜的 `caption` / `composition` 兑现，否则契约拒（沿用现有「字幕写了动作就必须发生」的口径）。

**2. `BeatMap`（扩展现有 StoryBeat，不新建表）**

```json
{
  "beats": [
    { "atMs": 0, "change": "主体/问题/尺度/世界", "rehook": "这一拍重新抓住观众的点" }
  ],
  "maxGapMs": 3000,
  "payoffAtMs": 52000,
  "payoffEmotion": "awe | surprise | relief | anger | curiosity"
}
```

闸：任意两个 `change` 之间 ≤ 3000ms；`payoffAtMs` 必须落在全片 65%–85%；`payoffEmotion` 必须与 `StoryBeat.audienceEmotion` 的最高强度拍一致。

**3. `LoopEnding`（扩展 `endingIdea`）**

```json
{
  "loopBack": "结尾最后一帧如何回到第一帧的问题/画面",
  "shareTrigger": "观众会转发给谁、为什么",
  "finalLine": "最后一句话"
}
```

闸：`loopBack` 非空；最后一镜的 `composition` 必须包含首镜母题的至少一个元素（结构对应，不是配色相同）。

**4. `CoverBrief`（挂到 NewsCover 之前）**

```json
{
  "headline": "封面主文案，≤12 字",
  "contrast": "封面上的反差数字/对比",
  "variants": 3,
  "selected": "variant-2",
  "reason": "为什么这一版更想点"
}
```

闸：3 版候选；主文案 ≤12 字；必须包含一个数字或一个反常识短语；封面不是纯抽帧，文字层由模板渲染。保留现有 `NewsCover` 的运动帧作为底图，不推翻。

**5. `RetentionSignal`（扩展 NewsPerformanceInsightVo）**

```json
{
  "plays": 0,
  "completionRate": 0.0,
  "fiveSecondRetention": 0.0,
  "shares": 0,
  "comments": 0,
  "commentKeywords": ["..."],
  "source": "manual | douyin_open_api"
}
```

先在人工回填里补齐 5s 留存 / 分享 / 评论三项；自动回流作为 P2。归因维度新增 `hookType` / `beatDensity` / `loopBack` / `coverVariant`。

### 4.3 与现有代码的映射（最小改动面）

| 新对象 | 落点 | 改动性质 |
| --- | --- | --- |
| `HookPlan` | `CreativeContracts.CreativeBrief` 增加可选字段；`ProductionBrief.ExpressionHints` 增加 `hookType` 偏好 | 扩展 record + 契约校验，不改表 |
| `BeatMap` | `CreativeContracts.StoryBeat` 增加 `change` / `rehook`；新校验类 `AttentionContract` | 新增校验，不改现有字段 |
| `LoopEnding` | `CreativeBrief.endingIdea` 旁增加 `loopBack` / `shareTrigger` | 扩展 record |
| `CoverBrief` | `NewsCover.create` 之前生成；`NewsCover` 只负责底图 | 新增生成步骤，渲染链不变 |
| `RetentionSignal` | `NewsPerformanceInsightVo.RawSample` 加三字段；采样表加三列（Flyway） | 加列，不删旧列 |
| 四层技法卡 | `TrendLearnService` 的技法卡字段 + `prompt/trend-learn/technique-card.md` | 扩字段，不改状态机 |

**不新增** `ProductionBizType`、不新增渲染 Profile、不新增第二套 RBAC。

## 5. 落地路线

### P0（本周，先把「吸引力」变成可判定）

1. **`AttentionContract` + `HookPlan` 进制作单**：写稿阶段就卡，HookScore < 18 不进入导演。这一步不花渲染钱。
2. **封面从抽帧改为 `CoverBrief` + 3 版**：保留运动帧底图，加文字层模板；封面主文案进审片。
3. **Golden 登记表加 4 列**：`hookType`、`beatDensity`（每秒变化数）、`loopBack`、`coverVariant`。没有这四列，后面无法归因。
4. **采样表补 3 列**：`five_second_retention`、`shares`、`comments`，先人工回填。

验收：math / psychology 各 3 条，HookScore ≥ 18/25；人工盲评「愿意看完」≥ 60%；封面 3 版中至少 1 版被人工选中。

### P1（2–4 周，把学习和生产接上）

1. **TrendLearn 技法卡扩四层**：hook / retention / payoff / share，字段与 `AttentionContract` 对齐；拆解报告里必须给出「这个钩子我们能复用什么、不能复用什么」。
2. **技法卡 → 参考卡 raw → 人工确认 → 导演 prompt**：现在链路只到 raw，补一个「确认后自动进候选卡池」的动作。
3. **镜头依赖图 + 母题 seed**：借 ViMax 的依赖图、Jellyfish 的 global seed；把 `Motif` / `World` 从「文本声明」升级为「可查询状态 + 固定几何 + 只换配色」。
4. **retention cliff 检测（离线）**：对成片做 1s 粒度运动/信息密度曲线，标出「可能划走」的点，进审片报告，不参与硬闸。

验收：新片 HookScore 平均提升 ≥ 20%；开场 3 秒人工留存小样本 ≥ 行业基线；心理学题材出片 ≥ 1 条完整验收。

### P2（1–2 月，飞轮）

1. **平台指标自动回流**：抖音开放平台/创作者中心能拿到的字段优先；拿不到的继续人工回填，但字段固定。
2. **因果归因**：`hookType × completionRate`、`beatDensity × fiveSecondRetention`、`loopBack × replay`；样本 < 30 条只给「观察」，不给「策略」。
3. **每周自动出「爆款拆解 + 下周选题建议」**：拆解走 TrendLearn，选题建议走六维评分 + 上周归因。

验收：一条片从选题到发布 ≤ 30 分钟无人值守（发布仍人工确认）；单条播放中位数连续 4 周提升。

## 6. 验收指标（比「感觉好看」硬）

| 层级 | 指标 | 当前 | P0 目标 | P2 目标 |
| --- | --- | ---: | ---: | ---: |
| 工程 | 有效出片率（完整验收 / 跑次） | 3.6%（1/28 math） | ≥ 30% | ≥ 70% |
| 工程 | 单条生产耗时 | 248s（13 镜） | ≤ 240s | ≤ 180s |
| 内容 | HookScore（25 分制） | 未统计 | ≥ 18 | ≥ 21 |
| 内容 | 开场 3s 人工留存 | 未统计 | ≥ 60% | ≥ 75% |
| 传播 | 5s 留存 | 未采集 | 有数据 | 高于账号基线 |
| 传播 | 完播率 | 未采集 | 有数据 | 高于账号基线 |
| 学习 | 技法卡 → 导演采纳 | 仅 raw | 人工确认 ≥ 3 张/周 | 自动候选 ≥ 5 张/周 |

注意：传播指标依赖真实账号样本，**没有 30 条以上同账号样本之前，只能叫观察，不能叫结论**。这条与 `NewsPerformanceInsightVo` 的 L0–L4 口径一致。

## 7. 不做什么

- 不引入 Remotion / Motion Canvas / Manim 第二渲染引擎。
- 不做「一句话生成短剧」「小说转视频」；与知识视频定位冲突。
- 不做换脸、搬运、洗稿、复刻他人画面（hypit 红线）。
- 不追求全自动发布；发布闸仍按业务规格 §3.10。
- 不做「3 套画风全渲染给人挑」；成本三倍，且无人值守形态没有人挑。
- 不为「表达方式」新增 `ProductionBizType` 或独立 Pipeline。
- 不把 HookScore 做成「模型打分就算过」；必须与首镜字幕/构图可兑现性交叉校验。

## 8. 风险与诚实边界

1. **审片模型能力是上限**。当前视觉审片用 `deepseek/deepseek-v4.1-flash`，它能判「主体过小/文字被遮/跨镜漂移」，但判不了「这个钩子好不好看」。HookScore 只能由文本模型 + 人工小样本校准，不能假装客观。
2. **声明式场景表现力不足**。组件化方向（psychology 第 10 跑开场 4/4 首次过）是对的，但复杂动作仍会回退 HTML，而 HTML 是母题漂移的根因。P1 的「母题 seed + 固定几何」是这条的解，不是可选项。
3. **出片率和吸引力会抢资源**。先修出片率，再做 HookScore，顺序反了会得到「很会起标题但出不来片」的系统。
4. **外部项目的 star 数与真实性**。本文 star 数为搜索快照；Edit Master Skill 只有媒体报道，仓库与许可待核实，**在核实前不收录任何文件、不写进生产依赖**。
5. **本文没有跑任何新片**。所有产能数字来自 Golden 登记册与已提交文档，不代表当前工作区（含未提交改动）的实际行为。

## 9. 下一步（可立即执行）

1. 在 `CreativeBrief` 增加 `HookPlan` 可选字段 + `AttentionContract` 校验（不碰渲染）。
2. `ProductionBrief.ExpressionHints` 增加 `hookType`，制作单可给偏好。
3. Golden 登记表加 4 列，采样表加 3 列（Flyway 迁移）。
4. 用 math 与 psychology 已冻结的分镜各跑 1 条对照：只改 HookPlan/封面，不改渲染，验证「写稿阶段否决」是否真的省时间。

前三项都是低风险、可回退的契约扩展；第 4 项是这套设计是否成立的第一个证据。

## 10. P0 实施状态（2026-12-04）

P0 四项代码已落地，未提交 git；工作区另有大量非本轮的预存改动，未归入本轮。

| 项 | 状态 | 落点 | 已验证 | 未验证 |
| --- | --- | --- | --- | --- |
| P0-1 HookPlan | 完成 | `CreativeContracts` 增 `HookPlan/HookScore`，`CreativeBrief.validate` 卡类型/字数/五维/总分 18；`CreativeDirector.NARRATIVE` 增字段并在 `brief()` 失败重灌重试；`ProductionBrief.ExpressionHints` 增可选 `hookType` | `CreativeContractsTest` 4 个边界用例 + `CreativeDirectorTest` 低分 10→重试后 20 通过 | 真实模型是否稳定给到 18 分以上未统计 |
| P0-2 三版钩子封面 | 完成 | 新 `CoverBrief`；`NewsCover` 抽 5 候选帧、围绕运动最大帧出 3 版、Java2D 文字层、`cover-brief.json`、gate measured 带 headline/variants/selected；字体从 work 向上找 `data/fonts` | `NewsCoverTest` variants=3、selected=v2、纯色拒绝 | 真实封面视觉未人工验收；非 vibe 新闻线也会出三版，行为变化未确认 |
| P0-3 Golden 登记 | 完成 | `golden-video-benchmark.md` 增 `hookType/beatDensity/loopBack/coverVariant` 说明与「注意力登记」子表 | 文档检查 | 历史行不补造；本轮未跑新 Golden |
| P0-4 采样补列 | 代码完成 | `V66__news_metric_five_second_retention.sql`；实体/BO/VO/Mapper/XML/Analyzer/Service 贯通 fiveSecondRetention/comments/shares | 3 个指标相关单测 exit 0 | 迁移未在真实 MySQL 执行；现网 schema 兼容未验证 |

回归：`CreativeDirectorTest`、`CreativeContractsTest`、`NewsCoverTest`、`MetricInsightAnalyzerTest`、`MetricInsightPreferenceTest`、`NewsMetricAttributionMappingTest`、`NewsDeliveryRenderTest`、`VibeStageStateTest` 均 exit 0。

下一步不是继续加代码，而是按第 6 节跑 P0 验收：math / psychology 各 3 条，记录 HookScore、封面选中版、5s 留存回填；出片率没有从 3.6% 抬起来之前，不进入 P1。

## 11. P1 实施状态（2026-12-04）

P1 四项代码已落地，未提交 git；验证与 P0 合并到同一轮真实跑片。

| 项 | 状态 | 落点 | 已验证 | 未验证 |
| --- | --- | --- | --- | --- |
| P1-1 技法卡四层 | 完成 | `TrendTechniqueCard` 增 `notReusable` 与 `HookLayer/RetentionLayer/PayoffLayer/ShareLayer`；旧 9 参构造保留，四层缺失时按旧字段降级；`technique-card.md` 要求四层输出；技法卡正文与横向汇总加四层摘要和「能复用 / 不能复用」 | `TrendTechniqueCardTest` 新增四层与旧卡降级 2 例；4 个 Trend 学习测试 exit 0 | 真实模型是否稳定按四层输出未统计 |
| P1-2 技法卡进候选卡池 | 完成 | `ReferenceCardManagementService.autofill(id, version)` 从 raw 技法卡生成可编辑调和稿，不改状态；`PUT /heron/referenceCard/{id}/autofill`；上架仍走 `shelve` 人工确认 | `ReferenceCardManagementServiceTest` 新增 autofill 用例 exit 0 | 真实库里 raw 卡与权限未联调 |
| P1-3 母题 seed 与固定几何 | 完成 | `Motif` 增 `seed/geometry`，`World` 增 `seed`，旧 4/6 参构造保留；导演 prompt 要求输出 seed/geometry；`CreativeScenes.worldLine/motifLine` 注入 seed 与几何约束；`CreativeDirector.readable` 保留 seed | `CreativeMotifTest` 新增 seed/几何注入与旧产物兼容 2 例 exit 0 | 渲染器是否真的按 seed 固定骨架未验证；当前只把约束写进场景 prompt |
| P1-4 retention cliff | 代码完成 | 新 `RetentionCliff`：1 秒粒度抽帧、motion/density 曲线、连续静止与骤降标记，写 `retention-cliff.json`；`NewsDeliveryOrchestrator` 在最终 `qualityReport` 附加 `retentionCliff`，分析失败不影响交付 | 编译通过；`NewsDeliveryRenderTest`、`VibeStageStateTest` exit 0 | 未跑真实片；ffmpeg 抽帧、阈值与「不参与硬闸」的实际表现未验证 |

回归：`CreativeDirectorTest`、`CreativeContractsTest`、`NewsCoverTest`、`CreativeMotifTest`、`TrendTechniqueCardTest`、`TrendLearnDocumentsTest`、`TrendLearningAgentTest`、`TrendLearnServiceTest`、`ReferenceCardManagementServiceTest`、`NewsDeliveryRenderTest`、`VibeStageStateTest` 均 exit 0。

P1 的诚实边界：P1-3 只做到「契约里有 seed/geometry、场景 prompt 里带上约束」，渲染器还没有按 seed 做确定性几何；P1-4 只做到「离线指出可能划走的位置」，不是留存预测。这两项都要等真实片跑出来再决定是否继续加深。


