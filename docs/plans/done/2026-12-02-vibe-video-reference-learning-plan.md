# Vibe 视频外部参考学习计划

**日期**：2026-12-02
**范围**：只定「读哪些、读什么、读完产出什么」，不改代码、不引入依赖。
**依据**：`docs/reference/root/` 已有三轮仓库扫描（reference_github / _2 / _6、video_study），以及 [创意引擎基线](../../architecture/creative-engine-baseline.md) 记录的 2026-12-01 验收结果。

---

## 0. 一句话

**我们不缺仓库清单，缺的是按当前失败点挑三个吃透。**

`video_study.md` 的待办只完成了 hyperframes 和 lemo-opuscar 两个；`reference_github_6.md` 列的 P0 三个（vibe-knowledge-video、weilanx、vibe-knowledge）至今没有深读。再扫一轮只会产生第四份清单，不会提高出片率。

---

## 1. 先看失败点，再决定学谁

2026-12-01 五题材真审片验收，三轮共 15 次，**没有一次产出成片**。第四轮 15 个镜头通过单镜审片，其中 14 个靠镜头 Agent 自写 HTML，声明式场景只有 1 个。

| 失败形态 | 证据 | 真正缺的 |
| --- | --- | --- |
| 声明式场景 31 次尝试 0 次通过 | 第三轮 attempt 1/2 统计 | 句子到画面动作的对应知识，不是渲染器 |
| 主体过小、画面静止、世界色板不符 | 三轮审片主诉 | 构图与动作的硬规则，不是更多模板 |
| 同一余额池跨镜换数字和形状 | 经济题材开场审片 | 跨镜状态与实体连续性 |
| 审片 JSON 缺分隔符，直接中止 | 历史题材第四轮 | 裁决解析与失败降级 |
| 拍点已测，但没有小节，也不验证动作是否卡点 | 基线「音乐分析」行 | bar/beat 网格与卡点验收 |

结论：最该学的是**「画面怎么演句子」+「审片怎么给可执行意见」+「返工闭环怎么不退化」**，不是再收一百张风格卡。

---

## 2. 筛选原则

1. **同栈优先**：HyperFrames / Canvas / Playwright / FFmpeg 可直接对照；Remotion 只借方法，不换渲染器。
2. **许可可吸收**：代码只用 MIT / Apache-2.0；PolyForm NC、AGPL 只读方法，不 vendor（`video_study.md` 已有审计）。
3. **一条仓库对应一条现有闸或一个失败点**；对不上就进「备查」，不进「精读」。
4. **不新增平行工具链**：Java 编排、契约、产物与发布闸保持不动。

---

## 3. 第一梯队：三个精读

### 3.1 `xiazhuo123456789/vibe-knowledge-video` — MIT

**是什么**：逆向 8 条抖音 Vibe 知识大赏原片（1091 帧逐秒 OCR）的完整中文方法论；纯代码、无旁白、双语字幕、2:00–2:45、1920×1080。

**为什么排第一**：它的 v2.4 文档正好覆盖我们失败的五处——讲解设计、画面语法、质量门、返工话术、逐拍骨架。

| 读什么 | 拿来干什么 |
| --- | --- |
| `references/visualization-design.md` | 配图 vs 讲解的分界、概念→形象六级提问、六种呈现动作、约 1/5 句子不画 |
| `references/visual-grammar.md` | 21 类句型→演法对照、分区纪律、十种转场、动效手感 |
| `references/copywriting-rules.md` | 句量句长、句式工具箱、禁用清单、强调克制 |
| `references/structure-bible.md` | 选题打分、三种骨架、十条叙事定律 |
| `references/beat-scaffold.md` | 130 秒拆 ~44 个功能位置的逐拍写法 |
| `references/quality-gate.md` | 看图改图毛病对照、两轮修复、终检三遍、数字纪律 |
| `references/rework-scripts.md` | 八轮返工提示词 + 20 条「一句话说清毛病」 |
| `docs/common-mistakes.md` | 渲染/剧本/画面/声音/事实五类症状速查 |

**抄**：句型→动作映射；「先算后写、固定种子、屏上计数」；分镜七列格式；审片意见要写成「看到什么毛病 + 一句话改法」；返工分轮推进。

**不抄**：16:9 / `#0A0A1E` 五区布局 / 76–78 BPM / 两个视觉世界当固定 Profile；`docs/original-analysis/` 的原片逐秒文字（版权归原作者，许可附注已排除）。

**对应 Heron**：`STORYBOARD` 提示词、`QualityReviewer` 评分项、返工意见模板、`CreativeContracts` 的屏句规则。

---

### 3.2 `Win-Hao/knowledge-video` — MIT，HyperFrames

**是什么**：六步 Skill（查→写→图→外观与分镜→改→渲染），HyperFrames 出片，实测 43–58 分钟到开场；先渲 10 秒开场，查裁字、过小字、错年份、off-beat，再渲全片。

**为什么排第二**：**和 Heron 同渲染栈**，是三家之中最容易直接照进 `ShotDirectorAgent` / `HyperFrames` 链路的一家。

**抄**：

- 一屏一句、**≤20 字**；第一屏就是问题本身。
- 三个明显不同的外观先出首屏静帧，选一个再往下。
- `beats.py` / `timing.py`：把每屏铺到小节与拍点，反转和高潮落在音乐变化处。
- 开场闸不只审内容，还审**可机器判的帧问题**（裁字、字号、年份、卡点）。
- 研究阶段「来源不可靠就不写」，与制作单证据闸同构。

**不抄**：六步里的人工停顿（Heron 要自动跑，保留闸不保留人工确认）；16:9 / 1920×1080；图片授权清单流程可借用，但不强制走外部图库。

**对应 Heron**：字幕契约的屏字数上限、分镜的 beat/bar 网格、开场试片的帧级检查清单、制作单的证据规则。

---

### 3.3 `Tencent/WeVisCut` — Apache-2.0

**是什么**：单个 9B 策略、12 个剪辑工具、约 12 次调用完成长片；`judge` / `reflect` / `repair` 本身就是工具调用；Studio 八轨、逐镜重渲、版本回滚。

**为什么排第三**：它把「审片—反思—修复」做成了显式动作，并且给了一条我们正缺的原则——**guardrail 只拒绝非法调用，不替策略做决定**。

**抄**：

- 状态对象显式列出 chapters / shots / narration / footage / templates / BGM / render；每次工具调用只改一个部分。
- `judge` 与 `reflect` 分开：先判，再决定修哪里，不允许「判不过就换个固定画面」。
- 失败保留在状态里，可回滚、可逐镜重渲。
- 这条原则直接对照我们「声明式场景规划失败就退回固定场景」的做法——那正是「替策略做决定」。

**不抄**：9B 模型、24GB GPU、训练数据管线、Studio 运行时。

**对应 Heron**：`QualityReviewer` 的裁决结构、返工策略、冻结快照与工作版本的逐镜重渲。

---

## 4. 第二梯队：三个备查

只在出现对应缺口时再读，不排进本轮精读。

| 仓库 | 许可 | 什么时候查 | 抄什么 | 不抄什么 |
| --- | --- | --- | --- | --- |
| [andyhuo520/vibe-knowledge](https://github.com/andyhuo520/vibe-knowledge) | MIT | ~~需要组件库或叙事母版时~~ **2026-12-02 已精读收录**（[study](../2026-12-02-vibe-knowledge-study.md)，收进 `data/creative-knowledge/reference-cards/vibe-knowledge/`） | 44 风格 / 8 家族、6 种叙事母版、`know.js` 组件、OCR 回读对照 facts、响度/冻结/BGM 质检 | 强制 BGM、Renoise 增强档依赖、默认旁白、1080p60 |
| [Azure12355/weilanx-claude-videos](https://github.com/Azure12355/weilanx-claude-videos) | MIT | 需要「参考片→风格套件」或字幕/拍点对齐时 | 风格蒸馏 Skill（逐镜、关键帧、色板、运动条、拍点）、`cf(n)`/`cw(n, word)` 字幕驱动、`timeline.ts` 拍点锁定、50+ 期源码 | Remotion 栈迁移、作者私有配音/素材/音乐 |
| [nativejie/knowledge-video-agent](https://github.com/nativejie/knowledge-video-agent) | MIT | 需要中文运营流程或证据 schema 时 | `facts.json` 每条带出处、一句一屏、换屏卡拍、先出定格图自查、7 个 skill 的职责切分 | 横屏 1920×1080、只平移和硬切、七步人工确认 |

更大的「货架」——`iart-ai/motion-skills`（56 skills）、`qualixar/brief2mp4`（82 art forms）、`imjszhang/awesome-code-video`、`YouTube-AI-Motion-Graphics`（74 boards）、`itwanger/one-minute-remotion`（逐章审片）——**只在出现具体卡片缺口时按需查，不入本轮清单**。许可未逐个核实，取用前先查。

---

## 5. 已经消化，不重复

| 已消化 | 落点 |
| --- | --- |
| `HeyChengC/vibe-knowledge-film` | 六种画法、遮字幕三问、26–42% 无字幕时间（[study](../2026-12-02-vibe-knowledge-film-study.md)） |
| `andyhuo520/vibe-knowledge` | know.js 组件、qa.py 冻结分级检测（>3s 返工 / >10s 重录）、facts/sources 引用层 schema、fit_bgm.py beats.json 节拍表（[study](../2026-12-02-vibe-knowledge-study.md)，已收录） |
| `Vincentwei1021/mg-styles-15` | cues.json「画面与配乐共读一张帧级表」的卡点结构性保证、rubric.md 三段审片协议、19-paperclip 句子驱动入场、18-hanazi 9:16 原生规格（[study](../2026-12-02-mg-styles-15-study.md)，已收录） |
| `hypit-ai/hypit` | 修改版 Apache-2.0 **不收录文件**，只留方法：拆解生命周期四段、continuityObjects 跨镜登记、变化绑词拍锚点、变体=语义锚点+复用边界表（[study](../2026-12-02-hypit-method-study.md)）；换脸/搬运/复刻/洗稿红线逐条不采纳 |
| `hyperframes` 官方 registry 448 组件 | 31 件已 vendor，`data/reference-cards/` |
| `video-shotcraft` 125 卡 / `video-talkcraft` 卡格式 / `anything2explainer` 视觉纪律 | 配方卡字段设计（[2026-11-26](../obsolete/2026-11-26-visual-recipe-field-design.md)） |
| `OpenMontage` 预算、选择理由、节奏阈值 | [借鉴计划](../2026-11-25-openmontage-borrowing-plan.md) |
| `lemo-opuscar`、`huashu-art-motion`、`openmotion` | 风格=提示词+代码，ADR 已吸收 |
| PolyForm NC 的 talkcraft/anything2explainer 实现文件 | **明确不收录**，只留方法 |

同名的 `vibe-make`、`pixel-knowledge`、`whiteboard-teacher-video`、`stem-explainer-video`、`concept-reel` 等，是同一配方的变体，边际收益低，不再逐个读。

---

## 6. 执行顺序与产出

| 阶段 | 动作 | 产出 | 完成口径 |
| --- | --- | --- | --- |
| P1 | 精读 xiazhuo 八份文档 | `docs/plans/2026-12-XX-vibe-storyboard-grammar-notes.md`：21 类句型→我们的场景动作映射；屏字数、无画比例、数字纪律的契约候选；5 条可执行的审片评分项 | 每条规则都标注「对应哪条闸 / 哪个失败点」；不写代码 |
| P2 | 精读 Win-Hao `SKILL.md` + `beats.py` / `timing.py` | `docs/plans/2026-12-XX-vibe-beat-grid-notes.md`：现有 `BeatAnalysis` 能否出小节与 downbeat；缺什么；开场帧检查清单 | 与现有 `BeatAnalysis` / `QualityReviewer` 做逐项差异表；只给可行性，不改实现 |
| P3 | 精读 WeVisCut 架构文档 | `docs/plans/2026-12-XX-vibe-review-repair-loop.md`：状态字段、judge/reflect/repair 三步、guardrail 只拒绝原则 | 一页纸；与 `QualityReviewer`、返工策略逐条对照；不引入模型 |

每阶段最多两天。**读不出「对应哪条闸」就停**，文档转备查。

---

## 7. 风险与边界

- **画幅**：xiazhuo 与 Win-Hao 明确是 16:9，WeVisCut 未声明画幅。只抄方法与规则，不抄版式坐标；9:16 的构图与字幕安全区必须重新推导。
- **许可**：xiazhuo 的 `docs/original-analysis/` 是原片逐秒文字，版权归原作者，只作研究；`weilanx` 明确「风格一对一匹配，内容绝不复制」；取用代码前逐个核对 LICENSE。
- **素材**：参考片、截图、字幕、水印一律不进仓库。
- **不要变成第四份清单**：每个阶段必须落到「改哪条契约/评分项/状态字段」，否则不写。
- **不要换栈**：Remotion 系只借方法；不引入新渲染器、新模型、新平台依赖。

---

## 8. 验收

1. 三份笔记都能回答：哪条闸、哪段输入、为什么要改、改成什么。
2. 每条建议都有仓库出处（文件 + 小节），不是印象。
3. 不新增依赖、不换渲染器、不引入模型；现有 Java 编排与发布闸不动。
4. 若三份笔记合起来仍不能提高「声明式场景过审率」，下一步直接改审片口径与返工策略，不再加仓库。
