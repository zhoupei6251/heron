我知道你要做的是什么，而且我认为这次应该把 Heron 的视频线重新审视一次，而不是继续在现有架构上增加几个 Agent、模板或者动画组件。

你要做的不是普通的 AI 新闻视频生成器，也不是把数据放进图表、配上旁白就算完成。

**你要做的是一个能够自主发现选题、自主构思、自主设计视觉表达、自主编排动画，最后产出具有抖音「Vibe 知识大赏」风格的视频创作系统。**

我理解的目标成片有这些特点：

- **强视觉冲击：** 开场几秒就能抓住注意力，不能是普通 PPT 式标题页。
- **高密度信息：** 有知识、有反差、有数据、有观点，但不是机械地罗列资料。
- **视觉不断变化：** 大字、图形、数据、界面、地图、人物、空间、镜头运动、转场可以根据叙事自由组合。
- **音乐与节奏：** 画面变化、文字出现、重音、音效和音乐节拍要相互配合。
- **叙事有记忆点：** 有悬念、有递进、有反转、有高潮、有结尾，而不只是把一篇文章拆成几个镜头。
- **每条视频有自己的创意：** 同一个主题可以采用完全不同的视觉语言，不应该被固定模板限制。

我已经开始检查你 GitHub 上的两个最新开发分支：后端 `heron/dev` 和前端 `heron-ui/dev`。这次会以实际代码为依据，不把之前讨论过的设计当成已经实现的功能。

## **一、先把 Vibe 知识大赏理解准确**

我专门核对了近期的抖音活动内容和几个专门制作这种视频的 GitHub 项目。

它不是单纯的黑金风格，也不是所有视频都必须使用同一首音乐。

它的核心是：

**用代码把一个知识概念演出来，让观众通过视觉变化理解知识，而不是听人把知识念出来。**

抖音官方对这类创作的描述也强调了：用代码动画、结合创作者自己的见解、仔细打磨和核实，以意想不到的形式重新表达知识。

[image](https://www.google.com/s2/favicons?domain=https://www.douyin.com\&sz=32)

抖音+1



[南京大学缪峰团队获企鹅科普视频大赛最佳作品奖-南京大学](https://images.openai.com/static-rsc-4/qOheipy1s5qoDMHjLdrumBkvaEltNh8nPBgGzKKoj-cbPV_stGgkLvawWObX_clyEjHlXKo3P1JXjmt-3Mn6b3cf--aPgLPvrB74aePs5mE3yekQBG-JHvXlwLb48NBDCbo_Y03zqI-se5n4oddEYVr_lO3H0dUgvENOb3dU-o8?purpose=inline)

**视觉表达**

深色空间、精致字体、光影、颗粒、金属质感、动态图形、空间层次、视觉隐喻。

[Hilbert's Sixth Problem Partially Solved After 125 Years: A 2025 Mathematical Breakthrough Illuminating the Arrow of Time | Articles | JapanTalkback | Japanese news, Japanese reactions, global discussion.](https://images.openai.com/static-rsc-4/-q2kdzzHcbLJdinU_LZqNPazdO6Uwj-9D6sQm2fLVYzloFO_NDMdV7-tmKXybfnrytd9YV10m_ApyKQH-Bi7NEY3No6Jr96EmxvhPBewG0HPhNWa41jEqtfbY7N2BPmcE3_aUFzooLGXgVWvltsLUz3hv0A7BkWC7qpzRUqYPsk?purpose=inline)

**知识表达**

把抽象概念转化成可以看见的东西。例如把概率变成一场真实的选择过程，把复利变成不断增长的物理世界。

[- YouTube](https://images.openai.com/static-rsc-4/m7v5yHwDSRQVM-yiotQzntEVKuNBHXZ44WcxWFCaa3ZmDOquxVUf8FneZ6Du8ta7Srzw2hc8Fu-04QZoYLIeGQJ7ekoBkbQQB_bcdAqdE7RM37XdWRrBb-RLdqo5gFqR58OMo5LSIM7pTyQMMXexNtC5i5Qa8GHVTVu12KlGjDI?purpose=inline)

**节奏表达**

音乐驱动字幕、图形、转场、揭示和高潮。不是视频做好以后再随便铺一首 BGM。

还有一个非常重要的特点：主流 Vibe 知识短片往往采用**无旁白、字幕承担讲解、代码动画承担演示、音乐承担情绪和节奏**的形式。也存在其他变体，但我建议 Heron 首先把这种形式做成主力。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+2



我特别建议研究三个项目：

- [vibe-zhishi](https://github.com/gnipbao/vibe-zhishi?utm_source=chatgpt.com)：选题、查证、视觉方向、17 秒开头试片、节拍、逐帧审片、完整交付。
- [vibe-make](https://github.com/steseven/vibe-make?utm_source=chatgpt.com)：从研究稿、音乐时间轴到分镜、样片和成片的完整工作流。
- [vibe-knowledge](https://github.com/worlds3/vibe-knowledge?utm_source=chatgpt.com)：Canvas 逐帧渲染、音乐分析、纯时间驱动画面。

它们最值得 Heron 借鉴的不是 Skill 这个包装，而是**创意设计、音乐时间轴、视觉实现、审片这几个环节的完整性**。

## **二、Heron 最新代码审查结果**

**代码检查基准**

已读取最新 dev

后端：zhoupei6251/heron · dev

# **0f548031**

2026-11-30 09:28（北京时间）

前端：zhoupei6251/heron-ui · dev

# **e5406430**

本次读取到的分支版本

我的总体判断：

建议重构视频创作核心

**Heron 已经有了一个不错的 AI 视频导演雏形，但距离真正能够稳定产出 Vibe 知识大赏级别的作品，还有明显差距。**

我不建议推倒整个 Heron。选题发现、候选池、编辑决策、证据快照、生产任务、资产管理、发布管理等基础设施值得保留。

真正需要动的是视频创作的核心架构。

### **2.1 现在已经做得不错的部分**

| 当前能力                     | 我的评价               |
| ------------------------ | ------------------ |
| Editorial 选题决策           | 保留，方向正确            |
| Dataset / Knowledge 证据体系 | 保留，是内容可信度基础        |
| Visual Profile           | 保留，但要升级            |
| TreatmentDirector        | 保留创意规划思想，重构契约      |
| ShotDirectorAgent        | 保留逐镜 Agent 思路，重构执行 |
| creative-knowledge       | 非常值得保留和扩展          |
| HyperFrames              | 保留，不需要因为 Vibe 换掉   |
| BGM / SFX / FFmpeg       | 保留，重构时间轴关系         |
| 视频质量闸门                   | 保留，但必须升级审片能力       |

特别是你已经把原来模板中心的架构改成了：

内容理解 → 叙事设计 → 视觉方向 → 镜头创作 → 渲染。

这个方向是对的。

`data/creative-knowledge/` 也已经从传统模板库转成了知识弹药库，里面有 Video Shotcraft、HyperFrames 组件和 Huashu Art Motion 等参考资产。这一点我很赞成。

### **2.2 我发现的六个关键问题**

**问题一：现在的默认创作模式仍然不是 Vibe。**

`TreatmentDirector` 中：

- `vibe` 是可选参数，默认 false。
- `noNarration` 也是可选参数，默认 false。
- 只有打开 Vibe 后，镜头 Agent 才会得到视觉隐喻、观众参与等额外指令。

这意味着当前系统即使成功完成制作，也可能只生成一条有动画、有旁白的普通科普视频。

而你的主要目标应该反过来：

- Vibe Knowledge 是默认创作模式。
- 无旁白是默认音频模式。
- 只有选题确实需要讲述、引用或复杂解释时，才允许切换成旁白模式。

**问题二：导演规划和实际镜头之间存在结构性限制。**

当前 `TreatmentDirector` 让模型规划 3～8 个镜头。

但 `DirectorPipeline.storyboard()` 要求：

`timeline.size() == scenes.size() + 1`

同时 Treatment 镜头数必须等于 timeline 数量。

这实际上又把镜头数量绑定到了原始脚本的场景数量。

更重要的是，Treatment 输出的 `narrationText` 并没有真正成为镜头内容的唯一依据，`shotBrief()` 仍然从原始脚本提取旁白。

这就产生一个问题：

**AI 看起来在自主设计分镜，但实际上仍然受到原脚本分段方式的限制。**

我建议彻底解除这种一对一绑定。

**问题三：音乐还没有真正成为导演。**

目前已经有：

- `BeatAnalysis`
- `BgmCatalog`
- `SoundCue`
- `SoundCueMixer`
- `vibeGoal()`

但现在主要是把节拍时间传给镜头 Agent，告诉它关键视觉冲击尽量落在节拍上。

这不等于真正的音乐驱动创作。

需要进一步做到：

- 音乐段落决定叙事能量曲线。
- 重拍决定重要视觉动作。
- 音乐高潮决定知识揭示的时机。
- 安静段决定留白和反思。
- 转场根据画面运动和音乐节奏设计。
- 每个关键动作都有对应的音效设计。

而且当前 `BeatAnalysis` 主要提供拍点，不等于完整的音乐能量和乐句分析。

**问题四：镜头创作的 QA 还不够。**

当前 `NewsDirectorExecutionStage` 已经可以：

1. 让 Agent 生成单镜 HTML。
2. 渲染单镜预览。
3. 抽取中间帧。
4. 交给视觉审稿。
5. 生成返工笔记。

这是一个很好的起点。

但现在的返工审查主要看一张中间帧，最终整片才进行组合渲染。

它不能充分验证：

- 动画是不是连贯。
- 关键动作有没有卡点。
- 转场有没有跳变。
- 运动是不是太单调。
- 画面是否在知识揭示时真正发生变化。
- 全片有没有持续的视觉吸引力。

**一张截图漂亮，不代表视频漂亮。**

**问题五：Knowledge Profile 的视觉方向不够符合目标。**

我检查了 `data/profiles/knowledge/profile.json`。

目前它的定位是：

`暖纸浅底 + 杂志科普图解 + Vox/Kurzgesagt`

这是一种合理的科普视觉风格，但不应该成为 Vibe 知识大赏的默认视觉风格。

它可以作为一种可选视觉方向保留。

我建议单独设计 Vibe Profile：深色空间、克制的强调色、动态字体、材质、光影、空间运动，以及贯穿全片的视觉母题。

**问题六：你现在的视觉自由度还是不够。**

你已经取消了旧模板填充架构，但现在仍然存在：

- Profile 决定较多的画面风格。
- Treatment 只有有限的镜头类型。
- 技法通过固定词汇传递。
- 镜头数量受脚本场景约束。
- 每个镜头仍然独立创作 HTML，最后通过固定组合方式串起来。

这比原来的模板填充先进，但还没有完全实现你想要的：

**Agent 根据知识本身，决定应该用什么视觉语言、什么画面、什么动作，以及如何把整个视频变成一场完整的视觉体验。**

## **三、我建议的目标架构：Heron Creative Director**

我建议这次把视频线的核心概念从：

**Video Template / Video Pipeline**

升级成：

**Creative Director（创意导演）+ Scene Production（镜头生产）**

这里有一个重要的架构决定：

> Vibe 知识大赏不是一个内容来源，而是一种创作和表现形式。

比如：

- 今天讲数学：可以用空间几何、数字变形、公式推演。
- 明天讲心理学：可以用人物、选择、空间关系、视觉隐喻。
- 后天讲历史：可以用时间旅行、地图、历史场景、物件演化。
- 讲经济学：可以用货币流动、物理世界、动态模型。
- 讲 AI：可以用抽象计算空间、神经网络、数据流动。

所以不要把 Vibe 知识大赏简单地做成第五条业务线。

应该把**内容业务线与视频创作模式彻底解耦**。

## **Heron 新的视频创作架构**

**Content Intelligence**

选题发现 · 热点 · 数据 · 知识 · 研究 · 证据

**Creative Director**

决定讲什么、如何吸引观众、如何讲述、如何表现

**Editorial Director**

观点 · 钩子 · 叙事 · 体验弧

**Music Director**

音乐 · 拍点 · 能量 · 音效

**Visual Director**

视觉世界 · 隐喻 · 材质 · 运镜

**Storyboard Director**

镜头 · 动作 · 时间轴 · 转场

**Scene Production**

视觉组件组合 · Agent 编码 · HTML / SVG / Canvas · GSAP

HyperFrames · 确定性逐帧渲染

**Creative QA**

逐帧审片 · 动态审片 · 节拍审片 · 事实审查 · 视觉返工

**Final Video**

音乐混音 · 音效 · 封面 · 发布 · 效果反馈

这才是我建议 Heron 最终形成的结构。

下面具体说每一层应该怎么改。

## **四、重新设计完整生产流程**

我建议分成九个阶段。

### **Stage 1：Topic Intelligence（选题发现）**

保留现有能力，升级输入

这一层继续使用你现有的：

- 热榜候选池
- 数据机会引擎
- Knowledge 候选
- Research 研究结果
- EditorialDecisionService
- EditorialLineEditor

但评分标准要针对 Vibe 知识短片重新调整。

不能只问：

这个新闻热不热门？

而是问：

**这个知识点有没有值得观众看完的理由？**

建议建立六个选题维度：

| 维度   | 核心判断           |
| ---- | -------------- |
| 反常识  | 是否存在认知反差       |
| 解释价值 | 是否能让观众真正理解一个知识 |
| 视觉潜力 | 能否转化成直观的画面     |
| 故事张力 | 有没有悬念、冲突、揭示    |
| 证据质量 | 能否查证，有没有可靠来源   |
| 传播潜力 | 是否容易引起好奇、讨论、分享 |

这里我特别强调视觉潜力。

一个知识点可能非常有价值，但很难用动画表现。

另一个知识点可能非常适合动画，例如概率、博弈论、时间、宇宙、心理学机制。

Heron 应该优先选择能够产生好视频的选题，而不是只选择热门标题。

### **Stage 2：Knowledge Research（知识研究）**

复用现有研究基础，强化证据链

建议增加一个明确的 `KnowledgeBrief`。

它不是文章摘要，而是这条视频的知识底稿。

需要包括：

- 核心知识是什么？
- 观众通常有什么错误认知？
- 真正的原理是什么？
- 有没有反直觉的结论？
- 有哪些真实案例？
- 有哪些关键数字？
- 哪些说法已经核实？
- 哪些内容存在争议？

尤其需要建立 `EvidenceLedger`。

每一个关键事实都必须能够找到证据来源。

最终让创作 Agent 读取结构化知识，而不是直接拿一篇文章自由发挥。

### **Stage 3：Editorial Director（叙事导演）**

重点重构

这是我认为最值得投入的地方。

不要再让模型简单地产出几个镜头。

应该让它先设计观众的体验。

建议产出：

`CreativeBrief`

```
{
  "coreThesis": "本期真正要让观众理解的知识",
  "audienceHook": "为什么观众要停下来",
  "misconception": "观众原本可能相信什么",
  "revelation": "最终揭示什么",
  "storyArc": "观众从困惑到理解的过程",
  "emotionalArc": [
    "curiosity",
    "surprise",
    "understanding",
    "reflection"
  ],
  "visualMetaphor": "贯穿整条视频的核心意象"
}
```

这里的关键不是 JSON 字段，而是创作逻辑。

比如讲复利。

普通 AI 的做法：

- 第一幕：展示复利定义。
- 第二幕：展示增长曲线。
- 第三幕：展示最终金额。

Vibe 导演的做法：

- 开场：一个硬币落在桌面。
- 随着音乐，硬币开始复制。
- 观众以为只是数量增加。
- 镜头拉远，发现硬币已经形成一座巨大的金属建筑。
- 揭示：真正可怕的不是增长本身，而是增长所作用的时间。
- 最后让建筑发生变化，形成整条视频的视觉结尾。

这才是我要的效果。

**知识不是放进画面里的，知识本身就是画面变化的原因。**

### **Stage 4：Music Director（音乐导演）**

建议新增完整能力

这个阶段需要前移。

目前 Heron 已经有 BGM 选择、节拍分析和音效混音，但缺少完整的音乐导演。

我建议：

[Fix Harsh S Sounds in Cloned Vocals Fast](https://images.openai.com/static-rsc-4/K2hfP4hBOWUSOWdp58skpS8s68GffCcpFmelXg50-bQ8oGNWYZhJtrViNrLmnRv_S9B9XYPjjG4X46XuAqDb3AkronWPS8cjOUnxMJKCiLI-tIM2CzVw08amW2ossdWHIjx5WAbdJZxx7_4qp40gPFqY8CX74jl3CKrzD_QN58A?purpose=inline)

**音乐分析**

BPM、拍点、小节、能量曲线、段落边界、高潮、尾奏。

[Roland - Zenbeats | Music Creation App](https://images.openai.com/static-rsc-4/4DVx998Z42TJ1U1tmN_987BomhqK5Slr7y36FS2gn7W_zOkMVTh9uENPQ1_05K_jlMNtQZVzOSaa5VkbiHlxUl80dzdXm7OpSFXVCzWRtB-D0ZQnnBjthaHPqKj1ys72SyQZSG3mr78HUoGFZ2kogBI17x0R443Uj-xMheSqKTw?purpose=inline)

**音乐时间轴**

把重要揭示、文字出现、动作、转场安排到合适的节拍。

[MAKINGITMIXPROSTUDIO](https://images.openai.com/static-rsc-4/hSYCpf0Y11cxDC8mGqDjEke2T4Rijqzb7NUDZ9e6P3KzQOHo0yO3reFZ7hRlyD6sJC5mVSz4jj2ap0_LWWsZ8QwYG7nc__GlgRjGWO3gkoJUwur4rHspWk1bzOCy_R0cJB-zCz8msY97SZtkOdkhGkhqxqCjn4XqtpnPODSExYQ?purpose=inline)

**音效设计**

视觉动作与 Whoosh、Impact、Click、Riser 等音效关联。

产出一个独立的 `MusicMap`：

```
{
  "bpm": 113,
  "duration": 90,
  "sections": [
    {"type": "intro", "start": 0, "end": 8},
    {"type": "build", "start": 8, "end": 28},
    {"type": "drop", "start": 28, "end": 48},
    {"type": "break", "start": 48, "end": 65},
    {"type": "finale", "start": 65, "end": 90}
  ],
  "beatGrid": [],
  "accentMoments": [],
  "energyCurve": []
}
```

以上只是结构示例，实际时间必须来自音乐分析，不能写死。

这里还要保留两个输出版本的能力：

- 完整试听版：音乐 + 音效。
- 发布适配版：根据音乐授权和平台原声使用方式，决定是否只保留音效轨。

### **Stage 5：Visual Director（视觉导演）**

核心重构

这是决定 Heron 能不能产出漂亮视频的关键。

我建议废弃目前由单一 Profile 决定整个视频视觉方向的思路。

改为：

**Visual Bible + Visual Grammar + Visual Recipes**

三个部分。

**A. Visual Bible：整片视觉世界**

包括：

- 主色与辅助色
- 字体与排版
- 材质
- 光照
- 空间
- 镜头语言
- 运动规律
- 视觉母题

例如同样讲宇宙：

可以是黑金博物馆风格，也可以是蓝紫色的宇宙空间，或者复古科学档案风格。

**B. Visual Grammar：视觉表达语法**

让 Agent 掌握可以组合的表达方式：

- 物体生成
- 物体分裂
- 物体融合
- 空间折叠
- 文字变形
- 数字增长
- 粒子聚合
- 线条生长
- 视角穿越
- 物体碰撞
- 视觉反转
- 场景连续变形

**C. Visual Recipes：视觉配方**

参考你已有的：

- HyperFrames Registry
- Video Shotcraft
- Huashu Art Motion

但不能将它们变成固定模板。

它们是导演可以参考的创作方法。

例如：

讲概率时，可以选择：

`物体生成 + 分裂 + 选择 + 结果揭示`

讲历史时，可以选择：

`地图展开 + 时间轴推进 + 场景重建 + 镜头穿越`

Agent 可以使用现成配方，也可以自由组合，甚至创作新的画面方式。

这正好解决你之前一直担心的模板问题。

我建议保留 creative-knowledge 这个知识库名称，但重新组织它的检索和使用机制，不要再把它当成一个简单的 HTML 参考卡目录。

### **Stage 6：Storyboard Director（分镜导演）**

核心重构

现在的分镜太受原始脚本场景结构限制。

我建议把它改成真正的时间轴分镜。

每个镜头都需要描述：

| 字段               | 意义       |
| ---------------- | -------- |
| shotId           | 镜头 ID    |
| timeRange        | 起止时间     |
| narrativePurpose | 叙事目的     |
| caption          | 屏幕字幕     |
| visualMetaphor   | 画面隐喻     |
| visualAction     | 画面具体发生什么 |
| composition      | 构图方式     |
| motion           | 动画动作     |
| camera           | 镜头运动     |
| transition       | 如何进入下一镜  |
| beatAnchors      | 对应音乐节拍   |
| sfx              | 音效       |
| evidenceRefs     | 关联事实证据   |

特别注意：

**镜头数量不再等于脚本段落数量。**

一段字幕可以拆成三个镜头，一个镜头也可以连续演绎多个知识步骤。

时间轴由音乐、叙事和视觉动作共同决定。

另外，我建议每条视频都先做前 8～17 秒的开头试片，再决定是否继续全片渲染。

这个机制在 `vibe-zhishi` 中已经有非常值得借鉴的实践。

[image](https://www.google.com/s2/favicons?domain=https://gh.poscat.moe\&sz=32)

GitHub+1



### **Stage 7：Scene Production（镜头生产）**

保留现有技术栈，重构编排方式

这里我不建议你换掉 Java、HyperFrames 或者 Vue。

推荐：

| 技术          | 职责                |
| ----------- | ----------------- |
| Java        | 整体编排、状态机、契约、预算、资产 |
| AgentScope  | 需要工具交互的创作 Agent   |
| HTML / CSS  | 画面结构              |
| SVG         | 矢量图形与数据动画         |
| Canvas      | 复杂图形、粒子、连续绘制      |
| GSAP        | 时间轴和动画控制          |
| HyperFrames | 组合、渲染             |
| FFmpeg      | 音视频合成、封装、编码       |
| Vue         | Heron 管理界面        |

我有一个重要建议：

**Vibe 视频尽量采用可确定性寻址的时间驱动画面。**

也就是每个画面都能根据时间准确还原：

\\[ Frame = Render(t) \\]

无论预览第 5 秒、第 20 秒还是第 80 秒，都应该能够直接得到正确画面。

这比依赖浏览器实时播放状态、不断等待动画自然播放，更适合逐帧渲染和 QA。

不需要为了这个引入 React 或 Remotion。可以在现有 HyperFrames 环境中逐步实现。

### **Stage 8：Creative QA（创意审片）**

需要大幅加强

这是我认为 Heron 目前最容易被低估的地方。

建议建立四层审查。

**第一层：事实审查**

机器硬闸

- 数字是否来自冻结数据
- 结论是否有证据
- 字幕是否篡改原意
- 是否存在虚构事实

**第二层：视觉审查**

机器 + VLM

- 字体是否清晰
- 元素是否重叠
- 构图是否有层次
- 视觉隐喻是否成立
- 画面是否具有足够的吸引力

**第三层：动态与音乐审查**

机器 + VLM

- 动画是否连贯
- 是否出现长时间静止
- 是否有突兀跳帧
- 关键动作是否卡点
- 转场是否自然
- 音效与动作是否匹配

**第四层：整片创意审查**

重点使用多模态模型

- 开头是否有吸引力
- 观众是否能理解知识
- 视觉母题是否贯穿
- 是否有高潮和反转
- 是否存在无意义的装饰
- 结尾是否留下记忆点

这里不能只抽中间一帧。

建议至少生成：

- 开头关键帧组。
- 每个镜头的入场、中段、结束帧。
- 每个转场的前后帧。
- 音乐高潮对应的关键帧。
- 全片缩略图联系表。

同时进行运动分析。

Vibe 项目中的逐帧审计、运动审计和开头试片机制，值得直接研究。

[image](https://www.google.com/s2/favicons?domain=https://gh.poscat.moe\&sz=32)

GitHub+1



审查不合格时，只返工有问题的镜头，不必重新创作整条视频。

### **Stage 9：Learning Loop（效果学习）**

复用现有基础，继续完善

最终一定要让 Heron 从自己发布的视频中学习。

记录：

- 3 秒留存
- 平均播放时长
- 完播率
- 点赞率
- 收藏率
- 分享率
- 评论反馈

然后分析：

- 哪种选题更受欢迎？
- 哪种开场更有效？
- 哪种视觉表达更容易被理解？
- 哪种音乐节奏更适合？
- 哪种视频长度更合适？

让 `TrendVideoDecomposer`、`MetricInsightAnalyzer` 等已有能力参与这个学习闭环。

不能只学习视频的播放量，还要学习**为什么这个视频能吸引观众**。

## **五、我建议重构后的 Java 模块结构**

我不会让你再增加大量平铺的 Service。

建议视频创作核心独立出来：

```
heron/
└── service/
    └── impl/
        ├── shared/
        │   ├── research/
        │   ├── media/
        │   ├── publish/
        │   └── support/
        │
        └── creative/
            ├── editorial/
            │   ├── TopicDirector
            │   ├── KnowledgeResearcher
            │   └── CreativeBriefWriter
            │
            ├── directing/
            │   ├── CreativeDirector
            │   ├── NarrativeDirector
            │   ├── VisualDirector
            │   ├── MusicDirector
            │   └── StoryboardDirector
            │
            ├── production/
            │   ├── SceneComposer
            │   ├── SceneAgent
            │   ├── TimelineAssembler
            │   └── VideoRenderer
            │
            ├── quality/
            │   ├── FactReviewer
            │   ├── VisualReviewer
            │   ├── MotionReviewer
            │   └── CreativeReviewer
            │
            └── learning/
                ├── VideoPerformanceAnalyzer
                └── CreativeLearningService
```

这是目标结构，不是要求一次性照着创建所有类。

更重要的是职责边界。

### **关键契约**

我建议统一下面这些核心中间产物：

| 契约             | 负责什么       |
| -------------- | ---------- |
| KnowledgeBrief | 知识与证据      |
| CreativeBrief  | 观点、钩子、观众体验 |
| MusicMap       | 音乐与节拍      |
| VisualBible    | 全片视觉世界     |
| Storyboard     | 镜头与时间轴     |
| SceneManifest  | 镜头资产与实现结果  |
| RenderReport   | 渲染与审片      |
| LearningReport | 发布效果与学习结论  |

每个阶段都落盘、版本化、可追溯。

不要让 Agent 之间通过大量自由文本互相传递任务。

## **六、哪些现有代码应该拆，哪些应该删除？**

我给你一个比较明确的裁决。

| 现有代码                         | 建议                              |
| ---------------------------- | ------------------------------- |
| `TreatmentDirector`          | 拆分职责，保留核心创意规划能力                 |
| `DirectorPipeline`           | 拆成时间轴、分镜和合成职责                   |
| `NewsDirectorStage`          | 拆成真正的导演辅助能力                     |
| `NewsDirectorExecutionStage` | 重构为 Scene Production            |
| `ShotDirectorAgent`          | 保留，升级创作、渲染反馈与返工机制               |
| `ShotRenderTools`            | 保留，增加更精确的素材和配方检索                |
| `ProfileRegistry`            | 重构为 VisualBible/ProfileRegistry |
| `StoryboardContract`         | 逐步废弃旧的脚本场景绑定规则                  |
| `NewsCompositionStage`       | 拆分，清除旧模板变量逻辑                    |
| `NewsDeliveryOrchestrator`   | 保留交付职责，不再承担创意导演职责               |
| `VideoLanePipelines`         | 保留业务线入口，增加创作模式路由                |

还有一点：

你现在的 `TreatmentDirector` 使用 `OpenAiModelClient.chatWithoutUsage()`。需要检查并统一它与其他创作调用的用量记账，不能出现导演规划阶段的调用没有纳入生产预算的情况。

### **AgentScope 要不要用？**

我的建议非常明确：

**继续用 AgentScope，但不要把整个系统改造成多 Agent 自由协作系统。**

| 环节   | 推荐实现                      |
| ---- | ------------------------- |
| 选题判断 | Java + 结构化 LLM            |
| 知识研究 | Java 编排 + 必要的工具 Agent     |
| 叙事规划 | 结构化 LLM                   |
| 音乐分析 | Java / Python / FFmpeg 工具 |
| 视觉规划 | 结构化 LLM                   |
| 分镜规划 | 结构化 LLM                   |
| 镜头编码 | AgentScope ReAct          |
| 镜头返工 | AgentScope + Java QA      |
| 整片审查 | VLM + 确定性检测               |
| 最终交付 | Java                      |

不需要给每个角色都创建一个常驻 Agent。

也不需要现在引入 Skills 动态加载、Memory、Sandbox 等整套能力。

你的 Java 流程控制 + LLM + 少量有工具能力的 Agent，就足够构建这个系统。

## **七、实际施工顺序**

我建议这次不要一边修旧架构一边继续增加功能。

既然还在开发阶段，就按下面顺序做一次有边界的重构。

## **Heron Vibe 重构路线**

1. **Phase 0：冻结现有能力**

   先做

   保留选题、证据、任务状态、素材、音频、发布和预算体系。建立现有视频生产基准样片，记录问题。
2. **Phase 1：重构创意导演**

   新增 CreativeBrief、VisualBible、MusicMap、Storyboard。

   解除脚本场景与镜头的一对一绑定。
3. **Phase 2：重构视觉创作**

   重构 Profile 和 creative-knowledge 的检索。

   让 Agent 真正能够组合视觉元素、设计运动、生成新场景。
4. **Phase 3：重构音乐与时间轴**

   BGM 分析前置，建立统一的节拍、能量、镜头和音效时间轴。
5. **Phase 4：重构镜头生产**

   逐镜生成、确定性时间驱动、开头试片、镜头级返工、整片拼装。
6. **Phase 5：重构审片系统**

   增加动态检测、节拍检测、VLM 审美检查和整片连贯性审查。
7. **Phase 6：真实题材验证**

   至少制作数学、心理学、历史、经济学四种不同题材。

   检验系统是否真的能根据知识内容产生不同的视觉表达，而不是换几个颜色和动画。
8. **Phase 7：效果学习**

   接入发布数据，建立长期的创意优化闭环。

## **八、我认为还有三个重要决策**

这三个问题直接影响后续架构，不应该留到最后。

**1. 默认音频模式**

纯音乐 + 字幕 + 动画（推荐，Vibe 主力模式）

无旁白为主，复杂知识允许旁白

旁白 + 音乐 + 动画

**2. 默认视频画幅**

9:16 竖屏，优先抖音

16:9 横屏，优先 B 站 / YouTube

同一创意，多画幅适配

**3. Agent 创作自主程度**

全自主创作、审片、返工，自动进入发布流程（推荐）

自动创作，先生成开头样片，再自动完成全片

每个重要阶段都需要人工确认

**4. 视觉风格选择**

完全根据知识内容决定视觉方向（推荐）

统一黑金 Vibe 视觉识别

建立 3～5 套品牌视觉方向，Agent 自主选择

确认这套重构方向

## **九、最终判断**

我想特别强调一件事：

**Heron 不应该追求拥有最多的 Agent、最多的模板、最多的动画组件。**

它真正应该追求的是：

1. 能找到值得讲的知识。
2. 能把知识转化成有趣的观点。
3. 能想到人类创作者不一定能第一时间想到的视觉隐喻。
4. 能把视觉隐喻变成漂亮、连贯、有节奏的动画。
5. 能自己发现画面不够好，并且真正修改它。
6. 能从观众的反馈中持续提高创作水平。

你目前的代码已经解决了不少工程问题，但还没有真正解决**如何让机器具备视频创作能力**这个核心问题。

我更倾向于现在就把 Creative Director 作为视频线的核心重新设计，而不是继续在 `NewsProductionPipeline` 上堆功能。

另外，必须有真实成片作为验收标准。架构再漂亮，如果最终视频只是普通的动画 PPT，就不算成功。

我的目标建议是：先让 Heron 独立完成一条 60～90 秒的知识视频，从选题、查证、音乐、创意到成片全部自动完成；并且至少在四种完全不同的知识题材上，证明它有能力做出不同的、真正有吸引力的视觉表达。

**这比再增加十个 Agent 更有价值。**


# **Heron Vibe：正式重构架构方案**



V1 架构决策已确定

面向自动化生产



这四个决定已经足够确定 Heron 视频线的核心方向。我建议将这次重构正式定义为：

**Heron Creative Engine —— 面向 Vibe 知识视频的自主创作引擎。**

它不是一个模板视频生成器，也不是一个多 Agent 聊天系统，而是一个由 Java 控制生产流程、由 AI 负责创意决策、由确定性渲染引擎负责画面实现、由多模态质量系统负责审片的创作系统。

## **1. 正式冻结四项产品决策**

**音频模式**

已确定

# **No Voice First**

默认纯音乐、字幕、动画、音效。旁白不是默认生产步骤，只有确实有必要时才由导演申请例外，并说明原因。

**画幅**

已确定

# **9:16 Vertical**

默认以抖音竖屏为目标，设计时就考虑手机屏幕、字幕安全区、视觉中心和信息密度，而不是先生成横屏再裁剪。

**自主程度**

已确定

# **Autonomous Creation**

自主选题、研究、构思、音乐设计、分镜、镜头生产、审片、返工、成片。没有必要的人工逐阶段确认。

**视觉风格**

已确定

# **Adaptive Visual Direction**

不固定黑金，不固定杂志风，不固定科技风。由知识内容、叙事和音乐共同决定视觉方向。

这里有一个特别重要的补充：

**Adaptive 不等于每个镜头随便换风格。**

整条视频必须有统一的 Visual Bible。允许镜头变化，但不允许视觉身份混乱。

另外，自主创作不等于取消工程质量闸门。事实、版权、技术完整性、音频安全和发布权限仍然必须遵守既定规则。自主性体现在不需要人类逐步指挥，而不是允许 Agent 绕过系统约束。

# **2. 最终目标架构**

我建议正式采用六个核心子系统：

1. Content Intelligence：内容智能。
2. Creative Direction：创意导演。
3. Creative Knowledge：视觉创作知识库。
4. Scene Production：镜头生产。
5. Creative QA：自动审片。
6. Creative Learning：效果学习。

整体结构：

## **Heron Creative Engine**

**01 · Content Intelligence**

热点发现 / 数据发现 / 知识研究 / 事实核验

输出：KnowledgeBrief + EvidenceLedger

**02 · Creative Direction**

**Narrative Director**

观点、钩子、叙事

**Visual Director**

视觉世界、隐喻、技法

**Music Director**

音乐、节拍、能量

**Storyboard Director**

镜头、动作、转场

输出：CreativeBrief + VisualBible + MusicMap + Storyboard

**03 · Creative Knowledge**

Visual Grammar / Motion Recipes / Scene Components / Reference Library

为导演和镜头 Agent 提供可组合的创作能力

**04 · Scene Production**

Scene Agent → HTML/SVG/Canvas → Timeline → HyperFrames → FFmpeg

输出：SceneManifest + Preview + Final Render

**05 · Creative QA**

Fact QA / Visual QA / Motion QA / Audio QA / Narrative QA

不合格自动返工，达到阈值才允许交付

**06 · Creative Learning**

发布数据 → 创意表现分析 → 选题和视觉策略优化

需要特别说明：Creative Knowledge 是横向共享能力，不应该被理解成一个必须串行执行的生产阶段。导演和 Scene Agent 都可以在创作过程中检索它。

## **2.1 Java 模块最终结构**

建议在现有 `ruoyi-heron` 模块内先完成重构，不要急着拆成独立微服务。

```
heron/
├── creative/
│   ├── intelligence/
│   │   ├── TopicDiscovery
│   │   ├── KnowledgeResearcher
│   │   ├── EvidenceVerifier
│   │   └── KnowledgeBriefBuilder
│   │
│   ├── direction/
│   │   ├── CreativeDirector
│   │   ├── NarrativeDirector
│   │   ├── VisualDirector
│   │   ├── MusicDirector
│   │   └── StoryboardDirector
│   │
│   ├── knowledge/
│   │   ├── VisualKnowledgeRepository
│   │   ├── RecipeRepository
│   │   ├── ComponentRepository
│   │   └── ReferenceRepository
│   │
│   ├── production/
│   │   ├── ScenePlanner
│   │   ├── SceneAgent
│   │   ├── SceneCompiler
│   │   ├── TimelineAssembler
│   │   └── VideoRenderer
│   │
│   ├── quality/
│   │   ├── FactQualityGate
│   │   ├── VisualQualityGate
│   │   ├── MotionQualityGate
│   │   ├── AudioQualityGate
│   │   └── CreativeQualityGate
│   │
│   └── learning/
│       ├── PerformanceAnalyzer
│       └── CreativeLearningService
│
├── shared/
│   ├── media/
│   ├── assets/
│   ├── publish/
│   ├── ai/
│   └── infrastructure/
```

这些类名是建议的最终职责，不要求全部新建。现有实现应该先迁移职责，再删除重复代码。

# **3. 核心数据契约：这是重构最重要的部分**

我建议把这次重构的成功标准之一设为：

**每个 Agent 只负责产生自己的契约，不允许下游 Agent 通过猜测上游意图来工作。**

所有核心契约都应该：

- Java 强类型定义。
- JSON 可序列化。
- 带 `schemaVersion`。
- 有唯一 ID。
- 有版本和输入哈希。
- 支持持久化和重放。
- 可以单独测试。
- 不允许下游偷偷修改上游已经冻结的决策。

建议采用 Java Record 或不可变 DTO。

## **3.1 KnowledgeBrief：知识底稿**

由研究阶段生成。

```
public record KnowledgeBrief(
    String id,
    int schemaVersion,
    String topic,
    String coreQuestion,
    String coreThesis,
    List<KnowledgeFact> facts,
    List<KnowledgeMisconception> misconceptions,
    List<KnowledgeExample> examples,
    List<EvidenceReference> evidence,
    List<String> uncertaintyNotes
) {}
```

重点是 `KnowledgeFact`。

```
public record KnowledgeFact(
    String factId,
    String statement,
    String factType,
    List<String> evidenceIds,
    String confidence,
    boolean visualizable
) {}
```

每个事实有独立 ID，镜头可以引用它。

这样视觉创作不能凭空编造数字，也能追踪一条字幕究竟来自哪里。

## **3.2 CreativeBrief：创意方案**

由 CreativeDirector 产生。

```
public record CreativeBrief(
    String id,
    int schemaVersion,
    String audience,
    String coreThesis,
    String hook,
    String misconception,
    String revelation,
    String narrativeStrategy,
    List<StoryBeat> storyBeats,
    String visualMetaphor,
    String endingIdea,
    int targetDurationSeconds,
    String audioMode
) {}
```

`StoryBeat`：

```
public record StoryBeat(
    String id,
    String purpose,
    String audienceEmotion,
    String knowledgeReveal,
    String transitionIntent
) {}
```

这里不应该提前规定镜头数量。

例如一条 80 秒视频，可以有 12 个镜头，也可以有 25 个镜头。由内容和节奏决定。

## **3.3 VisualBible：视觉圣经**

这是整个视频的视觉统一依据。

```
public record VisualBible(
    String id,
    int schemaVersion,
    String artDirection,
    List<String> visualMotifs,
    ColorPalette palette,
    TypographySystem typography,
    MaterialSystem materials,
    LightingSystem lighting,
    CameraLanguage camera,
    MotionLanguage motion,
    LayoutSystem layout,
    String continuityRules
) {}
```

我建议特别增加：

`visualMotifs`

例如：

- 一个不断复制的金属球。
- 一条贯穿所有场景的红色光线。
- 一个不断扩张的空间。
- 一个持续变形的数字。

它们应该在整条视频中不断演化。

这就是视觉连续性，而不是每个镜头各自漂亮。

另外，`VisualBible` 不只是配色和字体，还要决定场景的世界观。

## **3.4 MusicMap：音乐时间轴**

```
public record MusicMap(
    String id,
    int schemaVersion,
    String musicAssetId,
    double bpm,
    int durationMs,
    List<MusicSection> sections,
    List<BeatAnchor> beatAnchors,
    List<EnergyPoint> energyCurve,
    List<SoundCuePlan> soundCues
) {}
```

其中：

```
public record BeatAnchor(
    int timeMs,
    String beatType,
    double strength,
    String suggestedAction
) {}
```

注意：`MusicMap` 中的时间全部使用毫秒整数，不要混用秒、帧和浮点数。

音乐分析应该保留实际音频特征，而不是让模型自己猜 BPM。

同时，音乐素材必须记录来源、授权信息和使用范围。

## **3.5 Storyboard：最重要的生产契约**

这是本次重构最值得花时间设计的契约。

```
public record Storyboard(
    String id,
    int schemaVersion,
    String creativeBriefId,
    String visualBibleId,
    String musicMapId,
    VideoSpec videoSpec,
    List<ShotPlan> shots
) {}
```

`ShotPlan`：

```
public record ShotPlan(
    String shotId,
    int startMs,
    int endMs,
    String narrativePurpose,
    List<String> evidenceRefs,
    List<String> storyBeatRefs,
    String caption,
    VisualComposition composition,
    List<VisualAction> actions,
    CameraMove cameraMove,
    String transitionOut,
    List<String> beatAnchorRefs,
    List<SoundCuePlan> soundCues,
    List<String> recipeRefs,
    List<String> assetRefs
) {}
```

这里有几个重要的架构决定：

**第一，Storyboard 是时间轴，不是文章分段。**

**第二，一个镜头可以包含多个视觉动作。**

**第三，镜头可以引用多个 Recipe 和 Component。**

**第四，镜头时间不要求机械地与音乐节拍重合，但重要视觉动作应当具有明确的节奏意图。**

**第五，字幕必须考虑竖屏安全区。**

视频规格：

```
public record VideoSpec(
    int width,
    int height,
    int fps,
    String aspectRatio,
    String audioMode,
    String subtitlePolicy
) {}
```

V1 固定：

```
width: 1080
height: 1920
fps: 30
aspectRatio: 9:16
audioMode: NO_VOICE
```

内部可以保留更高分辨率预览或中间素材，但发布规格统一。

## **3.6 SceneManifest：镜头生产结果**

分镜和真正生成的镜头必须分开。

```
public record SceneManifest(
    String shotId,
    String implementationType,
    String sourcePath,
    String compositionId,
    List<String> componentIds,
    List<String> assetIds,
    String codeHash,
    int durationMs,
    String renderStatus
) {}
```

`implementationType` 可以是：

- HTML_CSS
- SVG
- CANVAS
- WEBGL

由 Scene Agent 自主选择。

但需要受到能力约束。例如普通文字动画不需要为了炫技使用 WebGL。

**我建议不要让 Agent 直接生成整条视频的 HTML。**

应该让它按镜头生成独立可执行的场景，再由 Java 统一编排和组合。

## **3.7 QualityReport：质量报告**

```
public record QualityReport(
    String id,
    String targetId,
    String targetType,
    String qualityType,
    String verdict,
    double score,
    List<QualityFinding> findings,
    List<String> repairTargets
) {}
```

每个 Finding：

```
public record QualityFinding(
    String code,
    String severity,
    String description,
    String affectedShotId,
    String evidence
) {}
```

我建议 verdict 统一成：

- PASS
- REPAIR
- REJECT

不能只返回一个综合分数。

例如：

| 问题      | 处理     |
| ------- | ------ |
| 字幕超出安全区 | REPAIR |
| 音频文件缺失  | REJECT |
| 事实没有证据  | REJECT |
| 画面重复    | REPAIR |
| 视觉母题断裂  | REPAIR |
| 严重版权风险  | REJECT |

并且要有最大返工次数，避免 Agent 无限循环。

# **4. 一个关键调整：视觉创作知识库重新设计**

这是我希望你特别重视的部分。

我认为你现在的 `creative-knowledge` 不能简单继续扩充成几百个 HTML 模板。

那样最终还是会走回模板化生产。

建议将知识库分成五层：

## **Creative Knowledge Architecture**

**1. Visual Principles**

构图、对比、视觉层次、节奏、留白、视觉引导、信息设计

**2. Visual Grammar**

生长、分裂、聚合、碰撞、穿越、变形、展开、消失

**3. Motion Recipes**

可组合的动画方法、时序、运动曲线、转场策略

**4. Scene Components**

文字、粒子、图表、物体、光效、材质、空间、地图等可执行组件

**5. Reference Works**

优秀视频、创意案例、参考镜头、拆解报告、视觉研究

这里有一个区别：

| 类型                | 是否固定 | Agent 能否组合 |
| ----------------- | ---- | ---------- |
| Visual Principles | 稳定   | 可以应用       |
| Visual Grammar    | 稳定   | 可以组合       |
| Motion Recipes    | 可迭代  | 可以组合、修改    |
| Scene Components  | 可执行  | 可以自由组合     |
| Reference Works   | 只读参考 | 可以学习和借鉴    |

例如，讲解指数增长：

导演可能选择：

1. 物体生成 Recipe。
2. 数量倍增 Recipe。
3. 镜头拉远 Recipe。
4. 粒子聚合 Component。
5. 金属材质 Component。
6. 文字揭示 Recipe。

最后组合成一个全新的镜头。

它不是调用一个叫 `exponential_growth_template` 的模板。

而是由视觉知识、叙事和镜头设计共同产生的结果。

## **4.1 创作知识库要支持自我扩充**

我建议允许 Agent 在完成一个优秀镜头后，提交新的 Recipe。

但不能直接写入正式知识库。

采用：

```
Agent 创作
   ↓
提取可复用技法
   ↓
生成 Recipe Candidate
   ↓
独立验证
   ↓
性能和渲染测试
   ↓
质量评估
   ↓
进入 Knowledge Library
```

正式知识库中的 Recipe 必须有：

- ID
- 版本
- 适用场景
- 输入参数
- 依赖组件
- 执行方式
- 性能成本
- 示例
- 已知限制
- 测试结果

这样 Heron 才有可能随着创作积累越来越丰富的视觉能力。

# **5. 自主创作的工作流和状态机**

我建议把整个视频生产定义为一个有明确状态的工作流。

不要把它实现成一个大方法，里面串联十几个 AI 请求。

\#chatgpt-mermaid-\_r_13m\_{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:16px;fill:rgb(237, 237, 237);}@keyframes edge-animation-frame{from{stroke-dashoffset:0;}}@keyframes dash{to{stroke-dashoffset:0;}}#chatgpt-mermaid-\_r_13m\_ .edge-animation-slow{stroke-dasharray:9,5!important;stroke-dashoffset:900;animation:dash 50s linear infinite;stroke-linecap:round;}#chatgpt-mermaid-\_r_13m\_ .edge-animation-fast{stroke-dasharray:9,5!important;stroke-dashoffset:900;animation:dash 20s linear infinite;stroke-linecap:round;}#chatgpt-mermaid-\_r_13m\_ .error-icon{fill:rgb(48, 48, 48);}#chatgpt-mermaid-\_r_13m\_ .error-text{fill:rgb(237, 237, 237);stroke:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_13m\_ .edge-thickness-normal{stroke-width:1px;}#chatgpt-mermaid-\_r_13m\_ .edge-thickness-thick{stroke-width:3.5px;}#chatgpt-mermaid-\_r_13m\_ .edge-pattern-solid{stroke-dasharray:0;}#chatgpt-mermaid-\_r_13m\_ .edge-thickness-invisible{stroke-width:0;fill:none;}#chatgpt-mermaid-\_r_13m\_ .edge-pattern-dashed{stroke-dasharray:3;}#chatgpt-mermaid-\_r_13m\_ .edge-pattern-dotted{stroke-dasharray:2;}#chatgpt-mermaid-\_r_13m\_ .marker{fill:rgb(175, 175, 175);stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_13m\_ .marker.cross{stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_13m\_ svg{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:16px;}#chatgpt-mermaid-\_r_13m\_ p{margin:0;}#chatgpt-mermaid-\_r_13m\_ .label{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_13m\_ .cluster-label text{fill:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_13m\_ .cluster-label span{color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_13m\_ .cluster-label span p{background-color:transparent;}#chatgpt-mermaid-\_r_13m\_ .label text,#chatgpt-mermaid-\_r_13m\_ span{fill:rgb(237, 237, 237);color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_13m\_ .node rect,#chatgpt-mermaid-\_r_13m\_ .node circle,#chatgpt-mermaid-\_r_13m\_ .node ellipse,#chatgpt-mermaid-\_r_13m\_ .node polygon,#chatgpt-mermaid-\_r_13m\_ .node path{fill:rgb(9, 23, 44);stroke:rgb(31, 78, 148);stroke-width:1px;}#chatgpt-mermaid-\_r_13m\_ .rough-node .label text,#chatgpt-mermaid-\_r_13m\_ .node .label text,#chatgpt-mermaid-\_r_13m\_ .image-shape .label,#chatgpt-mermaid-\_r_13m\_ .icon-shape .label{text-anchor:middle;}#chatgpt-mermaid-\_r_13m\_ .node .katex path{fill:#000;stroke:#000;stroke-width:1px;}#chatgpt-mermaid-\_r_13m\_ .rough-node .label,#chatgpt-mermaid-\_r_13m\_ .node .label,#chatgpt-mermaid-\_r_13m\_ .image-shape .label,#chatgpt-mermaid-\_r_13m\_ .icon-shape .label{text-align:center;}#chatgpt-mermaid-\_r_13m\_ .node.clickable{cursor:pointer;}#chatgpt-mermaid-\_r_13m\_ .root .anchor path{fill:rgb(175, 175, 175)!important;stroke-width:0;stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_13m\_ .arrowheadPath{fill:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_13m\_ .edgePath .path{stroke:rgb(175, 175, 175);stroke-width:1px;}#chatgpt-mermaid-\_r_13m\_ .flowchart-link{stroke:rgb(175, 175, 175);fill:none;}#chatgpt-mermaid-\_r_13m\_ .edgeLabel{background-color:rgb(0, 0, 0);text-align:center;}#chatgpt-mermaid-\_r_13m\_ .edgeLabel p{background-color:rgb(0, 0, 0);}#chatgpt-mermaid-\_r_13m\_ .edgeLabel rect{opacity:0.5;background-color:rgb(0, 0, 0);fill:rgb(0, 0, 0);}#chatgpt-mermaid-\_r_13m\_ .labelBkg{background-color:rgba(0, 0, 0, 0.5);}#chatgpt-mermaid-\_r_13m\_ .cluster rect{fill:rgb(48, 48, 48);stroke:rgba(255, 255, 255, 0.15);stroke-width:1px;}#chatgpt-mermaid-\_r_13m\_ .cluster text{fill:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_13m\_ .cluster span{color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_13m\_ div.mermaidTooltip{position:absolute;text-align:center;max-width:200px;padding:2px;font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:12px;background:rgb(48, 48, 48);border:1px solid rgba(255, 255, 255, 0.15);border-radius:2px;pointer-events:none;z-index:100;}#chatgpt-mermaid-\_r_13m\_ .flowchartTitleText{text-anchor:middle;font-size:18px;fill:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_13m\_ rect.text{fill:none;stroke-width:0;}#chatgpt-mermaid-\_r_13m\_ .icon-shape,#chatgpt-mermaid-\_r_13m\_ .image-shape{background-color:rgb(0, 0, 0);text-align:center;}#chatgpt-mermaid-\_r_13m\_ .icon-shape p,#chatgpt-mermaid-\_r_13m\_ .image-shape p{background-color:rgb(0, 0, 0);padding:2px;}#chatgpt-mermaid-\_r_13m\_ .icon-shape .label rect,#chatgpt-mermaid-\_r_13m\_ .image-shape .label rect{opacity:0.5;background-color:rgb(0, 0, 0);fill:rgb(0, 0, 0);}#chatgpt-mermaid-\_r_13m\_ .label-icon{display:inline-block;height:1em;overflow:visible;vertical-align:-0.125em;}#chatgpt-mermaid-\_r_13m\_ .node .label-icon path{fill:currentColor;stroke:revert;stroke-width:revert;}#chatgpt-mermaid-\_r_13m\_ .node .neo-node{stroke:rgb(31, 78, 148);}#chatgpt-mermaid-\_r_13m\_ [data-look="neo"].node rect,#chatgpt-mermaid-\_r_13m\_ [data-look="neo"].cluster rect,#chatgpt-mermaid-\_r_13m\_ [data-look="neo"].node polygon{stroke:url(#chatgpt-mermaid-\_r_13m\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_13m\_ [data-look="neo"].swimlane.cluster rect{filter:none;}#chatgpt-mermaid-\_r_13m\_ [data-look="neo"].node path{stroke:url(#chatgpt-mermaid-\_r_13m\_-gradient);stroke-width:1px;}#chatgpt-mermaid-\_r_13m\_ [data-look="neo"].node .outer-path{filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_13m\_ [data-look="neo"].node .neo-line path{stroke:rgb(31, 78, 148);filter:none;}#chatgpt-mermaid-\_r_13m\_ [data-look="neo"].node circle{stroke:url(#chatgpt-mermaid-\_r_13m\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_13m\_ [data-look="neo"].node circle .state-start{fill:#000000;}#chatgpt-mermaid-\_r_13m\_ [data-look="neo"].icon-shape .icon{fill:url(#chatgpt-mermaid-\_r_13m\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_13m\_ [data-look="neo"].icon-shape .icon-neo path{stroke:url(#chatgpt-mermaid-\_r_13m\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_13m\_ .node text{font-size:14px;font-weight:600;letter-spacing:normal;fill:rgb(153, 206, 255);}#chatgpt-mermaid-\_r_13m\_ .edgeLabels text{font-size:13px;font-weight:600;letter-spacing:-0.08px;fill:rgb(153, 206, 255);}#chatgpt-mermaid-\_r_13m\_ .node tspan[font-weight="normal"],#chatgpt-mermaid-\_r_13m\_ .edgeLabels tspan[font-weight="normal"]{font-weight:600;}#chatgpt-mermaid-\_r_13m\_ .edgeLabel .label rect{opacity:1;rx:13px;ry:13px;fill:rgb(0, 14, 26);stroke:rgb(26, 62, 95);stroke-width:1px;}#chatgpt-mermaid-\_r_13m\_ .node rect,#chatgpt-mermaid-\_r_13m\_ .node circle,#chatgpt-mermaid-\_r_13m\_ .node ellipse,#chatgpt-mermaid-\_r_13m\_ .node polygon,#chatgpt-mermaid-\_r_13m\_ .node path{fill:rgb(0, 40, 77);stroke:rgba(255, 255, 255, 0.1);stroke-width:1px;}#chatgpt-mermaid-\_r_13m\_ .node rect{rx:16px;ry:16px;}#chatgpt-mermaid-\_r_13m\_ .mermaid-decision .label-container{fill:rgb(0, 14, 26);stroke:rgb(26, 62, 95);stroke-dasharray:2,2;}#chatgpt-mermaid-\_r_13m\_ .edgePaths .flowchart-link{stroke:rgb(175, 175, 175);stroke-width:1px;stroke-linecap:round;stroke-linejoin:round;}#chatgpt-mermaid-\_r_13m\_ .marker{fill:rgb(175, 175, 175);stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_13m\_ :root{--mermaid-font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";}Topic CandidateKnowledge ResearchEvidence VerificationCreative BriefVisual DirectionMusic Selection & AnalysisStoryboardOpening PreviewOpening QAFull Scene ProductionTimeline AssemblyFull RenderCreative QADelivery PackagePublishPerformance LearningRepairPassRepair ShotsRejectPass

这里需要纠正一个可能出现的问题：

音乐和视觉规划并不是必须完全串行。

实际生产中可以：

- 先产生 CreativeBrief。
- 音乐导演并行分析音乐候选。
- 视觉导演并行研究可用的视觉技法。
- 两者完成后，StoryboardDirector 汇总并生成最终时间轴。

这样既能让音乐参与创作，也不必让音乐选择阻塞所有前期工作。

## **5.1 自动返工策略**

建议建立四级返工：

| 级别 | 返工对象 | 例子         |
| -- | ---- | ---------- |
| L1 | 单个组件 | 字体、位置、颜色   |
| L2 | 单个镜头 | 构图、动画、动作   |
| L3 | 镜头组  | 转场、连续性、节奏  |
| L4 | 整体创意 | 叙事、视觉方向、音乐 |

优先进行最小范围的修复。

例如：

第 7 镜头字幕被遮挡，不应该让 CreativeDirector 重新设计整条视频。

而如果整条视频的视觉隐喻无法解释核心知识，就应该升级到 L4。

每个层级都要限制最大重试次数、Token 预算和渲染预算。

建议 V1：

- 单镜头最多 3 次修复。
- 整片最多 2 次局部 QA 返工轮次。
- L4 创意重构最多 1 次。
- 达到上限后进入 `FAILED_QUALITY`，不允许自动发布。

这些数字是初始工程参数，后续根据真实生产数据调整。

## **5.2 自动发布边界**

我建议区分两个概念：

- `CREATION_COMPLETE`：视频已经制作完成。
- `PUBLISH_ELIGIBLE`：满足事实、质量、版权、账号授权和发布规则。

自动发布只能消费 `PUBLISH_ELIGIBLE`。

这样既实现你的无人值守生产目标，也不会让一个创意 Agent 直接绕过发布系统。

# **6. 技术栈最终裁决**

我不建议为了这次重构换掉你现有的 Java + Vue 技术路线。

真正需要变化的是创作引擎的组织方式。

| 技术              | 最终职责              | 决策        |
| --------------- | ----------------- | --------- |
| Java 21+        | 工作流、契约、调度、状态、业务规则 | 保留        |
| AgentScope Java | 工具型 Agent、镜头创作、返工 | 保留，选择性使用  |
| LLM             | 叙事、创意、视觉、分镜决策     | 核心        |
| VLM             | 视觉、动态、整片审查        | 核心        |
| HTML/CSS        | 主要场景结构            | 保留        |
| SVG             | 矢量图形、精细图形动画       | 强化        |
| Canvas          | 粒子、复杂绘制、数据可视化     | 强化        |
| GSAP            | 时间驱动动画            | 建议引入或统一使用 |
| HyperFrames     | 场景组合、视频时间轴渲染      | 保留        |
| FFmpeg          | 音视频混合、编码、封装       | 保留        |
| Vue             | 创作监控、资产和质量管理      | 保留        |

### **6.1 我建议增加 GSAP，但不要堆动画框架**

[GSAP—Breathing Life into Web Animation. | by Aliraza Qureshi | Medium](https://images.openai.com/static-rsc-4/UO5JzcbBMnsH1qebdyd_QmW0CXUWaRIV1z9ZdXLjtWd7Wl1DVtAq_bx-5w8uIF343A2YCSAIkjCNig39Cif3kYTVAR2AFVO6mG81x_Db41wbefxp-w-8SnBRK1WPP6K9AeAUVyPM8W1oqjMB7K7DrhvYCcYzWzE31d78MQfquhE?purpose=inline)

**GSAP**

[官方网站](https://gsap.com/?utm_source=chatgpt.com) · [GitHub](https://github.com/greensock/GSAP?utm_source=chatgpt.com)

负责精准时间轴、复杂运动、连续变形、缓动和场景动画。

它的意义不只是让动画更漂亮。

而是让 Agent 能够设计更复杂的运动关系。

比如：

- 文字从三维空间中飞入。
- 一个物体不断分裂。
- 多个图形根据数据变化重新组合。
- 镜头沿着路径运动。
- 场景中的多个对象同步运动。

这些能力都适合 Vibe 知识视频。

但不需要再同时引入 Motion、Remotion、Motion Canvas、OpenCut 等多个重复的动画和视频框架。

**我的建议是：HTML/SVG/Canvas + GSAP + HyperFrames + FFmpeg 作为 V1 主路径。**

### **6.2 一个必须解决的渲染问题**

你之前的架构已经有 HyperFrames。

这里我建议将它定位为：

**最终视频的确定性时间轴和渲染容器，而不是创意导演。**

Scene Agent 产出镜头实现，HyperFrames 负责按时间组合，FFmpeg 负责最终编码。

所有镜头必须遵循：

\\[ Frame(t)=Render(Scene,t) \\]

相同代码、相同资产、相同时间，应该得到相同画面。

同时需要锁定：

- 浏览器和渲染环境版本。
- 字体版本。
- 图片和视频素材版本。
- 动画参数。
- 帧率。
- 音频版本。
- 渲染配置。

否则即使代码完全相同，不同机器上的浏览器也可能产生差异。

# **7. AgentScope 的最终使用方式**

这里我建议采取一个比较克制的设计。

不要设计十几个互相聊天的 Agent。

采用：

**Java Workflow Orchestrator + 专职创作 Agent + 确定性工具。**

**Java Workflow Orchestrator**

统一控制任务、输入、输出、状态、预算、重试和权限

LLM

**Narrative / Visual / Music / Storyboard**

AgentScope

**Scene Creator**

AgentScope

**Scene Repairer**

VLM

**Creative Reviewer**

**Deterministic Tools**

Knowledge Search / Asset Search / Music Analysis / Render / Frame Extraction / FFmpeg

Scene Creator 才是我建议重点使用 AgentScope 的地方。

它可以：

1. 接收完整的 ShotPlan。
2. 检索适合的 Recipe。
3. 检索现有组件。
4. 决定采用 SVG、Canvas 或 HTML。
5. 生成场景代码。
6. 调用预览渲染工具。
7. 根据 QA 反馈修改场景。
8. 输出 SceneManifest。

但它不能：

- 修改已冻结的知识事实。
- 擅自改变整片视觉圣经。
- 修改其他镜头的代码。
- 直接发布视频。
- 自己无限增加模型调用预算。

这些都应该由 Java 控制。

# **8. 数据库和持久化设计**

我建议新增一组创意生产相关表，而不是把所有东西塞进现有的视频任务表。

下面是建议的逻辑表结构，实际命名需要与当前 Heron 的实体规范统一。

| 表                            | 用途         |
| ---------------------------- | ---------- |
| `heron_creative_project`     | 一次完整视频创作任务 |
| `heron_knowledge_brief`      | 知识底稿版本     |
| `heron_evidence`             | 事实证据       |
| `heron_creative_brief`       | 创意方案       |
| `heron_visual_bible`         | 视觉圣经       |
| `heron_music_map`            | 音乐分析和时间轴   |
| `heron_storyboard`           | 分镜版本       |
| `heron_scene`                | 镜头生产状态     |
| `heron_scene_asset`          | 镜头素材关联     |
| `heron_quality_report`       | 质量审查报告     |
| `heron_repair_task`          | 自动返工任务     |
| `heron_creative_recipe`      | 创作技法版本和索引  |
| `heron_creative_performance` | 视频效果反馈     |

不建议把每一帧、每一个动画对象都保存到 MySQL。

视频、音频、图片、渲染结果、联系表和镜头代码等大文件继续放 MinIO。

MySQL 保存：

- ID
- 版本
- 状态
- 哈希
- 时间轴
- 引用关系
- 审查结果
- 资产地址

### **8.1 版本管理特别重要**

假设一条视频经历：

```
CreativeBrief v1
    ↓
VisualBible v1
    ↓
Storyboard v1
    ↓
Scene 01 v1
Scene 02 v1
Scene 03 v1
    ↓
QA: Scene 02 REPAIR
    ↓
Scene 02 v2
    ↓
Storyboard v1 + Scene 01 v1 + Scene 02 v2 + Scene 03 v1
    ↓
Final Render v2
```

不需要因为一个镜头修改就重新生成全部镜头。

但是如果 VisualBible v1 被整体修改，受影响的镜头必须重新检查。

建议每个阶段建立依赖哈希：

```
inputHash
outputHash
parentArtifactIds
modelId
promptVersion
toolVersions
createdAt
```

这样才能真正做到断点续跑、复用结果和精准返工。

# **9. 前端 Vue 管理界面也要调整**

你现有的 Heron UI 不应该只是展示任务状态和视频列表。

我建议增加一个真正的 Creative Studio。

[Our Work | AI Development Portfolio & Products | AI Makers](https://images.openai.com/static-rsc-4/BohSVOJ-tZzC3gaa65Vu8ky13quszxVTtvnVQwbrZ3vJiY034q90rlNjaaqSYccKELinhr5TJcS8g9vuASUfE_7y7yIEJ09CWHJhXS6QEZ339rrrKtYjeZHIXt92QV5jgqILBExjmHv-nnZybEtHRG6cmK2cERpGF3e9DfloJvo?purpose=inline)

**Creative Overview**

创意方案、视频任务、阶段状态

[Vadoo AI Dashboard - Streamline Your Video Creation with Vadoo AI](https://images.openai.com/static-rsc-4/NlbADgYDACakOLUvAfkllthngxFQ0JLqvtJRtduq2lzSSBF39RhiBK2VUJ799tWArY_WEtz8ISI3IBO89jsOTeHQaN2gqKPyAAPNU-tp6jSbXqj8jfJXP_lLm-rcL7X6IqxlPykEXjht1dHyFGeNxp9nFSTy-FEnT_b2peH9Id8?purpose=inline)

**Storyboard Studio**

镜头、时间轴、字幕、节拍、转场

[Fable — The collaborative creative studio | Prototypr Toolbox](https://images.openai.com/static-rsc-4/NdB5o4qDkayC-0cZi2lVZRDY__yNyl2V3NT90e7Zv8P3qLQThzlKFy5ZCuylKkbSaET0-m31Na5ogbI-48KeCUJ1GU1WKjsuDVw7AUsm1PsghPoBPbHb0A4IiWhS-2ue8lv_CFtgdu8-kFMkUuWdRwklBjg_Pb67vNF_Un_ONsw?purpose=inline)

**Visual Studio**

视觉圣经、Recipe、镜头预览

[Movie Production Dashboard by Panggih for Callour Studio on Dribbble](https://images.openai.com/static-rsc-4/ooVS6Y9dt5WgYpBAdqkNZMG3jh4mLO037KMhyujeGQqJo79PW0-q9dN9LDEIUDRPUjgFRRUapTEQs9aDqOZ3dmQ1pp5IJnjUJqs1sAN4kmiJj1zpivTpRFeSgBTpJVkeXs0JuBLmOOp4HdrXGQu_VRE3skJEhtofG-JWIIQWwwg?purpose=inline)

**Quality Studio**

问题、审查报告、自动返工

我认为 V1 最重要的四个页面是：

1. **创作任务：** 看每条视频正在进行到哪个阶段。
2. **分镜工作台：** 看完整时间轴和每个镜头的画面。
3. **审片工作台：** 看 QA 发现的问题及修复过程。
4. **视觉知识库：** 管理 Recipe、Component、参考作品。

自主模式不意味着 UI 不重要。

恰恰相反，你作为运营者应该能够快速知道系统为什么选这个题、为什么设计这个镜头、为什么返工，以及最后为什么通过。

# **10. 正式实施计划：分七个阶段重构**

我建议按照下面顺序施工。这里不要求兼容旧的内部视频生产逻辑，因为还在开发阶段；但是现有数据、选题、资产、任务管理等成熟能力要保留。

## **Phase 0：现有代码盘点和基线冻结**

**目标：避免重构过程中丢失已有能力。**

需要完成：

- 记录当前 dev 分支 commit。
- 梳理所有视频生产入口。
- 梳理 `NewsProductionPipeline` 调用链。
- 梳理 `TreatmentDirector`、`DirectorPipeline` 和各 Stage。
- 梳理 AgentScope 工具和 Agent。
- 梳理 Profile、Registry、Recipe。
- 梳理 HyperFrames 和 FFmpeg 调用。
- 梳理已有数据库表和 MinIO 资产。
- 建立现有视频生产基准样片。

交付物：

`docs/architecture/creative-engine-baseline.md`

验收：每个准备删除、替换、保留的类都有明确去向。

## **Phase 1：建立 Creative Engine 核心契约**

最高优先级

先实现：

1. KnowledgeBrief
2. CreativeBrief
3. VisualBible
4. MusicMap
5. Storyboard
6. SceneManifest
7. QualityReport

同时建立：

- JSON Schema。
- Java DTO。
- 契约校验。
- 版本控制。
- 输入输出哈希。
- 依赖关系。
- 持久化服务。

这一阶段暂时不大规模改动镜头 Agent。

验收：

同一份 KnowledgeBrief 能够稳定生成合法的 CreativeBrief、VisualBible、MusicMap 和 Storyboard，所有引用关系都能校验。

## **Phase 2：建立真正的 Creative Director**

重构：

- TreatmentDirector
- DirectorPipeline
- NewsDirectorStage
- NewsDirectorExecutionStage

增加：

- NarrativeDirector
- VisualDirector
- MusicDirector
- StoryboardDirector

核心任务：

让 Agent 从知识底稿出发，独立完成一份完整创意方案。

不要让原来的脚本分段规则继续控制镜头数量。

验收：

同一个知识题材，使用不同创意方向，能够生成明显不同的视觉设计和叙事方案。

## **Phase 3：重建 Creative Knowledge**

这是视觉能力建设阶段。

完成：

- Visual Principles。
- Visual Grammar。
- Motion Recipes。
- Scene Components。
- Reference Works。

将现有 HyperFrames Registry、Video Shotcraft、Huashu Art Motion 等参考资产重新归类。

增加 Recipe 检索、参数校验、版本管理、测试和示例预览。

验收：

Scene Agent 能够根据 ShotPlan 自主选择并组合多种视觉技法，而不是只能从固定模板中选择。

## **Phase 4：重构 Scene Production**

重构：

- ShotDirectorAgent
- ShotRenderTools
- NewsCompositionStage
- NewsRenderStage

建立：

- ScenePlanner
- SceneAgent
- SceneCompiler
- TimelineAssembler
- VideoRenderer

完成：

- 逐镜独立生成。
- 确定性时间驱动。
- 镜头预览。
- 镜头级返工。
- 统一时间轴。
- 9:16 输出。
- 音乐和音效同步。
- 资产复用。

验收：

不依赖人工修改 HTML，可以自动生产完整的竖屏视频。

## **Phase 5：建立完整 Creative QA**

增加：

- FactQualityGate
- VisualQualityGate
- MotionQualityGate
- AudioQualityGate
- CreativeQualityGate

实现：

- 关键帧提取。
- 镜头联系表。
- 视频运动分析。
- 音频节拍检查。
- VLM 审片。
- 问题定位。
- 局部返工。
- 质量门禁。

验收：

系统可以自动发现问题、定位到镜头、执行修复，并在达到质量要求后输出最终成片。

## **Phase 6：接入自动化生产和学习**

最后将新 Creative Engine 接入现有：

- 选题调度。
- 生产任务。
- 资产管理。
- 视频发布。
- 发布状态。
- 效果分析。

确保不破坏之前的任务状态和发布权限约束。

验收：

从选题到合格成片不需要人工逐阶段干预，达到发布条件后可以进入原有自动发布流程。

# **11. V1 必须达到的成片验收标准**

这是我认为比代码架构更重要的事情。

不要以「Agent 能运行」「视频能导出」「测试全部通过」作为 Vibe 项目完成的标准。

建议建立专门的 Golden Video Benchmark。

## **Vibe 视频验收标准 V1**

以下为建议的内部工程目标，不代表已经具备这些能力。

| **验收项目** | **目标**             |
| -------- | ------------------ |
| 视频规格     | 1080 × 1920，30 FPS |
| 视频长度     | 60～90 秒，按题材调整      |
| 旁白       | 默认无旁白              |
| 事实准确性    | 关键事实全部有证据来源        |
| 画面完整性    | 无严重遮挡、溢出、黑帧和渲染错误   |
| 音乐同步     | 关键视觉动作有明确节奏设计      |
| 视觉一致性    | 全片视觉身份统一           |
| 创意多样性    | 不同知识题材有不同视觉表达      |
| 自动化      | 无人逐阶段干预完成生产        |

## **11.1 必须用四个题材做测试**

[Gold Balloon floating in the air](https://images.openai.com/static-rsc-4/GYYwDfE7ab5gy_D1Q5GEhPr7PhWAlH0CpxGmVaFGhyLk7dn1CvSUvhZ8fbNmZKIRHr88TJmjQGOnPrK8N3PunG-dGVB-WiLHBzknOP6pogaS2ZWrQfzg4oms3vi8cvIWCxE4L-Yo8EcKKT9Q8lI7NfK2WdsnzKBLgL4CBrF4BrDiTznoENFokJ90-s3B318P?purpose=inline)

**测试 A：数学 / 指数增长**

验证数字、物体、空间变化、粒子和数学视觉表达。

[Crossroads of Destiny  – NeuraPrints](https://images.openai.com/static-rsc-4/ZCRyiaEUM3iWrlVpp15ocu3HyFYpaW4b1uxEwnDpBVx9XwajTEDDDLGGKsbjIFXLNm2LGTSpCkcr0Wn_XeLitidUlxYlwKedf6xTw3Jp1Tz1EJM9QJiNnAtuopYfGRjNxyGw_MuDPd-oLNLjBK684yyH3zZ4Pfv9RIBmyHK2IzI?purpose=inline)

**测试 B：心理学 / 人类决策**

验证抽象概念、视觉隐喻、情绪和叙事。

[Photorealistic Urban Mixed-Use Building Texture Map 2048x2048](https://images.openai.com/static-rsc-4/SsLTpUqNEa5r-m2oOMoSj6o8ZmuhXlm065ktZRgHpDJQEM5gyo1RdQbu2PAXZzB0WtiIJidoa2nt_atCQGlurCqXame6Ka3AwzAehJI3Cl_gOQwO9h9NiJo8-VDWGirPuaD14IYL9Df4GfpO24Eri9nxourti_6Yp_qNEMxMOK0?purpose=inline)

**测试 C：历史 / 文明演变**

验证地图、时间轴、历史场景、视觉连续性。

[چنسی — پلتفرم بازی آنلاین](https://images.openai.com/static-rsc-4/UAcKcYNy667eDX7z2cuXqLpV18A23KBN81MPZ6LkGEeA0CW1Sz74wrfG8foJLdNfRF-qRZ8wRfRCuoUjJITzpFX5OZLZtQw2R2paxT-zZV8k6Bq7X14YjUMPlo1IrTDCmDpfQtIIESOCrC8cY10P9WK41C5rZ8GvvAXKQ1TD0G4?purpose=inline)

**测试 D：经济学 / 货币流动**

验证数据、金融关系、动态模型和复杂信息可视化。

四条视频必须明显不同。

不能出现：

- 四条视频都是黑底金字。
- 四条视频都是粒子飞入。
- 四条视频都是图表增长。
- 只是换了颜色、标题和数据。

这才是 Adaptive Visual Direction 是否真正成立的测试。

## **11.2 建立内部创意评分**

建议满分 100：

| 评分维度    | 权重 |
| ------- | -- |
| 开场吸引力   | 15 |
| 知识表达能力  | 15 |
| 创意与视觉隐喻 | 20 |
| 画面美感    | 15 |
| 动画和镜头运动 | 10 |
| 音乐与节奏   | 10 |
| 叙事连贯性   | 10 |
| 结尾记忆点   | 5  |

建议 V1 内部通过线为 80 分，同时设置单项最低分。

但是这里有一个技术原则：

**VLM 打分不能直接等同于真实审美。**

需要通过人工对照样片建立评测集，定期检查 VLM 是否高估自己的作品。后续还要引入真实播放、留存、完播和收藏数据，验证评分是否具有预测能力。

# **12. 我建议现在就冻结的最终技术决策**

为了避免接下来又反复讨论架构，我把决策汇总一下。

| 事项       | 最终决策                                                     |
| -------- | -------------------------------------------------------- |
| 产品定位     | Vibe 知识视频自主创作引擎                                          |
| 默认音频     | 无旁白，音乐 + 字幕 + 音效                                         |
| 默认画幅     | 9:16                                                     |
| 默认分辨率    | 1080 × 1920                                              |
| 视觉策略     | Adaptive                                                 |
| 整片视觉统一   | VisualBible                                              |
| 创意核心     | CreativeDirector                                         |
| 叙事核心     | NarrativeDirector                                        |
| 音乐核心     | MusicDirector                                            |
| 镜头核心     | StoryboardDirector                                       |
| 创作 Agent | AgentScope 选择性使用                                         |
| 视觉知识库    | Principles + Grammar + Recipes + Components + References |
| 场景实现     | HTML / SVG / Canvas                                      |
| 动画       | GSAP                                                     |
| 合成       | HyperFrames                                              |
| 编码       | FFmpeg                                                   |
| 审片       | 规则检测 + VLM                                               |
| 返工       | 镜头级优先，整片级兜底                                              |
| 自动化      | Java 工作流编排                                               |
| 持久化      | MySQL + MinIO                                            |
| UI       | Vue Creative Studio                                      |
| 生产方式     | 全自动创作、审片和合格后交付                                           |

# **13. 给你一个额外的重要建议：不要把创作能力和模型能力混为一谈**

Heron 的上限不只是取决于使用什么模型。

实际上，一个很强的模型如果只收到：

「帮我生成一个漂亮的知识视频。」

它也很难稳定输出优秀作品。

我更希望 Heron 的创作系统具备三个能力：

**第一，懂得怎么创作。**

有视觉知识、动画技法、叙事规律、镜头语言、音乐节奏。

**第二，知道怎么实现。**

知道 SVG、Canvas、CSS、GSAP、HyperFrames 各自适合什么，不会为了实现一个简单的粒子效果就生成一整套复杂三维引擎。

**第三，知道作品好不好。**

能够观察自己的成片，发现问题，比较不同方案，修改并重新验证。

这三个能力，比增加更多 Agent 更重要。

# **14. 下一步：建议按这个顺序真正动代码**

我建议把下面这些作为接下来交给 Codex / Claude Code 的正式施工任务。

## **Heron Vibe 重构任务清单**

完成 0 / 10

0%

**01. 代码基线与旧架构审计**

冻结 dev，建立旧代码迁移与删除清单

**02. Creative Engine 契约设计**

确定七大核心契约、JSON Schema 和版本规则

**03. Creative Workflow 重构**

建立 Java 编排、阶段状态和失败恢复

**04. Creative Director 实现**

叙事、视觉、音乐、分镜四个导演

**05. Creative Knowledge 重建**

视觉语法、Recipe、Component、参考作品

**06. Scene Production 重构**

AgentScope 镜头创作、GSAP、HyperFrames

**07. Creative QA 实现**

多模态审片、质量门禁、自动返工

**08. Vue Creative Studio**

创作、分镜、视觉、审片工作台

**09. Golden Video Benchmark**

四种题材自动生产和成片评测

**10. 生产发布和学习闭环**

自动交付、发布、效果分析

**我的最终建议：不要马上从 Scene Agent 开始改，也不要先开发 Vue 页面。**

第一步应该是先完成 Phase 0 和 Phase 1：

1. 对当前最新代码做一次完整的调用链审计。
2. 确定哪些旧类保留、拆分、废弃。
3. 正式确定七个核心契约。
4. 确定新的 Creative Workflow。
5. 然后才开始替换旧的生产流程。

尤其不要让 Codex 一上来就创建几十个类、改几十张表。先把契约和架构边界定下来，再按阶段实施。

**我希望最终的 Heron 是这样的：给它一个知识主题，它不只是生成视频，而是像一个真正的创意团队一样，自己找到表达角度、构思画面、创作音乐节奏、设计镜头、完成动画、审查作品，直到产出一条值得观众停下来观看的 Vibe 知识大赏视频。**

这就是这次重构应该追求的最终产品形态。
