# 共享绘制库（HeronKit）：架构与分阶段计划

状态：设计稿，未实现，也没有跑任何测试。2026-12-01 用户决定「先做共享绘制库，架构定了再测试」，
本稿因此取代 [shared-visual-system-design](2026-12-01-shared-visual-system-design.md)「共享绘制库收割规则」里
「等出片后再建」的触发条件。其余原则保持：货架不是清单、库不依赖单镜代码、不做母题 DSL、只借方法不抄码。

## 1. 为什么现在做：第 5、6 轮真跑数据

五题材各跑两轮（`HERON_ACCEPTANCE_FRESH=1`，真模型加真视觉审片），共 10 次，0 次出片。镜头级结果：

| 首轮实现 | 尝试数 | 过审 |
| --- | ---: | ---: |
| 声明式 SCENE_SPEC | 18 | 0（17 REPAIR、1 REJECT） |
| 镜头 Agent 手写 HTML | 34 | 8 |

基线文档记录的前三轮里，声明式场景 31 次尝试一次没过；这里第 5、6 轮又 18 次一次没过。能过审的镜头几乎全靠 Agent 每次从零手写约 10 KB HTML
（53 份历史镜头 HTML 合计 563 KB，平均约 10.6 KB），同一批写法被反复重写。

52 条返工记录里：`failed_quality` 43、版式闸 `news_check_failed` 8、`creative_shot_rejected` 1。
审片意见关键词（一条可含多项，粗略子串计数）：

| 问题 | 行数 / 52 |
| --- | ---: |
| 画面静止、帧间几乎一样 | 29 |
| 母题或观感漂移 | 27 |
| 主体过小、小图钉 | 21 |
| 世界不符 | 16 |
| 文字遮挡 | 8 |

版式闸规则命中（共 19 次）：`gsap_non_transform_motion` 5、`gsap_repeated_fromto_without_baseline` 4、
`overlapping_gsap_tweens` 2、`sweep_static` 2、`panel_out_of_canvas` 2，另有 `text_occluded`、`escaped_container`、
`contrast_aa_failure`、`composition_file_too_large` 各 1。

## 2. 参考仓库核对（读了目录和关键文件，不转述）

本表替换旧文档里两处写错的路径：`vibe-knowledge` 没有 `engine/primitives`，货架是 `skills/vibe-knowledge/kit/know.js`；
huashu 的引擎在 `scripts/engine/lib`，不在仓库根的 `engine/`。「共享库是主流」的结论不变。

| 仓库 | 货架在哪 | 怎么组织 | 进货与边界规则 | 许可（文档记录） | Heron 取什么 |
| --- | --- | --- | --- | --- | --- |
| vibe-knowledge-film | `engine/vk.js`、`engine/vk-kit.js`（读了头注释与导出） | 只收每条片都会出现的语法件：字幕、片名卡、HUD、章节标、flash/ripple、噪点、光线；三套 world 各有配色与字幕样式 | 头注释原话：「货架，不是清单：只有这些是每条片都会出现的；每章的道具在各自的 film.js 里现画」 | NOASSERTION（仓库未声明许可，只学方法）| 货架边界；所有件是 `(fr, t)` 纯函数；噪点按 `fr.frame` 播种以支持任意帧 seek；全屏效果链式叠加；先画场景再画 gauge 和字幕的绘制顺序约定 |
| vibe-knowledge | `skills/vibe-knowledge/kit/know.js`（28 个导出） | 按表达件：plate、layers、counter、trail、spread、bars、chapter、focus、stamp、cutaway、tokens… | 头注释称「时间 t 的纯函数」：创建时建一次 DOM，之后 `update(t)`；由 `tools/new_film.py` 复制进每个系列；后加的段落标注来自哪条片 | MIT | `create → update(t)` 形态；晋升靠「标注出处」 |
| weilanx | `src/library/`（README 40 KB 兼目录） | 共享内核（anim、cues、fx、ui、icons、theme）加按风格的子库（vox、gilded、warm-desk…）；`warm-desk/motifs.tsx` 是主视觉组件模块 | 原话：「做新一期时先在这里找，找不到再在自己那一期里写；写完觉得下次还能用，就挪进来并补一行到这份目录。素材库只能依赖素材库，不能 import src/episodes/」 | MIT | 晋升规则、依赖方向、README 当索引、每段风格末尾写「要点」（做什么、别做什么） |
| huashu-art-motion | `scripts/engine/lib/`（22 个按能力分的模块：brush、camera、chart、collage、diagram、finish、motion、paint、palettes、post、rig、toon、typo、ui…） | 按能力；`clip_schema.json` 为 8 种 grammar 各声明允许的 cue kind 与必填字段 | `clip_lint.py` 渲染前校验；另有 `storyboard_lint.py`、`film_gate.py`、`subzone_gate.py`（字幕区闸） | MIT | 「库配套 lint」纪律。它的 DSL 是片段语法，不是母题 |
| Frametell | `packages/engine/lib/`（28 个按图型分的模块：flowgraph、fsm、gauges、matrix、ranking、waffle…） | 按图型，类型化输入 | 只读到目录 | AGPL-3.0（GitHub 元数据）| 只学「图型模块吃结构化数据」，不收文件 |
| video-shotcraft | `template/src/aifl/` 加 `themes/` | 组件加主题；卡片是 md 加 demo | — | Apache-2.0 | 卡格式（本仓已用） |
| openmotion | `library/`：components、design-systems、brandkits、skills、templates，外加 `ENTRY_TEMPLATE.md` | 条目 9 字段：名称与类型、状态、用途、入口、输入与可改项、示例与预览、出处、许可、验证 | 原文：清单是写作辅助而非运行期清单，没有自动登记，靠手维护的文件列表 | Apache-2.0 | kit 卡片借「已知坑、验证」两栏 |
| anything2explainer | `template/src/{ui,fx}.tsx`、`common/`、`overlay/`、`shots/` | 图元、光效运镜、每镜 TSX 组合 | — | PolyForm NC | 仅方法，不收文件 |
| OpenMontage | 根目录有 `remotion-composer`、`lib`、`tools`、`skills`、`styles`；根目录没看到 `motion-primitives/`（未下钻） | — | 未核实 | AGPL-3.0（GitHub 元数据）| 不引 |
| vibe-knowledge-video | `SKILL.md`、`assets/`、`docs/`、`examples/`、`references/`、`scripts/`（只读到目录） | 方法论：visualization-design、visual-grammar、quality-gate、beat-scaffold | docs 记录的四份文件，未逐份读 | NOASSERTION（只学方法）| 「把文案演出来」（已写进 shot-director.md） |
| YouTube-AI-Motion-Graphics | `boards/`、`prompts/`、`skills/`、`tools/`、`checks.md`（只读到目录） | Board Catalog：按内容选板型 | — | MIT | 「按内容选件」的目录思路 |
| hyperframes registry（本仓已收） | `data/creative-knowledge/reference-cards/hyperframes-registry/`：components 15 件加 blocks | 官方组件，继承宿主画布 | — | Apache-2.0，随库附 ATTRIBUTION | 唯一已有的货架，但是「读卡再抄写」式。count-up、number-wheel、svg-stroke-trace、conic-progress-ring 可改写进 kit（补 ATTRIBUTION） |

docs 里其余仓库的分流（只读了 `video_study.md` 全文与 `reference_github*.md` 的相关段落，`_2/_3/_4` 只扫了标题）：

| 仓库 | 结论 |
| --- | --- |
| diagram-design（MIT，52 种图型，自包含 HTML+SVG） | 后续 `diagram` 模块的审美基准，v1 不进 |
| vizzu-lib | 图表间过渡的动画模型，后续 `chart` 模块再看 |
| lemo-opuscar | 「风格=提示词+代码」已被吸收为配方卡思路，不搬本体 |
| rea-video、PySceneDetect | 属于「收割」环节的参考片逆向，不是货架 |
| Remotion、Motion、Motion Canvas、oil-motion | 不同运行时，不进货架 |
| 本仓 `behaviors/`（chart、race、focus…） | 依赖旧模板骨架的全局变量（如 `focus.js` 读 `declared`、`facts`、`svg`、`sceneCount`），不能直接上架 |

顺带发现的缺口：`list_reference_cards` 的扫描根是 `creative-knowledge/reference-cards`（`ShotRenderTools.java:83-85`），
所以放在 `behaviors/` 里的 `race.card.md` 镜头 Agent 看不见。kit 的卡片必须放在 `reference-cards/heron-kit/` 下才会被索引。

## 3. 失败数据决定货架内容（v1 五个模块）

53 份历史镜头 HTML 的重复写法（粗略子串计数，含更早轮次）：`scan/sweep` 30、`grain/noise` 34、
`radial-gradient` 27、`z-index` 27、`innerText/textContent` 26、`box-shadow` 21、`repeating-linear-gradient` 12；
`counter/odometer` 与 `stroke-dashoffset` 都是 0，说明计数器全是手写 `innerText` 硬凑。

| 模块 | 对应的失败证据 | 内容 |
| --- | --- | --- |
| `stage` | 主体过小 21、遮挡 8、`panel_out_of_canvas` 2、`escaped_container` 1 | 分层常量（背景 0、装饰 2、主体 10、特效 14、文字 20）；主体容器（≥55% 宽、避开 Y≥1280 字幕带，沿用 `shot-director.md` 现有安全带规则） |
| `backdrop` | 世界不符 16、`radial-gradient` 27 份各写各的 | 读 tokens 的分层底：渐变、光晕、静态纹理；不做逐帧噪点（见风险 3） |
| `motion` | 画面静止 29 | 动作词汇直接用 SceneSpec 现有 18 个 Motion（SHIFT_X/Y、PUSH、PULL、GROW、ROTATE、REVEAL、FADE、FLIP、PULSE、SCAN、SCATTER、GATHER、REPLICATE、DRAW、FLOW、ORBIT、FOLD）；幅度钳到主体 10% 以上；只动 transform 与 opacity |
| `count` | 数学第 6 轮计数器始终显示 0；手写 `innerText` 26 份 | 时间的纯函数计数，seek 到任意帧结果一致 |
| `sweep` | `sweep_static` 2、`scan/sweep` 30 份重复 | 扫光条，transform 位移 |

版式闸里的 `gsap_non_transform_motion`（5，动画了 `letterSpacing`）、`gsap_repeated_fromto_without_baseline`（4）、
`overlapping_gsap_tweens`（2）由「kit 内部只动 transform/opacity、同一元素同一属性单写者」从构造上避免。

## 4. 架构：三层，货架外链

```
Tier 1 货架 HeronKit    仓库自有，手写加测试，跨片复用
   data/creative-knowledge/kit/heron-kit.js        单文件 ES5，≤25 KB
   → 每个镜头 stage/vendor/heron-kit.js            外链，不内联
   卡片 data/creative-knowledge/reference-cards/heron-kit/<模块>.md
Tier 2 片级道具 FilmProps（P3，按需）   每片生成一次、冻结、跨镜复用
   对应 vibe-knowledge-film 的 film.js、weilanx 的 motifs.tsx；是代码不是 DSL
Tier 3 镜头 HTML        每镜 Agent 只写本镜独有的东西
```

外链而不内联的理由：
1. 镜头 HTML 上限 60,000 字符，且 Agent 每次尝试都要整份重新输出。现在平均约 10.6 KB，内联一个约 20 KB 的库会让每次尝试的输出翻几倍。
2. kit 的 SHA-256 可以并进续跑缓存键，改了 kit，旧镜头自动失效。
3. 先例一致：`vk-kit.js` 与 `know.js` 都是复制进每片目录的外链脚本。

代价：HyperFrames lint 只分析 HTML 里的内联脚本，外链脚本是 lint 盲区，只有渲染后的版式审计（遮挡、出画布）仍然有效。
补偿措施见第 7 节：kit 夹具渲染检查加 Java 静态扫描。

用法示意（仅示意，API 在 P1 定稿）：

```js
var k = HeronKit.begin({ root: "#root", durationMs: 4200 });
k.backdrop();                        // 分层底，全读 tokens
var host = k.subject();              // 安全区主体容器
k.count(el, { from: 1, to: 2, atMs: 800, durMs: 600 });
k.grow(host.firstChild, { to: 2, atMs: 1200, durMs: 900 });
k.sweep({ atMs: 1500, durMs: 1000 });
k.mount(tl);                         // 全部 update 挂到同一条暂停时间线
```

`creative-scene.js` 已经示范了这个形态：按毫秒重绘、末尾注册 `window.__timelines['shot']`（第 368 行）。

### kit 契约（每个函数都必须满足）

1. 时间的纯函数：不用 `Date`、`Math.random`、上一帧状态；噪点只能按帧号播种。
2. 动画只动 `transform` 与 `opacity`，不动 `letterSpacing`、`width`、`top` 等会引发重排的属性。
3. 同一元素同一属性单写者：kit 动自己建的外层，镜头代码只动自己放进 `host` 的内层。
4. 颜色只读 tokens（`--bg`、`--fg`、`--accent` 及派生量），不写死色值。
5. 分层常量固定，装饰层 `pointer-events:none` 且不盖住文字层。
6. 幅度下限：`motion` 动词把幅度钳到主体 10% 以上，并返回实际幅度。
7. 不联网、不 import、ES5 语法（沿用 `creative-scene.js` 开头注释里记录的内联解析器限制）。
8. 每个导出配一张卡，卡里必须有「已知坑」。

## 5. 接入点（要改的地方）

| 文件 | 改动 |
| --- | --- |
| `CreativeScenes.java` `produce()`（约第 96 行）与 `prepareCandidate()`（约第 758 行） | 把 kit 与 gsap、字体一起复制进 stage 的 `vendor/` |
| `CreativeScenes.java` `sceneInput()`（约第 754 行） | 哈希里并入 kit 的 SHA-256 |
| `CreativeScenes.java` `attemptShot` 的 goal | 加一行货架索引（模块名加一句话，约 600 字符） |
| `ShotRenderTools.writeShotHtml` 的描述与 `prompt/shot-director.md` | 允许引用 `vendor/heron-kit.js`；加「先用货架，货架没有的才自己写」；`BANNED` 不动 |
| `reference-cards/heron-kit/*.md` | 新卡，沿用现有 frontmatter（一句话、适用、时长、能量、标签） |
| `data/creative-knowledge/README.md` | 目录角色表加 `kit/` 一行，来源写「heron 自研」 |
| `docs/architecture/heron-video-director-adr.md` 第七节 | 弹药库三种形态增补第四种：外链运行时，与「读卡再抄写」的区别在于不经过 Agent 转抄 |
| 日志 | 每镜记一个 `kit_used`（HTML 是否含 `HeronKit`），用来量采用率；不加新的拒绝闸 |

不加「没用 kit 就拒绝」的闸：Agent 完全可能不用，先量采用率，再决定要不要加。

## 6. 阶段计划与触发条件

| 阶段 | 内容 | 触发或出口 |
| --- | --- | --- |
| P0 | 本稿，订正旧文档的触发条件和两处路径 | 已完成 |
| P1 | 货架 v1 五个模块，加卡片、静态扫描、接入点第 5 节 | 出口：夹具渲染 `hyperframes check` 0 错误；`kit_used` 可见；复跑后版式闸返工（现 8/52）和「画面静止」（现 29/52）占比下降。具体目标等 P1 实测基线再定，不预先承诺 |
| P2 | 声明式并入 kit：首试改走 HTML+kit（一个开关，不删代码）；`creative-scene.js` 的 shape 绘制抽成 `HeronKit.shapes`，编译器变成 kit 的一个客户端；SceneSpec 校验保留 | 触发：P1 复跑后声明式首试通过率仍 <20%（现 0/18）。出口：`CreativeSceneCompilerTest` 保持绿；开关关闭时 `creative-scene-plan` 模型调用为 0 |
| P3 | FilmProps：规划阶段生成一次道具代码，渲一张道具总览并审一次，通过后冻结，复制为 `vendor/film-props.js`；失败降级为现状（文字母题约束），并记录哪道闸、哪段输入、为什么拒 | 触发：P1 后「漂移」仍占返工行 >30%（现 27/52≈52%） |
| P4 | 晋升账本：`kit/CHANGELOG.md` 记每次进货的出处镜头（know.js 做法）；每次验收后跑收割脚本，候选进 `kit/CANDIDATES.md`，人审后入库 | 持续 |

晋升规则沿用旧稿：同一画法在 ≥2 个镜头或 ≥2 条片重复才进库；库不得依赖单镜或单题材代码。
v1 五个模块的重复份数都远超这个门槛（见第 3 节）。

## 7. 测试策略（架构定稿后才执行）

1. 静态（Java `CreativeKitTest`，纯字符串）：kit 里不得出现 `Math.random`、`Date`、`fetch(`、`repeat: -1`、`=>`、反引号、`require(`、`import`；体积 ≤25 KB；每个导出都有卡片；卡片含「已知坑」。这是对外链盲区的补偿。
2. 纯函数：`node --test`。`data/tools` 现在没有测试脚本，`npm test` 还是占位，新增 `data/tools/test/kit.test.mjs`，测幅度钳制、安全区适配、计数的纯数学。
3. 渲染夹具（render 标签，默认排除）：一份用到全部模块的夹具镜头，走 `hyperframes check`，再抽几帧断言帧间差，防静止。
4. Java 接入：`prepareCandidate` 复制了 kit；kit 变化时 `sceneInput` 变化；`list_reference_cards` 含 heron-kit 卡；任务卡含货架索引。
5. 最后才跑五题材真审片。

## 8. 待定决策

| 编号 | 问题 | 建议 |
| --- | --- | --- |
| D1 | 声明式首试怎么处理 | P1 不动，P2 按触发条件改开关，不删代码 |
| D2 | kit 外链还是内联 | 外链（第 4 节三条理由） |
| D3 | FilmProps 何时做 | 只在触发条件满足时做，P1 不做 |
| D4 | 许可 | kit 全部自写。MIT、Apache-2.0 的仓库只当设计参考；确要改写的实现只取本仓已收且附 ATTRIBUTION 的 hyperframes registry。AGPL、PolyForm NC 的仓库不看代码细节、不收文件 |

## 9. 风险与未核实项

1. Agent 可能无视货架继续手写。对策是先量 `kit_used` 采用率，再决定要不要加闸；这是赌注，没有程序化保证。
2. 外链脚本是 lint 盲区，补偿靠第 7 节的静态扫描加夹具渲染，缺一不可。
3. 纹理不得做成逐帧噪点：逐帧变化的像素会骗过冻结检测（最长静止 ≤3 秒）却骗不过审片员，等于自欺。`backdrop` 只做静态纹理。
4. 上表中的数字来自第 5、6 轮日志的粗略子串计数，一条返工记录可含多个关键词，百分比只用于排序，不当精确指标。
5. 未核实（许可已在第 10 节用 GitHub 元数据补齐）：OpenMontage 的 `motion-primitives/` 在不在；Frametell、YouTube-AI-Motion-Graphics、vibe-knowledge-video 只读到目录；`reference_github_2/3/4` 只扫了标题。
6. kit 的 API 细节、模块边界都是第一版设想，P1 动手前会再过一遍。

## 10. 第二轮借鉴：docs 里其余仓库（2026-12-01，只读，未改代码）

许可来自 GitHub 元数据：vibe-knowledge-film、vibe-knowledge-video、whiteboard-teacher-video 为 NOASSERTION，vox-ai-motion-graphics-generator 无许可证，这四家只学方法、不抄文；vibe-knowledge、agent-video-toolkit、oil-motion 为 MIT，open-design 为 Apache-2.0，OpenMontage、Frametell 为 AGPL-3.0。

| 来源 | 读了什么 | 能借的方法 | 候选 |
| --- | --- | --- | --- |
| oil-motion（MIT） | `references/motion-patterns.md` | 动作分三层：素材语义、容器编排、UI 状态；后两层交给程序，不进生成。与 kit 的分工一致（位移、缩放、遮罩、层级归 kit，只有语义变化才让 Agent 画）；验收看「停在中间也看得懂」，审片取样已覆盖 | 无需动作 |
| oil-motion（MIT） | `references/qa.md` | 上游失败即停；Pilot 批准文件记工件 SHA-256，工件变了批准失效；连续帧链加**成片接缝检查**：上一段解码尾帧对下一段解码首帧，并与计划比对防误差累积。Heron 已有开场先投资闸与 manifest 哈希，缺的是相邻镜头接缝的程序化比对 | **C1** 接缝闸：同一世界的相邻镜头比尾帧与首帧的色彩直方图距离，不靠视觉模型先抓「世界不符」（现 16/52） |
| open-design（Apache-2.0） | `craft/animation-discipline.md` | 动效只在传达空间、时间、状态变化时才有位置，装饰与填静默不算；闪烁每秒不超过 3 次（WCAG 2.3.1）；奖励类动画一次性。与现有「节拍点闪烁不算可见事件」同向 | **C2** 把「任意 1 秒内闪烁 ≤3 次」写进 kit 契约与审片；kit 目前没有闪烁件，暂无违规 |
| open-design（Apache-2.0，原文改编自 MIT 的 refero_skill） | `craft/anti-ai-slop.md` | 七宗罪里可程序检查的：默认 Tailwind 靛紫（#6366f1 等 7 个值）、两段式「信任」渐变、emoji 当图标、编造数字、占位文案；`var(--accent)` 每屏可见 ≤2 次；每条标明是「linter 强制」还是「指南」 | **C3** Java 静态扫描镜头 HTML，命中靛紫值、emoji 图标、占位文案直接进返工意见，零模型调用（项目早有「不用靛紫」结论，镜头 HTML 缺对应扫描） |
| vox-ai-motion-graphics-generator（无许可证） | `references/beat-layer.md` | 叙事弧枚举（hook_payoff、pas、bab、how_it_works、timeline、man_in_hole）；Hook ≤3 秒；每个节拍拆成两镜，先广后细；景别五档；运镜与镜内元素动作分开，每镜动多个元素 | **C4** 提示词级、零代码：历史挂 timeline，经济与心理挂 man_in_hole，数学与 AI 挂 how_it_works；分镜提示加「相邻镜头景别要变」。会改变导演输出，等 kit 复跑基线出来再动 |
| whiteboard-teacher-video（NOASSERTION） | `references/storyboard-method.md` | 写分镜前先答三问；五段结构占比（Hook 前 5–10 秒、直觉 15%、机制 40%、例子与数字 25%、收束 10%）；一页一观点，2–4 秒必须出现新东西；`object` 禁用布局词，`action` 禁用「出现、显示、淡入」这类空词，字数 ≤8 | **C5** 分镜 action 空词黑名单，命中则契约校验打回；需先看 `ShotPlan` 现有 actions 字段 |
| agent-video-toolkit（MIT） | `lib/` 目录与 `lib/transitions` 文件名 | Remotion 的 TSX 运行时，不同运行时，不进货架；`TransitionGallery.tsx` 可当转场清单参考，Heron 已编译转场 | 不动 |

只看了目录或标题、未读正文：open-design 的 charts、ui-audit，agent-video-toolkit 的 lib/components，whiteboard 的 `ftcheck.py`，claude-real-video，MoneyPrinterTurbo、Toonflow、hypit、openfilm、stickman、vizzu-lib 等。

结论：本轮不改代码。C1、C3 不调模型，优先；C4 会混淆变量，等 kit 复跑基线之后。
