# vibe-knowledge 学习笔记（2026-12-02）

对照仓库：[andyhuo520/vibe-knowledge](https://github.com/andyhuo520/vibe-knowledge) @ `c3a13a8`（`c3a13a85f7cc560e5d396f063baecea4b2748e1e`，2026-10-28）。
学习计划里它列第二梯队（[2026-12-02-vibe-video-reference-learning-plan.md](done/2026-12-02-vibe-video-reference-learning-plan.md) §4），本轮触发精读。
只记方法与可适配组件。上游 NOTICE.md 明确排除的素材（示例视频、封面、风格墙、`styles/*/still.jpg`、默认 BGM、默认音色）一律未拷贝。

## 许可与收录

**MIT License（Copyright (c) 2026 Berryxia / andyhuo520）已核实**，覆盖仓库的代码与文档；边界在 NOTICE.md / THIRD_PARTY.md / ACKNOWLEDGEMENTS.md，三者齐备且诚实：

- `still.jpg`、`docs/posters/`、风格墙、动图、示例 mp4：作者作品，仅演示，不得重传——**未收录**。
- 默认 BGM `vibe-bgm.m4a`：作者取得授权随仓库分发，**不得单独再分发**——**未收录**（heron 的配乐池是 douyin-community-use 授权，自己管自己的）。
- 字体 OFL、图标 MIT/ISC/Apache、three.js 等 vendor MIT——未收录（heron 不用它们的渲染栈）。
- ACKNOWLEDGEMENTS.md 逐项声明「MIT 项目借方法重写、无许可项目只借思路」，其中还提到 worlds3/vibe-knowledge 同名但无关——收录时引用路径要写全 `andyhuo520/vibe-knowledge` 避免混淆。

**收录决定：收。** 仓库不是 prompt 文档堆：know.js 是 459 行可读组件库，qa.py / fit_bgm.py / bgm_force.py 是可直接对照的质检与音频工具，ai-teardown 的 `sources/facts` schema 是成体系的 JSON Schema。许可干净、与 heron 同为「代码成片 + Canvas/DOM + Playwright 逐帧」栈。

已拷入 `data/creative-knowledge/reference-cards/vibe-knowledge/`（保留上游路径，LICENSE 与 ACKNOWLEDGEMENTS.md 随目录收录）：

| 收录文件 | 是什么 |
| --- | --- |
| `upstream/skills/vibe-knowledge/kit/know.js` | 知识片组件库（459 行）：counter / foot / spread / bars / trail / cutaway / tokens / marker / ring / focus / stamp / capNews / srcChip 等 |
| `upstream/skills/vibe-knowledge/tools/qa.py` + `ocr.swift` | 成片质检：接触表、OCR 回读、LUFS/真峰值、冻结检测（ffmpeg freezedetect）、BGM 相关性 |
| `upstream/skills/vibe-knowledge/tools/fit_bgm.py` | BGM 按片长裁剪/循环，**切点全部落在小节线**，输出 `beats.json` 节拍表 |
| `upstream/skills/vibe-knowledge/tools/bgm_force.py` | 混音钩子：BGM 缺失自动补、整段配乐停用、按人声校准音量、写 bgm.json 回执 |
| `upstream/skills/ai-teardown/engine/schemas/sources.schema.json` + `facts.schema.json` | 信源登记（tier/locator/fetched_at/fetch_method/snapshot/sha256）与原子事实账本（claim/evidence.quote/status/两说并列） |
| `upstream/skills/ai-teardown/references/design/07-sources.md`、`08-qa.md` | 信源政策与「事实→教学→画面→音频」四道质检门 |
| `upstream/skills/vibe-knowledge/SKILL.md` + `references/01-templates.md`、`02-premium.md`、`07-kit.md`、`11-absorbed.md`、`13-duration.md`、`14-pitfalls.md` + `templates/facts.md` | 方法文档：六母版、精品标准、组件 API、吸收规则、时长方法、踩坑 |

未拷的 references（03 视觉系统皮肤 / 04 Renoise / 05 发布包 / 06 对标数据 / 08 两档 / 09 风格工作室 / 10 earshot / 12 风格家族）不是许可问题，是**与我们无关或绑定上游平台**。`_samples/` 与 `styles/` 未拷（皮肤，见「不抄」）。

## 它是什么

Claude Code skill 双件套：`vibe-knowledge`（选题→查证→写稿→克隆音色配音→know.js 代码成片→1080p60→质检→发布包）+ `ai-teardown`（cine 引擎：three.js WebGL 逐帧渲染、旁白驱动 `seek(t)`）。差异化定位是**有旁白、每句有出处**（实测原赛道头部 7/7 无旁白）。和 heron 的差异：16:9 1080p60、强制单 BGM、MiMo 旁白、 Renoise 增强档；和 heron 的同构：代码成片、组件库外链、逐帧录制后混音、多道闸。

## 深读发现

### 1. 44 风格 / 8 家族的组织方式（方法可借，皮肤不借）

一期 = **母版 × 风格 × 手法（≤2）× 档位**。风格分 8 家族（东方、暗场概念、明亮流行、印刷与纸、图解与设计、剪辑与纪实、电影感、游戏），`styles/catalog.json` 是唯一机器可读来源（recommend.py / welcome.py / 样片集都读它），字段有 `fam`（同一家族推荐最多 2 套）、`tier`（基础/增强）、`templates`（适配母版）、`fit`、关键词（**双字以上，单字会误命中**）。

两条对我们有用的组织经验：

- **按「亮度分布 + 讲法差异」补家族，不按数量堆卡**（12-style-families §一）：7 套时 5 套暗底、讲法全是「摆上元素→淡入→推近」，观众分风格靠讲法不靠色板。扩卡时每套必须同时规定**长相 + 讲法**（STYLE.md 的「动态」「标志镜头」两行）。这直接对照我们的失败点「画面静止」——**风格卡只写视觉参数不写运动语法，产出的就是静止配图**。
- **三分法改色边界**（STYLE.md 每套都有）：「放心改 / 一改就变味 / 不能改」。例如古风：亮底=变味、去掉剪影与三层景深=不是这套风格。heron 的 Profile/色彩世界可以给每个 Profile 补这个字段，给镜头 Agent 的改色自由度划硬边——对应失败点「世界色板不符」。

STYLE.md 本体是皮肤（配色/字体/材质都是作者的创作），只收**字段结构**作为方法。

### 2. know.js 组件形态（已收录，可与 heron-kit.js / behaviors 对照）

全部组件是「**时间 t 的纯函数**：build 时建 DOM，render 里按绝对时间 t 调 update，不依赖上一帧」——和 heron-kit.js / behaviors 的 seek 确定性契约同构，但粒度更偏**信息件**而非装饰件：

- `foot`/`foots`（出处脚注，字幕下一行小字，每事实镜头必有）与 `srcChip`（数字旁滑入来源标签）——「带出处上屏」在组件层的落地。
- `counter`（数字滚动，`[[t0,0],[t1,83],[t2,390]]` 关键帧缓动）+ 配套纪律「**有出处的真实数据不做中间值滚动**（中间帧会出现原文没有的数），只滚示意或整数递进」。
- `cutaway`（线稿剖面：AI 画不准的器物/结构用代码按序描线→色块弹出→标签淡入，画面标「代码示意」）——对应踩坑清单「AI 画的器物结构不对就改代码画」，是「AI 生成 vs 代码示意」分工的现成范式。
- `tokens`（小方块阵列依次弹出、可「化掉」只剩 keep 块）、`spread`（中心扩散/回收）、`trail`（光轨依次点亮节点）、`bars`（柱状对比）——数据看板线的候选动作词汇。
- 录制同步机制：未解码图片登记进 `window.__vk`，record/stills 每次 seek 后 `await window.__vk.wait()` 再截图，接触表与成片不出现空白帧——heron 的 Playwright 录制可直接对照这个「解码回执」模式。

**适配路径**：know.js 硬编码 1920×1080 坐标与 `TH.*` 五套色板，不能直接 import（依赖上游 cine 的 util.js）。收录定位是参考母本——同 `hyperframes-registry/components` 一样，进镜头创作前必须适配 Profile 令牌与竖屏画布。

### 3. 带出处的事实链（三份文件一条线，已收录）

- `facts.md`（vibe-knowledge 版）：每个上屏数字/人名/年份/引文一行；T1 原始文献 / T2 权威二手 / T3 社区只当线索；**分歧两说并列**（旁白「一说……」，脚注两个数都写）；示意画面单列声明。
- `sources.schema.json`：信源登记含 `tier/kind/locator/published_at/fetched_at/fetch_method/snapshot/sha256`——快照文件哈希入账，重跑调研可判断来源变没变。
- `facts.schema.json`：原子事实（一条只说一件事、60 字内、能被是/否核对），`evidence[]` 每条挂 `quote`（原文摘录 ≤400 字）+ `where`（小节名/行号）+ `source`（S 编号）；`status ∈ verified/single-source/conflict/inferred/undisclosed`；`supersedes` 支持事实被新版本替代而不复用编号；JSON Schema 条件约束「非 undisclosed 必须至少一条 evidence」。
- `07-sources.md` 的取用规则把链路收紧：讲机制必须有 T1；上屏数字必须带 `numbers` 字段；同级冲突取最新并把冲突写进 `status: conflict`；片尾固定一屏「信息截至 YYYY-MM-DD」；推断/未披露的画面按诚实编码（虚线框标「推断」、雾化方块标「未披露」）。

### 4. 质检：OCR 回读 / 响度 / 冻结 / BGM（qa.py，已收录）

一条命令四件事，全部是仪器判断而非模型判断：

1. **接触表**：每 3 秒抽帧拼图逐张看（字溢出、压字幕、空屏、配图乱码字）。
2. **OCR 回读**：macOS Vision 逐帧识别屏上文字（按 `y 坐标 + 行高` 排序输出），汇成 `ocr.txt` **对照 facts.md 逐条核数字/引文/出处**。配套纪律（11-absorbed §四）：**外部评审（视觉模型/审片 agent）的意见要用仪器核验后再改——LuZhong-Li 实测 9 条意见只有 3 条证实**。
3. **响度**：`ebur128=peak=true` 报整合 LUFS 与真峰值（目标 ≈ −14.5 LUFS、≤ −1 dBTP）。
4. **冻结检测**：`freezedetect=n=0.002:d=3` 报 >3 秒静止；**>10 秒的冻结判「录制出事」（并行录制写坏同一 picture.mp4），直接重录而不是返工**——把「画面静止」分成两种处置：创作缺陷走返工闭环，渲染事故走重录。
5. **BGM 检查**：成片开头与原曲开头做相关（≥0.12 判有，实测有=0.18–0.38、无=≤0.08），读 `bgm.json` 回执报人声比。

### 5. BGM 按小节裁剪 + 节拍表（fit_bgm.py，已收录）

对一段已知节拍元数据（BPM、t0、每小节拍数、可循环区间、自然结尾小节）的音乐按片长裁剪：短片剪到最近小节线接自然结尾；长片按乐句循环补长；接缝等功率交叉淡化 80ms；**输出 `beats.json`（成片里每拍/每小节的秒数），film.js 卡点直接读表**。这是「音乐分析→拍点网格→动作卡点」链条里缺的中间件——heron 的 BeatAnalysis 有拍点但没有小节网格，BGM 目录（`data/audio/bgm/catalog.json`）也只有 lines/emotions/rhythms 权重与 lufs 参考值，没有节拍数据字段。

### 6. 旁白对位硬规则（11-absorbed §一，从 14 个仓库吸收而来）

值得整段抄进契约候选的数字纪律：没念到不露面（不压暗预告）；出现帧对齐锚词 −0.2~+0.1 秒且时间一律用 `T("Bxx@词")` 取、不手敲；计数起点=说出数字时刻−滚动时长（念到时刚好落定）；镜头是标点（缓推横移做过渡，快推砸入只给揭晓，不连续三镜往里推）；**强调预算**（关键词砸入全片 ≤4 次、反向镲 ≤1 次、全帧冲击 ≤3 次）；**静止预算 ≤3 秒**，每镜最后一拍落位后稳住 0.5–0.75 秒再离场；字幕素排（整句出入、无动效、≤16 字、画面字 ≤8 字不重复字幕）；画外音提到的人/物/书必须出图；竖屏底部避让（y≥0.8H 文字总宽 ≤0.35W，让给平台按钮——**这条是少数原生为竖屏写的规则**）。

### 7. 独立审片与失败降级

审片交给没参与制作的子 agent，逐镜往 `review.md` **追加一行**（「已看 N/N 镜」才算审完），缺陷分 P0/P1/P2；另派只查事实的 agent 出 MUST FIX / SHOULD FIX。用追加行而非单块 JSON 裁决，天然没有「缺分隔符直接中止」的单点——对照我们的失败点「审片 JSON 缺分隔符，直接中止」。

### 8. 其余值得留档

- **时长五项复杂度打分**（13-duration：概念数/前置知识/因果链/证据密度/分歧反转，各 0–2 分→四档时长，每档写「能讲到/要砍掉」）——方法完整但 heron 新闻线是运营定节奏，对不上现有闸，**备查**。
- **六种叙事母版**（猜谜概念/两难选择/痛点原理/一条主线/闯关/六面轮转）绑定「有旁白 + 16:9」；但母版共用规则是讲法层的：「前 3 秒让观众参与」「标题延后」「**一个主道具贯穿全片，概念变了道具变形，不换道具**」「结尾回扣开头把问题交回观众」——对跨镜实体连续性失败点有用，方法级备查。
- 踩坑清单（14-pitfalls）里跨栈通用的：`css(node, {background:""})` 会清掉底色（条件样式必须两分支都给完整值）；大片纯黑底要垫压暗场景层；只换配乐不重录画面（音画分离管线）；AAC 重编码峰值抬高 0.5–1 dB 要限幅。

## 专项对照

### OCR-facts 回读 vs heron 制作单证据闸（evidence pending）

| 上游 | heron |
| --- | --- |
| 事前：facts.md 每行有出处，无出处不上屏；对抗审查子 agent 专查「事实无出处」 | 事前：制作单 evidence pending 闸（`NewsProductionDomain` `brief_evidence_pending`「制作单证据未齐，待补证后再生产」）——**闸的结构相同：证据不齐不开拍** |
| 事后：OCR 回读屏上每个字，`ocr.txt` 对照 facts.md，屏幕数字与台账完全一致才算过（02-premium 内容 1） | 事后：审片返工闭环审内容，但没有「屏上数字回读对照证据源」的仪器环节 |

差距：heron 的证据闸守在**入口**（开拍前），上游多了一层**出口对账**（成片里实际显示的数字 vs 台账）。出口对账不依赖 OCR 平台也能部分实现：渲染前的场景代码里数字是显式字面量，可在代码层校验「屏上数字 ∈ 证据台账」，比 Vision OCR 更早、更确定。建议方向：制作单闸补「数据镜数字必须能溯源到证据条目」的硬校验，OCR 回读留给审片环节当辅助证据。

### 响度/冻结质检 vs 现有响度闸

heron `AudioLoudness`（TARGET −16.0 LUFS、容差 ±1.0、MAX_TRUE_PEAK −1.5 dBTP、BGM_OFFSET −12.0）与上游（≈−14.5 LUFS、≤−1 dBTP、说话时 BGM 低 10 dB）**目标与量纲同族**，heron 的闸已更严（平台竖屏标准）。真正的增量是两点：

1. **冻结检测**：`ffmpeg freezedetect=n=0.002:d=3` 一条命令，>3s 报创作静止（返工），>10s 判录制事故（重录）。heron 失败点「画面静止」目前只靠审片模型目测——这是可直接补的仪器预检，输出喂给审片当客观证据。
2. **接触表**：每 3 秒抽帧拼图，按「字溢出、压字幕、空屏、乱码字」逐张过——开场试片闸可机器判的帧问题清单可以直接从这份清单起头。

BGM 相关性检测（≥0.12）是上游「强制单 BGM」政策的配套，heron 不强制单 BGM，**不对应**。

### 「带出处」链路 vs source_url / fetched_at / sha 三字段

heron `HeronReferenceCard` 现有 `sourceRepo/sourcePath/sourceUrl`，任务口径的 fetched_at / sha 在爆款登记（trend-learn）的 `source` 结构里。上游 schema 对照：

- `sources.schema.json` 的 `fetched_at + fetch_method + snapshot + sha256` 与我们三字段**同构且更完整**：多了「快照文件哈希」这一层，让「来源后来变了」可判定。trend-learn 登记可补 sha（对 OSS 原片/拆解产物做内容哈希）。
- 真正的增量在**引用层**：我们的三字段描述「素材从哪来」，上游 facts.json 描述「**每句上屏内容**从哪来」——原子事实 + quote 原文摘录 + where 定位 + status 分级 + supersedes 链。heron 制作单证据闸现在校验「证据存在」，还没校验「这句旁白/这个数字对应哪条证据的哪句原文」。若要做「哪条闸 + 哪段输入 + 为什么拒」的完整回答，引用层 schema 是现成蓝本（已收录，可直接对照）。

## 可借点 → 闸 / 失败点映射

| 上游做法 | 对应 heron 失败点 / 闸 | 建议 |
| --- | --- | --- |
| 冻结检测 >3s/>10s + 处置分流（返工 vs 重录） | 失败点「画面静止」；审片返工闭环 | 审片前加 ffmpeg freezedetect 仪器预检 |
| 旁白对位硬规则（静止预算 ≤3s、强调预算、出现帧对齐、计数落定） | 失败点「画面静止」「主体过小」；CreativeContracts 硬校验候选 | 数字化的预算规则可进契约（竖屏底部避让直接可用） |
| 机器可判帧级清单（接触表：溢出/压字幕/空屏/乱码） | 开场试片闸 | 从这份清单起头建帧级检查项 |
| 真实数据不做中间值滚动 | CreativeContracts 数字纪律 | 契约候选 |
| 独立审片追加行 + 事实 agent 分离 + 仪器核验评审意见 | 失败点「审片 JSON 解析降级」；审片返工闭环 | 裁决结构容错：追加行不因单块 JSON 损坏中止 |
| `bg(ctx, theme)` 每镜首行清屏 +「整期一个视觉系统，换画风不换色温」 | 失败点「世界色板不符」 | 场景模板显式重置底色/主题，防跨镜残留与混搭 |
| 一个主道具贯穿、变形不换道具 | 失败点「跨镜实体连续性」 | STORYBOARD 提示词规则 |
| 开场 0.3 秒内主体必须可见 | 失败点「主体过小」 | 开场闸帧级检查候选 |
| beats.json 节拍表 + 小节线裁剪 | 失败点「拍点没有小节、不验证卡点」；BeatAnalysis/CreativeBeatCheck | BGM 目录补节拍元数据字段是前置；方法已收录 |
| sources/facts schema 引用层 | 制作单证据闸（evidence pending） | 「这句旁白挂哪条证据哪句原文」的蓝本 |
| STYLE.md 三分法改色边界 + catalog.json 单一来源 + 家族补卡按「长相+讲法」 | 失败点「世界色板不符」；Profile 体系 | Profile 卡补「不能改」边界；风格卡登记走单一目录 |
| know.js 组件（cutaway/tokens/counter/spread/bars/foot…） | 失败点「声明式场景过审率低」（给镜头 Agent 的组件弹药库扩容） | 已收录参考母本；适配 Profile 令牌与 9:16 后可用 |

备查（对不上现有闸，不硬凑）：时长五项复杂度打分与四档（13-duration）；六母版骨架（01-templates，绑旁白）；发布包做法（05，heron 抖音出口走 sau CLI 另有约束）；Renoise 增强档与 earshot 音效（外部依赖）；OCR 用 macOS Vision（Windows 需换引擎，借「回读对照」方法本身）。

## 明确不抄

- **44 模板皮肤**：STYLE.md 的配色/字体/材质、`still.jpg`、`_samples/`——heron 有自己的 Profile/色彩世界体系，且 still.jpg 是作者作品（NOTICE.md 排除）。只收字段结构与「长相+讲法」的组织方法。
- **强制 BGM**：上游是用户规定的单曲强制（自动补曲、停用其他配乐、唯一口子是用户原话换曲）；heron 是多线多曲按 lines/emotions/rhythms 加权摇号，不强制。校准思路（按人声实测校准、手写 gain 不算数）已在响度闸覆盖。
- **默认旁白**：MiMo 克隆音色、5.5–6 字/秒快节奏旁白——与 heron 无旁白竖屏基线冲突。6 母版整体绑旁白，只取讲法规则。
- **1080p60 / 16:9 / 版式坐标**：所有 px 坐标、字幕 y 位（940–1030/1044）按 16:9 推导，9:16 安全区必须重新推导（学习计划 §七已有此边界）。
- **Renoise 增强档**：外部平台积分依赖，与「能代码就代码」的 heron 基线冲突；但「AI 生成画面必须标『AI 示意』、器物结构错就改代码画」的分工值得留。
- **素材**：BGM 音频、默认音色、示例视频、封面、风格墙、动图——NOTICE.md 排除，未拷贝任何二进制。

## 边界备注

- 收录的 `qa.py` 内嵌 `bgm_force` 检查与 vibe-bgm 路径引用，**原样不可运行**（无上游 assets）；它是参考实现，不是可执行工具。
- `ocr.swift` 是 macOS Vision 专用，Windows 需替换 OCR 后端（Windows.Media.Ocr / PaddleOCR 均可），回读对照的**流程**与字段格式（`[y h] text`、@@文件名分隔）可直接沿用。
- know.js 依赖上游 `cine/engine/util.js`（el/css/ease/spring/rng 等约几百行），收录时未含——复用组件时按 heron-kit.js 的 ES5 约定重写依赖，不拷 cine 引擎。
