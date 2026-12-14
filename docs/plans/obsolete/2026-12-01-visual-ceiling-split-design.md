# 视觉上限三件事：与主线并行、合并时只接线

状态：设计稿，未实现，未提交。起因：用户给出「Heron 要像创意工作室而不是套模板工具」的愿景，要求样片基准、镜头配方、契约扩展三件都做，
且在独立 worktree 里做、不拖慢主线（dev）正在跑的 HeronKit P1，将来合并代码即可。

## 1. 愿景对照：七层已齐，缺的是这四处

| 愿景环节 | 现状（已核实） | 缺口 |
| --- | --- | --- |
| 创意/视觉/分镜导演 | `CreativeDirector` 三阶段；`VisualBible` 有 worlds、motifs、recipeRefs | 无 |
| 视觉隐喻 | `CreativeBrief.visualMetaphor` 只是一个字符串 | 没人检查它是否在片中被看见 |
| 情绪曲线 | `StoryBeat.audienceEmotion` 是文字；`MusicMap.energyCurve` 只在音乐侧 | 视觉侧没有数值曲线，无形状校验 |
| Recipe 引擎 | 192 张参考卡 + HeronKit v1（主线未提交）的 5 个原语 | 没有「叙事手势」级的组合配方 |
| 审片与质量闸 | 真视觉审片、`VideoSignalCheck`（黑场拦、冻结只记）、`CreativeBeatCheck`（只对切点） | 11-30 对比用的测量脚本没进仓库，验收靠手量 |
| 上限样片 | 只有一次对《只要想着你》的手工对比 | 没有固化的基准与样片 |

不在本轮：Three.js（旧模板线有 `three.min.js`，创意引擎没有通路，愿景自己也写「按需引入」）；
Draft/Preview/Production 三档渲染（代码里没有 profile，但当前瓶颈是 0/5 出片而不是渲染速度）；
100 分制做成闸（11-30 已定「只拦硬伤」，`QualityReport.score` 字段已在，分数只做报告不做闸）。

## 2. 无冲突原则

主线 dev 工作区未提交且正在改：`CreativeDirector`、`CreativeScenes`、`QualityReviewer`、`ShotRenderTools`、
`shot-director.md`、`director.css`、`data/creative-knowledge/README.md`、heron-kit 相关新文件。`CreativeContracts` 在主线是干净的。

- 本 worktree 只新增文件，或改主线没碰的文件（`CreativeContracts`、`CreativeContractsTest`）。
- 需要碰热文件的接线一律推迟到合并时，清单见第 6 节，每处不超过约 10 行。
- 新增的卡片放新目录 `reference-cards/heron-recipes/`，不与主线的 `heron-kit/` 同目录，避免同名同目录的合并噪声。
- 分支已快进到 dev 的 `711ca9b1b`，无自有提交。

## 3. 块 C：情绪曲线契约（先做，纯函数、可红绿）

不动 `ShotPlan`（已 17 个组件，`sanitize`/`withScene` 逐字段重建，漏带即静默丢失）。曲线挂在粒度本来就对的 `StoryBeat` 上：
悬念、探索、展开、高潮、沉淀本就是叙事拍，不是镜头；镜头已经通过 `storyBeatRefs` 引用拍。

- `StoryBeat` 新增 `Double intensity`（0 到 1，可空），保留两参旧构造器。导演用 Jackson 反序列化，
  `new StoryBeat(` 只在测试里出现，旧冻结产物读回为 null，null 表示不启用曲线规则（同 `motifs` 的做法）。
- 校验只出**警告，不抛错**：11-30 的教训是一次字幕超长毁掉整条产线。规则：
  拍数 ≥3；最高点不在第一拍；最高点在时间后 60%；末拍 ≤ 最高点的一半；全片振幅（最大减最小）≥ 0.4；
  越界值钳回 [0,1] 并警告。警告带「哪条规则、哪几拍、为什么」三样，写 WARN 日志并随计划留痕。
- 配方卡已有 `能量` 字段（低/中/高），拍的强度分档对应它，导演按拍的强度挑卡，不新造字段。
- 不做：曲线与 `MusicMap.energyCurve` 的相关度。两边谁先定、谁迁就谁，现在没证据，等有了真跑数据再说。

文件：`CreativeContracts.java`（主线干净）加字段与 `arcWarnings(Storyboard-less 的拍列表, 各拍起止)` 纯函数；
新测试类 `CreativeArcTest`。红灯先行：平曲线、峰值在开头、末拍不降、null 全跳过、越界钳制、旧构造器。

## 4. 块 A：验收基准与上限样片

- `data/tools/benchmark/measure.mjs`（新文件，仿 `data/tools/model-stub.mjs` 的 mjs 先例）：
  ffmpeg/ffprobe 输出 JSON：平均亮度、帧间差均值、硬切点（scene>0.25）、每秒窗口帧间差（据此算最长静止段）、响度 LUFS。
  不重复黑场与冻结（`VideoSignalCheck` 已有）。`measure.test.mjs` 用 lavfi 生成 3 秒合成片自检，没有 ffmpeg 就跳过。
- `docs/architecture/visual-benchmark.md`（新文件）固化三类指标：
  1. **可量**：帧间差 ≥0.6、世界切换 ≥2、响度 −14±1 LUFS、最长静止 ≤3 秒。
  2. **只能问审片**：主体尺度、世界归属、情绪曲线形状、隐喻是否被看见。11-30 已实测五个像素指标分不出好坏，所以这四项不做像素闸。
  3. **100 分制评分表**：愿景里的六个维度与权重，只作人工/审片报告的口径，不接任何闸。
- 上限样片：选 1 个题材（建议数学，已有对比数据），手写一条 20 到 30 秒竖屏 HTML 片，用 HyperFrames 渲染，
  放在 `data/benchmark/ceiling-math/`（新目录）。目的不是产出可用成片，而是量出「HTML/SVG/Canvas/GSAP 能到哪」，
  并让重复出现的写法进块 B。**它好不好看我自评不算数**，要你看过、与参考片并排比。
- 需要你给：最多 3 条你认可的参考片（文件或链接）；不给就只用已有的《只要想着你》一条。

## 5. 块 B：叙事手势配方（只写卡，不写新原语）

HeronKit v1 已有 `backdrop / subject / motion（10 动词）/ count / sweep`。块 B 把它们组合成「讲一个意思的手势」，
每张卡 = 意图、能量档、一份可运行的 HTML 骨架（只调 kit 现有 API）、已知坑、验证记录。

| 配方 | 手势 | 对应拍 | 针对的失败 |
| --- | --- | --- | --- |
| reveal 揭示 | 答案先压暗，遮罩/透明度揭开 | 悬念 | 画面静止 |
| fork 分叉 | 两条路径向相反方向拉开并各自计数（机会成本） | 展开 | 主体过小 |
| scale-cross 尺度穿越 | 大幅 PULL/PUSH 并换底层 | 展开 | 画面静止 |
| entropy 有序到混乱 | 网格元素按序号确定性散开（种子取序号，不用随机数） | 展开 | 画面静止 |
| inversion 反转 | 前景淡出、被忽略处放大脉冲（幸存者偏差） | 高潮 | 母题漂移 |
| count-impact 计数冲击 | 计数 + PULSE + sweep 同时落点 | 高潮 | 没有可见事件 |
| settle 沉淀 | 缓慢退镜、降亮、收到低能量 | 沉淀 | 结尾静止 |
| converge 聚焦收束 | 散点向一个主体汇聚 | 展开/高潮 | 主体过小 |

- 全部遵守 kit 七条契约：只动 transform 与 opacity、同一元素单写者、颜色只读令牌、ES5。
- 目录：`reference-cards/heron-recipes/<配方>.md`，会被 `list_reference_cards` 扫到，**不需要改任何 Java**。
- 验证：把主线 `heron-kit.js` 只读复制到临时目录（不入库、不入本分支），逐张渲染 `hyperframes check` 并抽帧断言帧间差。
  kit API 若在合并前变动，卡里的骨架要跟着改，这是块 B 的主要漂移风险。
- 晚升规则：先写前四张（reveal、fork、scale-cross、entropy）并验证；后四张等前四张在真跑里被用过再补，
  否则就是「货架变清单」。

## 6. 合并时的接线清单（等主线提交 P1 之后做）

| 热文件 | 改动（约） |
| --- | --- |
| `CreativeDirector` 第 28 到 29 行提示词 | `storyBeats` 每项加 `intensity`（0 到 1）；`sanitize` 里钳回范围 |
| `CreativeDirector` 分镜输入 | 每拍的强度随计划传给分镜与选卡（约 3 行） |
| `QualityReviewer` 提示词 | 加两句：`visualMetaphor` 必须在至少一镜被看见；各拍画面强度是否符合声明的曲线 |
| `CreativeScenes.brief()` | 本镜所属拍的强度与隐喻各注一句（约 4 行） |
| `data/creative-knowledge/README.md` | 目录角色表加 `heron-recipes/` 一行 |
| `ShotRenderToolsReferenceCardTest` | 若有按卡片总数的断言，随之更新 |

## 7. 实施顺序与出口

C（红灯到绿灯，跑受影响切片）→ A 的测量脚本与基准文档 → B 前四张卡与验证 → A 的上限样片（最重、要你看）。
出口：`CreativeArcTest` 全绿；`node --test` 测量脚本自检过；前四张配方 `hyperframes check` 0 错误且抽帧有运动；
其余靠主线 P1 合并后的五题材真跑，我不在这里声称出片率会提升。

### 实施结果（2026-12-01 收尾）

- 块 C：`StoryBeat.intensity` + `arcWarnings` 落地，`CreativeArcTest` 10 例全绿；
  `CreativeContractsTest` / `CreativeDirectorTest` 受影响切片全绿。
- 块 A：`measure.mjs` + 自检 4 例全绿；`docs/architecture/visual-benchmark.md` 立稿。
  上限样片 24s 渲染通过，最长近静止 0.43s、响度 −14.5 达标；帧间差 0.397，
  未到 0.6——慢节奏单主体片靠全画面慢运动只能到 0.3~0.4，基准文档已按片型分口径。
- 块 B：前四张卡（reveal/fork/scale-cross/entropy）骨架全部过 check + draft 渲染 + 运动门槛，
  验证记录（kit sha256:2b8e752289aa）已写进各卡。reveal 卡踩出新坑：
  `data-layout-allow-occlusion` 版式审计认遮挡物侧、对比度审计认文字侧，两边都要写。
- 过程中新发现的 kit 坑（多条 count 同元素叠加、SHIFT 终点位移语义、漏 mount 停 t=0）
  记在 `data/benchmark/ceiling-math/README.md`，等主线提交 heron-kit 卡后并入其「已知坑」。

## 8. 风险

1. kit API 漂移让配方卡过期（缓解：卡里写验证日期与所对的 kit 文件大小，合并时复验）。
2. 曲线只出警告，模型不照做也不会被拦，本身没有程序化保证；先看真跑里警告出现率再决定要不要升级为返工。
3. 上限样片是人工产物，不能代表流水线能力；它的价值是给验收一条「上限」线，不是证明引擎已到位。
4. `intensity` 与音乐能量曲线暂不挂钩，音画是否同步仍只靠现有 `CreativeBeatCheck` 的切点对齐。
