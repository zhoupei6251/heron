# Vibe 分镜语法学习笔记（2026-12-02）

> 上游：`data/it-render/refs/xiazhuo`（MIT）。已读 `references/visualization-design.md`、`visual-grammar.md`、`copywriting-rules.md`、`structure-bible.md`、`beat-scaffold.md`、`quality-gate.md`、`rework-scripts.md`、`docs/common-mistakes.md`，另核对了 `narrative-templates.md`、`style-guide.md`、`README.md` 的边界条款。
> 缺失：`references/storyboard.md` 及任何 `references/storyboard*` 不存在；分镜表格式只出现在 `visualization-design.md` §8。`docs/original-analysis/` 是原片逐秒文字，按 `README.md:226` 的研究用途声明未摘录。
> 引用约定：下文 `visual-grammar.md`、`style-guide.md` 等均指 `data/it-render/refs/xiazhuo/references/` 下文件；`docs/common-mistakes.md`、`README.md` 指上游仓库根下文件。
> 标注「推断」= 从代码结构或上游方法推得，上游无直接条文。

## 1. 一句话结论

这套方法最该补的是分镜层的「一句话在说哪一类 → 该让什么东西做什么动作」：`docs/architecture/creative-engine-baseline.md` 的 2026-12-01 失败记录（第 89-103 行）里，声明式场景 31 次尝试 0 次过审，主诉正是主体过小、画面静止、世界色板不符；上游 21 类句型表把每类句子直接落到可见动作，正好补 `visualMethod` 只有 9 个枚举、没有句型约束的空档（`CreativeContracts.java:153-155`、`313-316`）。

## 2. 21 类句型 → 演法映射

21 行演法均出自 `references/visual-grammar.md` §1（第 9-31 行），下表是方法摘要，不含原片字幕或分镜。Heron 原语：`CreativeSceneSpec.java:9-15` 的 8 种形状与 18 种动作、`CreativeContracts.java:153-155` 的 9 种画法、`shot-director.md` 的 HTML 兜底。「缺」指 SCENE_SPEC 计划期无法声明或校验；HTML 可手写，但不可批量、不可审前校验。

| # | 句型 | 上游演法 | Heron 可表达原语 | SCENE_SPEC 缺什么 |
|---|---|---|---|---|
| 1 | 一个数量、一个比分 | 让它长出来并数得清：进度逐格亮、数字从 0 滚到位、物被切成几份 | `GROW`、`REPLICATE`；读数只有 HTML 货架 `HeronKit.count`（`shot-director.md:12-18`） | 可数的读数实体或计数器 |
| 2 | 甲比乙 | 左右同版式，只留一处不同，最后各盖结论章 | 两个同尺寸实体 + 画法「并排比」；`GROW`、`FOLD` 拉差 | 同版式与「唯一差异」的校验 |
| 3 | 个别没规律、合起来有规律 | 成百上千个独立小东西各自随机落下，堆出形状 | `PARTICLES` + `SCATTER`、`GATHER`、`FLOW` | 固定种子粒子与统计结果（`shot-director.md:48` 禁 `Math.random`） |
| 4 | 越来越接近 | 实时折线 + 目标虚线 + 一个跳动的计数 | `DRAW`、`FLOW` + `ROUTE` | 目标参照线、计数器 |
| 5 | 有多少种可能 | 树或格子表，按结果上色，在叶子或格子上数 | `REPLICATE` + `SCATTER`、`GATHER` | 表格或树布局、逐格状态 |
| 6 | 一个方法、一个过程 | 现场跑一遍，每步一问一答，角上挂「第 N 步／还剩 N」 | 画法「当场做一遍」+ `VisualAction` 序列；SCENE 的 `action.event` 绑定动作 | 步骤号与剩余数的状态原语 |
| 7 | 一个公式、一个定义 | 例子先出，公式最后；每个符号对得上屏上刚出现的东西 | 画法「只上字／停住」+ 每镜两块文字（`shot-director.md:66-67`） | 公式对象、符号与实体的绑定 |
| 8 | 谁包含谁 | 套圈图：小圈画在大圈里，落一个点标出例外 | `RING` 嵌套 + `SPHERE`／`ACCENT` 点（推断：几何可画） | 包含关系语义（只能靠坐标近似） |
| 9 | 悖论、停不下来 | 光点在两端来回，越弹越快；或一个转不完的环 | `SPHERE` + `SHIFT_X`、`PULSE`、`ORBIT`；动作是单次 0→1 插值（`director/creative-scene.js:60-83`） | 往复与加速循环；反向两条动作只能往返一次 |
| 10 | 一句名言 | 引文卡自当主体：原文、中文大字、出处、淡图 | 画法「只上字／停住」+ `PLANE` 卡面 | 引文卡版式、出处字段 |
| 11 | 某年某人 | 不画脸；常驻年代戳 + 一件当时的东西；人只以剪影出现 | `FIGURE` 剪影 + 文字 | 全片常驻年代戳或章节标字段 |
| 12 | 从这里到那里 | 轮廓图两个点，一样东西沿虚线飞过去 | `ROUTE` + `PARTICLES` `FLOW` | 沿路径移动、虚线 |
| 13 | 给概念命名 | 大字 + 辉光，前面出现过的道具围拢过来 | 画法「停住／只上字」+ `GATHER` + 画法「回场」（`visualization-design.md` §6） | 文字辉光与命名大字样式（文字由 Java 烧录） |
| 14 | 一条规则 | 编号卡、图标、中英对照，郑重其事 | 画法「只上字」+ `PLANE` `PAPER`／`SURFACE` 卡面 | 编号、图标、双语行版式 |
| 15 | 为什么会这样 | 坐标图收拢全片例子，轴用大白话，重点标一块区域 | 画法「摆到一张图上」+ `ROUTE`、`PLANE` | 坐标轴、刻度、区域高亮 |
| 16 | 这就像那个（比喻落地） | 让比喻的两端出现在同一画面 | 画法「合体」+ 两个实体或母题 | 两端配对字段（现在只有方法名） |
| 17 | 该怎么做 | 顶上一排步骤标签逐个点亮，每步一个具体动作 | `REPLICATE`、`PULSE` + 顺序动作 | 步骤条或清单版式 |
| 18 | 语言文字类的例子 | 让字自己演：逐字打出、留空、候选滚动、打乱、划掉重写 | 无；文字由 Java 统一烧录（`CreativeScenes.java:543`） | 文字动画原语，只有 HTML 兜底可做 |
| 19 | 噪声、干扰 | 抖动波形，同时整个画面真的蒙上噪点 | `BEAM`、`PARTICLES` + `PULSE`、`SHIFT` | 全屏噪点与波形原语 |
| 20 | 很远、很大、很久 | 一条线两个端点，光点一格格往回传，旁边标数 | `ROUTE` + `PARTICLES` `FLOW` + `SHIFT_X` | 刻度与逐格步进 |
| 21 | 回顾 | 前面每章缩成一个小图标排成一排，逐个点亮，一个配一句 | `REPLICATE`、`PULSE` + `motifRefs`（`visualization-design.md` §5 的「回场」） | 章索引或回顾轨；跨镜记忆未入契约 |

## 3. 契约候选

每条都能落到「哪条闸、哪段输入、为什么拒」。已有的不重复：主体 ≥50%（`CreativeSceneSpec.java:188-189`）、世界对比度 ≥4.5:1／3:1（`CreativeContracts.java:499-502`）、字幕阅读预算（`CreativeContracts.java:326-329`）、首动作不晚于前 40%（`CreativeContracts.java:344-347`）、母题画法固定（`CreativeContracts.java:504-508`）都已是现成闸。新增字段不能破坏旧产物回读：`CreativeContractsTest.java:142-155`（无 `motifs` 仍通过）、`194-199`（无 `visualMethod` 仍通过）已锁行为。

| # | 契约候选（规则 + 输入段） | 上游出处 | Heron 落点 | 对应闸／拒因 |
|---|---|---|---|---|
| C1 | 每镜新增 `sentenceKind`（21 类先归并成与 9 种画法对应的功能组）；提问／命名／规则／结论只能「只上字／停住」；过程／机制用「当场做一遍／亲自试」；比较用「并排比」；比喻用「合体」；全片「只上字+停住」占 15-25%。输入：`ShotPlan.caption`、`visualMethod`、`sentenceKind` | `visual-grammar.md` §1；`visualization-design.md` §5-6；`copywriting-rules.md` §7 | 需新增字段（`CreativeContracts.java:148-199`）；校验扩到 `313-316` | `creative_contract_invalid`；拒「句型与画法不符」或「停住类占比越界」。对应 31/31 声明式场景失败；「抽象配图」是审片提示词已列的主诉（`QualityReviewer.java:117-118`） |
| C2 | 任一毫秒最多一个非 camera 主体发生知识性动作；其余实体只保留不改变形状、位置、数量的低幅环境微动，且不得有第二个动作窗。输入：`CreativeSceneSpec.actions` 的 `target`／`startMs`／`durationMs` | `visual-grammar.md` §2、§6；`quality-gate.md` §3 | `CreativeSceneSpec.java:190-207`（现在只校验目标、参数与时窗） | `SceneSpec` 校验；拒「同一时刻多个实体在动」。对应终检「一秒里两样东西同时在动」（推断：也是 composition 低分来源） |
| C3 | 每个被 `storyBeatRefs` 引用的叙事拍至少一镜有 `evidenceRefs`；不再只查全片一条事实。输入：`shots.storyBeatRefs`、`evidenceRefs` | `structure-bible.md` §4 第 5 条；`copywriting-rules.md` §6；`quality-gate.md` §4 事实行 | `CreativeContracts.java:330-333`；`398` 的 `cited` 全片布尔 | `validate` 校验；拒「叙事拍没有事实落点」。对应事实只在片尾出现、中段无锚（推断：现有 `cited` 是整片布尔） |
| C4 | 字幕出现数字或专名时，被引用的 `Fact.statement` 必须含同一数字或专名；年份可豁免但必须出现在任一冻结证据里。输入：`caption`、`evidenceRefs`、`Fact` | `quality-gate.md` §5；`copywriting-rules.md` §6；`docs/common-mistakes.md` 事实与数字 | `CreativeContracts.java:318-320`（字幕文本）、`251-260`（事实校验） | `validate` 校验；拒「字幕数字没有冻结事实支持」。对应经济题材「同一余额池跨镜换数字」（`creative-engine-baseline.md:114`） |
| C5 | 至少一个母题声明为量具（`states` 2-4 个），且被 ≥3 镜引用；其余母题仍 ≥2 镜。输入：`VisualBible.motifs`、`shot.motifRefs` | `visualization-design.md` §7-8（核心比喻至少三站）；`structure-bible.md` §4 第 7 条、§6；`quality-gate.md` §4「尺子回场」 | 需新增 `instrument` 标记（`Motif`，`CreativeContracts.java:90-100`）；校验在 `CreativeContracts.java:376-386`（现在 ≥2 镜，`384-385`）；`validateVisual` `504-508` | `creative_contract_invalid`；拒「核心母题不足三镜」或「未声明量具」。对应经济跨镜换形状、审片母题漂移（`QualityReviewer.java:129-131`） |
| C6 | `REPAIR` 的每条 finding 与 hard 条目必须是一行：`shotId｜看到的事实｜改成什么｜保留什么`；opening／shot-group 的 `repairTargets` 必须点名。输入：审稿 JSON 的 `findings`、`hard`、`repairTargets` | `rework-scripts.md` §二（指认到秒、说清要什么）；`quality-gate.md` §4（不合格时间点列清单） | `QualityFinding`（`CreativeContracts.java:215`）加 `fix` 字段或校验 `description`；`CreativeReview.java:135-140`；提示词 `QualityReviewer.java:124-128` | `CreativeReview.parse` `106-117`（现在只保证 shot-group 有点名）；拒「意见缺镜头定位或缺改法」。对应 REPAIR 反复、返工不收敛 |
| C7 | 允许每 30 秒最多一镜 `caption=""`，只在中段，2-4 秒，且必须有可见动作；全片占比 ≤15%。输入：`ShotPlan.caption`、`actions` | `structure-bible.md` §4 第 10 条；`quality-gate.md` §4 节奏行 | `CreativeContracts.java:318`（现在 caption 必填）、`326-329`（阅读预算） | 需新增「呼吸镜」规则；拒「超配额」或「无动作」。**备查**：与 Heron 无旁白、字幕是唯一叙事通道冲突，需产品拍板 |

## 4. 审片评分项

判分沿用现有门槛：四项均值 <80 不得 PASS；`visualEvent`／`composition` ≥70；单镜 `continuity`／`pacing` ≥60，组与整片 ≥70；`hard` 非空不得 PASS（`CreativeReview.java:102-107`、`QualityReviewer.java:120-128`）。

| # | 评分项 | 通过（可判定） | 不通过 | 上游出处 | QualityReviewer 字段 |
|---|---|---|---|---|---|
| S1 | 遮字幕三问 | 每镜抽样帧遮住字幕与小字后，能用日常名词说出主体、字幕里的动词真的发生、能说出观众明白了什么 | 只看到点线光斑变色，或说不出主体／动词没发生；`visualEvent` ≤79 并写明哪一镜、哪一问 | `visualization-design.md` §4；`quality-gate.md` §4；`rework-scripts.md` §三 | `dimensions.visualEvent`（`QualityReviewer.java:117-123`） |
| S2 | 主体尺度 | 至少一个实体横或竖 ≥50% 画幅；手机缩略仍认得出 | 最大边 <50%，主体缩成小图钉 → `hard` 第 1 条 + `composition` 低分 | `quality-gate.md` §3（上游写 60% 宽，Heron 取 50% 任一轴，不照抄）；`docs/common-mistakes.md` 画面 | `hard` 第 1 条（`111-112`）、`dimensions.composition` |
| S3 | 一屏一个主体在动 | 每个抽样区间只有一个非 camera 主体发生知识性可见变化，其余只保留低幅环境微动或降到三成亮度 | 同一秒 ≥2 个主体抢做知识性动作 → 新增 `hard` 条目 + `composition`／`pacing` 扣分 | `visual-grammar.md` §2、§6；`quality-gate.md` §3 最后一行 | `hard`（需新增第 4 条）、`dimensions.composition` |
| S4 | 世界与色彩语义 | 底色、前景、强调与所属世界 `palette` 一致；同一世界相邻镜头像同一部片；每种颜色一个意思 | `palette` 不符、同世界换皮、颜色语义破例 → `hard` 第 2 条 + `continuity` 低分 | `visual-grammar.md` §4；`quality-gate.md` §3；2026-12-01「世界色板不符」主诉 | `hard` 第 2 条（`113-115`）、`dimensions.continuity` |
| S5 | 节奏与静止 | 入场后仍有可见变化，禁止「定住到片尾」；最后一个可见变化落在片尾前 1 秒内；单镜 `pacing` ≥60，组／整片 ≥70 | 机器测到 >3 秒静止（`CreativeScenes.java:611-614`）或审片判「入场后定住」→ `hard` 第 3 条 + `pacing` 低分；提示词写 2 秒、代码阈值 3 秒，按代码闸判 | `structure-bible.md` §4 第 10 条；`quality-gate.md` §4 节奏；`shot-director.md:74` | `hard` 第 3 条（`115-116`）、`dimensions.pacing`、`VideoSignalCheck` |

数字与事实一致不单列为第 6 项：`QualityReviewer.java:128` 已规定「无证据的事实必须 REJECT」，C4 再把字幕数字绑到冻结事实。

## 5. 返工话术模板

Heron 现有通道：`QualityFinding.description` 会拼进 `feedback`，下一轮随 `previousHtml` 一起给镜头 Agent（`CreativeScenes.java:434-455`、`569-586`、`689-692`）。统一格式：`[shot]｜看到：<画面事实>｜改成：<动作／数值>｜保留：<母题／世界／未点名部分>`，对应上游 `rework-scripts.md` §二「指认到秒、说清要什么」。

```text
s2｜看到：主体只占画面约两成，缩在大片空处｜改成：主体放到 x20–80／y20–58，横或竖 ≥50%，用 GROW 或加大实体｜保留：世界色板与母题画法
s3｜看到：入场后定住到片尾｜改成：在 [t] 让主体发生 ≥10% 的 GROW／FOLD／SHIFT，最后一个变化落在片尾前 1 秒｜保留：未点名的动作
s4｜看到：遮住字幕只看到点线变色，说不出主体和动词｜改成：换成日常主体，让字幕里的 [动词] 真的发生｜保留：本镜事实引用
s5｜看到：底色／强调色与 w2 的 palette 不一致｜改成：按 w2 的 #RRGGBB 重铺，保留母题｜保留：构图与未点名镜头
s6｜看到：母题 m1 的形状／比例与已过审 s1 不一致｜改成：按 drawing 复刻，只改 states｜保留：本镜世界与动作时序
s7｜看到：屏上数字与 f1 不一致｜改成：先按 f1 改数，再改字幕；不反向改数据｜保留：本镜证据引用
```

## 6. 明确不抄

| 不抄项 | 上游位置 | Heron 现状 | 原因 |
|---|---|---|---|
| 16:9 横版 1920×1080 | `style-guide.md` §1 | 1080×1920 竖屏（`CreativeContracts.java:139-141`、`301-304`） | 平台与字幕安全带是竖屏；横版五区坐标不成立 |
| #0A0A1E 固定底与五区布局 | `README.md:94-95`；`style-guide.md` §2 | 2-5 个色彩世界、自由色板 + 对比度闸（`CreativeContracts.java:82-100`、`491-503`） | 固定皮肤会压掉「世界成段」与片片不同的视觉；五区 y 坐标不适用竖屏 |
| 76-78 BPM 固定配乐 | `style-guide.md` §7；`README.md:94` | `MusicMap` 冻结实测 BPM 与拍点（`CreativeContracts.java:122-136`、`279-300`） | 音乐是已授权、已实测资产；不合成、不强制节拍 |
| original-analysis 原片文字 | `README.md:203`、`226`（仅研究用途） | 无 | 版权与任务约束；只取方法，不复制原片字幕、分镜表、画面 |
| 双语字幕带（中文主句+英文斜体） | `style-guide.md` §2 | Java 统一烧字幕（`CreativeScenes.java:543`；`shot-director.md:73`） | 竖屏宽度与阅读预算有限；双语行会挤爆每镜文字块 |
| 130 秒、40-46 拍的固定骨架 | `structure-bible.md` §3；`beat-scaffold.md` | 60-90 秒、8-14 镜、≤30 镜（`CreativeContracts.java:279`、`306`；`CreativeDirector.java:58`） | 时长不同；只搬功能位置与比例，不搬秒数 |
| 默认溶解、禁止硬切（闪 ≤3） | `visual-grammar.md` §5 | `transitionOut` 用 cut／wipe／dip，且至少半数为 cut（`CreativeDirector.java:73-74`） | 与 Heron 已实测的硬切策略冲突；不引入相反规则 |
| 原片专属装置（晾衣绳卡片、文献复原印章、成功率曲线原样） | `style-guide.md` §2.6；`narrative-templates.md` | 自建 `Motif`／`World`／`RecipeCard`（`CreativeContracts.java:79-100`） | 原片内容与版权；只借「跨镜母题 + 状态」机制，不复制装置 |

## 7. 自检

- C1-C6 都能回答「哪条闸、哪段输入、为什么拒」，已写进上表；C7 标「备查」，因为上游「25-40% 无字幕」与 Heron 无旁白单叙事通道冲突，需产品拍板后才可入契约。
- 机器已能判的客观项（时长、字幕阅读、主体尺寸、世界对比度、静止）不新增模型评分；审片只判机器判不了的「讲没讲清、是否在演、节奏是否有意义」（`QualityReviewer.java:29-37`）。
- 推断项已标：RING 嵌套表达包含、C2 与 composition 低分的关联、HTML 兜底对 21 类句型的覆盖能力。
