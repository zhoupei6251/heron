# **Heron Vibe 知识大赏：目标架构与开源项目借鉴方案**

我看完了你两个仓库 `dev` 分支的 README、开发约定、2026-12-02 的 Vibe 单线设计、术语对齐文档，以及创意引擎基线和相关架构审计。也检查了你列出的四个项目，以及近期比较热门的代码视频和 Motion 仓库。

我的核心判断是：

**你想要的不是一条 Vibe 视频生产线，而是一个能根据选题自动选择叙事方式、口播模式、视觉风格和镜头表现的 Vibe 创作引擎。**

这里有个很重要的区别：

- 对外，它可以有很多内容栏目和视频形态。
- 对内，它不应该有几十条独立生产流水线。
- 它应该有一套统一的创作流程，导演根据内容选择不同的创作能力，并且可以混合使用。

这也是我认为 Heron 下一阶段最值得进行的架构升级。

## **一、先说当前 Heron 的实际情况**

你在 12 月 2 日的文档中，已经做出了一个正确决策：

**一条 Vibe 产品线，多种证据来源，多种表达方式。**

我赞成保留这个方向，不建议重新讨论四条旧产线是不是应该合并。

当前应该这样理解：

## **Heron 当前已经确定的业务模型**

**Vibe 知识视频**

唯一视频产品线

**新闻证据**

文章、RSS、原文

**数据证据**

数据集、统计、榜单

**趋势证据**

变化、对比、趋势

**知识证据**

知识包、研究、引用

**导演决定如何表达**

口播 / 无口播 / 动画 / 看板 / 角色演绎 / 混合表达

当前代码也已经有不少基础能力：

| 已有能力                        | 当前价值        |
| --------------------------- | ----------- |
| `productionBrief`           | 制片到导演的交接契约  |
| `kind`、`sourceType`         | 证据来源和取证校验   |
| `vibe_video`                | 统一的创意引擎执行队列 |
| `VisualBible` / Profile     | 视觉世界和渲染资产   |
| `TreatmentDirector`         | 创意规划        |
| `ShotPlan` / `SceneSpec`    | 镜头与场景规划     |
| HyperFrames / GSAP / FFmpeg | 视频渲染、动画与封装  |
| 12 秒开场试片                    | 控制整片制作成本    |
| 视觉审片与返工                     | 质量控制        |
| `ProductionArtifactService` | 成片版本、产物和交付  |

所以，**不应该推倒 Java、Vue、HyperFrames，也不应该重新做一套任务系统。**

不过有个现实问题必须指出：

`creative-engine-baseline.md` 记录的 75.1 秒数学样片，完整生产耗时约 248 秒，即 4.1 分钟。但那次审片用了固定裁决替身，不是真实视觉审片。

更值得关注的是 12 月 1 日的五题材测试：三轮、共 15 次真实模型与视觉审片运行，没有一次完成整条视频；第四轮虽然有 15 个镜头通过单镜审片，五条视频仍然没有完成。

这说明当前不只是缺少更多风格，而是**创作能力、场景表达稳定性和整片交付能力还没有真正成熟**。

另外，创意引擎开关目前仍默认关闭，旧执行队列还需要排空。不能把已有结构测试通过等同于已经具备稳定自动生产能力。

## **二、我建议 Heron 改成六个可以自由组合的维度**

这是本次设计中最重要的一点。

你现在容易把这些概念混在一起：

- 口播视频是一条线？
- 无口播视频是一条线？
- 社科是一条线？
- 硬核科普是一条线？
- 水墨风格是一条线？
- 看板动画又是一条线？

这些其实不是同一种概念。

我建议把它们彻底分开。

### **1. 内容证据 Evidence Source**

回答：这条视频凭什么讲？

| 类型        | 例子          |
| --------- | ----------- |
| News      | 新闻原文、事件、人物  |
| Dataset   | 真实数据、统计指标   |
| Trend     | 趋势变化、前后对比   |
| Knowledge | 知识包、科学研究、理论 |
| Manual    | 人工选题与自定义资料  |

这是 Heron 已经有的部分。

### **2. 叙事语法 Story Grammar**

回答：如何把这个知识讲得有意思？

这是我建议重点借鉴 `vibe-knowledge` 的地方。

我建议首批支持以下八种叙事方式：

| 叙事语法               | 怎么讲            | 适合题材     |
| ------------------ | -------------- | -------- |
| Mystery 谜题揭秘       | 先提出反常现象，再揭晓真相  | 科学、历史    |
| Dilemma 两难选择       | 让观众先做选择，再揭示后果  | 社科、心理    |
| Mechanism 原理拆解     | 一个结果背后的机制逐步展开  | 硬核科普、AI  |
| Story Journey 故事旅程 | 跟随人物、事物或文明经历变化 | 历史、人物    |
| Challenge 闯关实验     | 通过一系列实验逐步得到结论  | 数学、科学    |
| Investigation 证据调查 | 证据、反例、数据逐一出现   | 财经、社会现象  |
| Comparison 对比反差    | 两种情况并排比较，揭示区别  | 数据、经济    |
| Scale Journey 尺度穿越 | 从微观到宏观，建立直观认知  | 宇宙、生物、数学 |

注意：叙事语法不是视觉模板。

例如讲“指数增长”，可以选择谜题揭秘，也可以选择实验挑战。

同一个题材不应只能使用同一种故事结构。

### **3. 口播模式 Narration Mode**

回答：观众通过什么方式接收讲解？

[Animation Group - Animation Group](https://images.openai.com/static-rsc-4/dR4sDueceuPW42JvQj-N1LQF48Pj1TZRss_X5r5eYUd3_Jfr2_f6-yt9gx8jAXVUb7mJH2O6ezLr7WVDjfZwzH4ZkkabdK50jkPU3CmdS0Gwl5jBosn7zovVMenP0WOn3-WzzstwATJV9wSbIcy58xRamu6FLG2t51p5p4U0-fs?purpose=inline)

**NONE：无口播**

字幕就是讲解，配合画面演绎、BGM 和音效。

建议作为默认模式

[Ciencia | ANDINA](https://images.openai.com/static-rsc-4/AlciJAFH4mpEP-bFPcheMRW9Otk5K41EQ665-w3k0bidXALUlGY_uE3lDnUhcmHOj7R6Y9cWJRDrvC4Ht4ndrH93SKxJ3s52cmQV95VqjGhEoYzw4JtYrbHmTuWwulJtMp9_Vi7zQUltm1J6TSaJOJEjWP2rkOMDHbQIEVy-T9M?purpose=inline)

**VOICEOVER：旁白口播**

旁白推进内容，字幕与音频同步，镜头跟着讲解节奏变化。

[Stylized Cartoon Female Scientist or Teacher or Doctor Rigged - Superhive (formerly Blender Market)](https://images.openai.com/static-rsc-4/BeZI4L86vs-kr0vOcU6pefV5FvxxeCH87WfHz__iW1qCJpb2c7TDHcDuKw43d-tFDSMoMIbMhJrNHE1Mwa-wn9AdRHWvZmmYWEb6sBGFnJnGFI82mMNVLXzDUvwka3x8YwG6AwlkWWlKfqkAjqTZQoVDRJyOK8__uDT92tHn9yM?purpose=inline)

**HOST：主持人或角色讲解**

人物或虚拟角色参与演绎，后续再考虑真人素材和生成画面。

后续扩展

我尤其建议：不要把口播和无口播做成两套生产流程。

它们应该共用同一份 Storyboard，只是拥有不同的时间轴策略。

例如：

- 无口播：每句字幕有独立的 `startMs`、`endMs`。
- 有口播：先获得音频，再进行逐句或逐词对齐。
- 两种模式都可以使用同一套镜头、视觉世界、动作组件。

你目前默认无旁白的策略是合理的，但应该允许导演根据选题作出有理由的例外。

### **4. 视觉世界 Visual World**

回答：这条视频整体长什么样？

这才是你列出的各种艺术风格应该放的位置。

我建议先建立风格家族，而不是把几十种样式直接堆给模型：

[Some Science on Solar Cells](https://images.openai.com/static-rsc-4/03c0TXmqfamx0SsXt47ZKYhDViiUhPbRxDe7O7_zCVrV6IBSpgyy0gOWuljB06lcJdranjmb0q0PnOOjC_SiOF5WxOO3b8igrVCUGvGNfqzbJHDMjFmojf9SAsyJdD5oLSRMv0aQkl3UBZx_yg8LvqxzriidMUL_lSGCa1tl3ZM?purpose=inline)

**暗场概念风**

数学、宇宙、AI、抽象科学

[Guided journaling for self-awareness and career growth](https://images.openai.com/static-rsc-4/BIJr50ByvxLyQ5R_DZG2DM5YtToY9kACCqbXk3I4eHLr4g5qjIu3XFhITjX3bkPDJzjf5HDu4h2PfoN-4lvq7IZaE19zwFfXiaI96ulWSusO0dmgEIaW975ibkGK03IhS9ZtAUDh4p_rRVma5L6dNyvz6FtDO3aSc6EANt6g5AE?purpose=inline)

**寓言演绎风**

心理、行为、社科

[“中国唱诗班”系列动画《咏梅》，讲述嘉定竹人的故事](https://images.openai.com/static-rsc-4/jFAU3ty8j-d8U7LmVSbyhraPyH5pAnjtdFbDy5VFqUIbeTjlUATA8JkZ-0c1yofqKdjNdDwyQ2WzSiDKunXcrN7QEkUHNTpUIdfAHU9fYHB534w546khD7fkiY8u3iqotOlYbaC2fWe4Vj_1QUIbtqx2f1i4cm1QOrvmprkYeWk?purpose=inline)

**水墨艺术风**

中国历史、文化、哲学

[Ver Who Killed Malcolm X? | Site oficial da Netflix](https://images.openai.com/static-rsc-4/9JqWLak627SIQ_K2pd5oUDcVPgGtMyzw2dnzDgRbiOmMvG-cilPtaP6HKkw28wDh-FOcFZkbNsuLGQXQbGuP6jNPbtKHqskaFo0fv_357XpKliSUxoAxUP-o_JvD9E23jSJfqd4X4buaBLuw12I9VxZOeKqteYOOFbZehmgdH1Q?purpose=inline)

**档案纪录风**

历史、新闻、调查

[Swiss Design 3D Typography — Parallax Motion Study (5) | Images :: Behance](https://images.openai.com/static-rsc-4/tLX9WifJ7fnUlijHiRD2P1Taowt9XIlvFNVVlUZUbbUvA3xDbvz-M7emmWt8hNySJEzayIuT8U5L6ccdfTnTOjGaJAJRWu0hcAT30Pr5LxCDRJjztLlhMvVNAKv3XUvP6EBWZVpJbke6BeVGj0BLIvg08qOwb-JSACGu8vE44MY?purpose=inline)

**编辑设计风**

知识、概念、商业

[Metrology and Measurement Standards: July 2025 Monthly Overview (Part](https://images.openai.com/static-rsc-4/7n2EeRZ6qQtt7IN33ZsVV8TNzR4oM0rrnva5pCkvxr4hHstqzw0cAb43x1dZWMbW-FMD2o4N0Fgx56j3XtPQhSvzBT0kmM20xfQ1tp-JkXUFrJPoZGOV5oIbUi_BDUOmq0ZrvkJ4xpLuHGZmMBzC8Y3K-2H9QHAf8vTHK83m1CU?purpose=inline)

**技术图解风**

工程、机械、科技

这里有个原则：

**一条视频可以混合多种表达手法，但必须保持整体视觉世界的连贯性。**

例如，一个历史故事可以在档案纪录风里展示地图、报纸、旧照片、时间线。这些不是四套不同模板，而是同一个视觉世界里的四种场景。

### **5. 镜头技法 Scene Recipe**

回答：每个镜头具体怎么动？

这才是 Heron 最需要补强的能力。

比如一个“指数增长”的镜头，可以用：

- 一个物体不断复制。
- 数量从 1 变成 2、4、8、16。
- 物体逐渐填满空间。
- 镜头拉远，展示规模。
- 最后映射到真实增长曲线。

这不是选择一个模板，而是组合多个可执行动作。

### **6. 输出规格 Output Profile**

回答：最后交付什么规格？

例如：

- 9:16 抖音竖屏。
- 16:9 横屏知识片。
- 30 秒快速解释。
- 60–90 秒标准知识短片。
- 2–5 分钟深度知识短片。

输出规格不应该与内容类型、叙事形式或视觉风格绑定。

## **三、这四个开源项目应该怎么抄作业？**

我把它们分别放在不同的架构层。不要把它们理解为四套可以直接安装的生产线。

### **1. vibe-knowledge-film：学习真正的知识讲解设计**

[Images de Repliement Des Protéines | Téléchargez des images gratuites sur Unsplash](https://images.openai.com/static-rsc-4/5uiDmuhz-m1jJEt4Ww82eIMggE25WzEavPi3r-qx9_TOxNB_yPt3GQzPBuJpb2Y7AW1INP60axxJX2WOI8twYzqjUk_Ws9QqofI3XxCnI8a1yoxOrF1i61_bBRWBHNmGmxwFIYGg-SjUGPIRkIwcLX3HgxHp-ADEjbTQj6na3V4?purpose=inline)

[**HeyChengC/vibe-knowledge-film**](https://github.com/HeyChengC/vibe-knowledge-film?utm_source=chatgpt.com)

夜曲 / 寓言 · Canvas · Playwright · FFmpeg

它的特点不是有两套好看的风格，而是它非常重视“画面是否真的讲清楚了知识”。

它规定：

- 先找一个普通人能够认出来的形象。
- 句子中的动作必须真正发生在画面中。
- 先展示例子，再给理论结论。
- 一个视觉世界里持续使用相关道具。
- 每镜渲染后截图检查。
- 先做约 30 秒样片，确认视觉方向后再做全片。

特别值得学习的一点是：**画面不能只是配图，而必须承担讲解任务。**&#x20;

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



我建议直接把这些原则变成 Heron 的导演规则和视觉审片规则。

但不能直接把它的两种模式变成两个固定模板。它的主流程明确是无旁白、16:9，这只是其中一种创作能力，而不是所有 Vibe 视频的标准答案。

### **2. huashu-art-motion：学习视觉表现力和艺术画风**

[Moasha Motion Reel 2023 :: Behance](https://images.openai.com/static-rsc-4/SvX31o1krRL2fmXgQw_WnHZll_dnMECtfVDGmCRIUQNC7O-fSkGfm3naWsX6vwBbMogAEMTViXslWkKlHFbsfdO2I9G-90P4_I15cnXeC036ZZm7v-t0LkLl_w4nxFrASnszA9p4wiI6vT-VC9mE86pbouz4S_-b20j-U-NNG2w?purpose=inline)

[**alchaincyf/huashu-art-motion**](https://github.com/alchaincyf/huashu-art-motion?utm_source=chatgpt.com)

36 种风格 · 9 种解说语法 · 可复用片段

我认为这个项目特别值得 Heron 学习。

它把视觉表现、解说语法以及可复用的场景代码组织在不同层次。

它应该启发你建设：

- 风格家族。
- 解说语法。
- 场景技法。
- 视觉组件。
- 可参数化的动作。

它的代码标注 MIT 许可证，可以作为代码参考，但仍然要保留版权声明。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



我不会建议你直接复制 36 套风格，然后要求模型每次从中挑一个。这样容易让模型陷入选择，而不是专注于创作。

### **3. vibe-knowledge：学习口播、故事母版和风格库的分离**

[扣子3.0实测：手机就能远程遥控你电脑里的Agent - 知乎](https://images.openai.com/static-rsc-4/cT_CmhCXucMRQFuYN-cguaE7LRosBFnsUmTXRlhN1YHGhi98Ppuive1mgdzqxj1JgmYY42suMenK5q3pPYI2KJio32Dw1R1x4bMIcwFIMGF8VoVq9X75YVsSEDjYjF70RveBsB0GYKD-OFUHZbWhgMZZQSQViw7RtlXMDa8lf2M?purpose=inline)

[**andyhuo520/vibe-knowledge**](https://github.com/andyhuo520/vibe-knowledge?utm_source=chatgpt.com)

44 套风格 · 8 个风格家族 · 6 种内容母版

这是四个项目里，我认为最值得 Heron 学习产品组织方式的一个。

它把内容母版和视觉风格分开。

六种内容母版包括：

1. 猜谜概念片。
2. 两难选择片。
3. 痛点原理片。
4. 一条主线片。
5. 闯关片。
6. 六面轮转片。

同时，它有 44 套风格、默认旁白、事实出处、配音对齐、字幕和代码绘图组件。它还区分了纯代码基础制作和使用外部生成画面的增强制作。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



我非常认同它的组织方式：

**一个内容母版可以使用多种风格；一个风格可以表达多种内容母版。**

这个关系必须在 Heron 里实现。

不过它的默认 BGM、配音、Renoise 增强服务不能直接成为 Heron 的强制依赖。它的代码虽然是 MIT，示例视频、风格预览、BGM、配音音色等仍有独立的授权说明，必须分别处理。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



### **4. mg-styles-15：学习真正可执行的视觉风格**

[Open Design — l'alternative open source à Claude Design](https://images.openai.com/static-rsc-4/t-kzITNAvuBpN0O9aMUd8HHcIqf4CZD-ocCaMnzUm-lvD1VOWIn-I6GtuEIOZJFTBB7N6jO6V8oTlp8x-03H1FnFqfCRLsSwyXF9U74YIjqLF3ulG3VlIes_TlIXQ-vHoIEr8zUjlq2Gsfxv-pugGagaW0xEn_43s1__LGL4L8E?purpose=inline)

[**Vincentwei1021/mg-styles-15**](https://github.com/Vincentwei1021/mg-styles-15?utm_source=chatgpt.com)

15 种 MG 风格 · 15 支完整代码样片

这个项目值得研究的是它的交付形态。

每种风格不只是提示词，它有：

- 风格说明。
- 完整提示词。
- 对应的代码实现。
- 十秒左右的展示影片。
- 可重用的渲染脚手架。

它还通过时间参数驱动渲染，让同一时间点得到确定性的画面。代码采用 MIT 许可。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



我建议 Heron 学习它的风格包结构，而不是把它的代码原样变成 15 个视频模板。

## **四、还有几个我认为更值得关注的 GitHub 项目**

这次我不只看你提供的四个仓库。以下是 2026 年 12 月 2 日能查到的相关热门项目。

[Generate Videos with AI Agents using Hyperframes by HeyGen | Rohit Pandey posted on the topic | LinkedIn](https://images.openai.com/static-rsc-4/hhnArU1wZURu3uVbMy3X1Hq2269LKCnxH4zoBbmWrU27uEjRto7HomwiJ62tvnx6VMzUCpn8wHVby6c5Lfq6WYm3dr5piRbu6QFDlZAONhmGAwuZqwoFb7T1VYuVnAgq1RWgHgRtEGmPq5WSlbHuKKnld4ZzDXGJt0yTnlAzBtw?purpose=inline)

**1. [HyperFrames](https://github.com/heygen-com/hyperframes?utm_source=chatgpt.com)**

Heron 保留并重点深化

HTML / CSS / JavaScript → 确定性视频渲染

它本身支持由代码驱动视频、可定位时间的动画、智能体编辑和逐帧输出，而且不要求使用 React。Heron 已经使用它，不需要更换渲染底座。

[image](https://www.google.com/s2/favicons?domain=https://ossradar.net\&sz=32)

OSS Radar+1



[Nano Banana Pro 提示词 | AI 提示词画廊](https://images.openai.com/static-rsc-4/h_EZ0cy1Pp0bEy-CaXGujHj0CtHdSOTuXjDLksdzLAJV1kMCxdlZab7oZAoL9y5f6E6qHTDMlFRqPwBmRaLK0d97RMFHVZYBINegK6To5MAvzAQI9f46QRX5KdYtuxrvWfBff4JzBuSubfMLtzGRxxUxFfsbF7Qn46XKUJ42CFo?purpose=inline)

**2. [Lemo-Opuscar](https://github.com/lemomo-ai/lemo-opuscar?utm_source=chatgpt.com)**

99 种电影风格 · 15 个风格类别

很适合借鉴风格分类、风格说明和样片图库。它可以启发 Heron 做一个能够理解视觉特征的风格推荐器，而不是只让模型从名称里选择。

[image](https://www.google.com/s2/favicons?domain=https://ossradar.net\&sz=32)

OSS Radar



[OutcomeAtlas - Map Your Impact from Atlas to Outcomes](https://images.openai.com/static-rsc-4/jHntPiyoifuEpPLLWQSKZKP5n-3s9qcOgEj3AN7lI669dNePOgLpxkKGbK-nT8hii2SjCEvX9Ij8b-7hGfBpeGHN3a3yCnfY4n2sAekiYXj6TBT9E-4HnyZGAePGRGERer5Nyxxbhbi3BOfQxQEOxaqyaKe-wkfE1sgmh08fYv4?purpose=inline)

**3. [OpenMotion](https://github.com/nexu-io/openmotion?utm_source=chatgpt.com)**

值得重点研究

参考视频拆解、镜头重建、可编辑时间线

它引入了 `Motion.md` 这种镜头顺序、时间、转场的描述方式。可以学习它如何从参考视频还原镜头表达，再形成能够编辑的工程。对 Heron 的视觉参考研究有价值，但不需要把整套 Studio 或 MCP 作为新生产引擎。

[image](https://www.google.com/s2/favicons?domain=https://ossradar.net\&sz=32)

OSS Radar



[ai-video · GitHub Topics · GitHub](https://images.openai.com/static-rsc-4/5QzlHX8VbuoT57rFP9hp82fFkrLaN8M89Ya0nnk5wVbC4Qw3HRgh357y2fqK-hiSEoPBD8xrmpgcubn8EM05RAgSllAxRYZTk8NiXm090oNpQfvzxYHfji2E1yBmn_becDpTlxp3a_TtB5ufVU3zzs3MJEJoQGRk1vgHjmmDDus?purpose=inline)

**4. [video-shotcraft](https://github.com/digitalpublisher/video-shotcraft?utm_source=chatgpt.com)**

152 张镜头技法卡 · 209 个动效预览

很值得学习它把镜头技法变成真实组件、参数和动态预览的方式。不过它主要面向产品宣传视频，不能直接把所有技法套到知识科普。当前链接是维护者托管的版本，移植前应核对源代码与授权。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



[Why Explainer Videos Work: The Psychology Behind Persuasion | Wyzowl](https://images.openai.com/static-rsc-4/7IbjIIYCpzSYAk3nITDyzzBYALfMRZJcpJVzmNrT82LsKgQ4umxsOfp6XAWM4B7y4mTs0c5viKumnnRtnG--iw-I6HacmCKfae4mb5L4U7IVTw0z3p312qM3KGt1qoTFEZ-t5aCpm4K_YwONr0sZFLK--sBHbuuGbnzZUnHcSTQ?purpose=inline)

**5. [anything2explainer](https://github.com/Vincentwei1021/anything2explainer?utm_source=chatgpt.com)**

口播对齐、镜头并行构建、场景原语

值得学习旁白与动画逐句对齐、分镜、并行制作和量化 QC。但它使用 Remotion/React，并采用 PolyForm Noncommercial 许可。**不要直接把它的代码引入 Heron 商业使用的生产链。**

[Full article: Enactive sight: the intersection of architectural space and cinematic camerawork in videogame visualisations](https://images.openai.com/static-rsc-4/mjFcM5lE-b3bpg6YzBLJnLlF1uCV8VlBnqV5lGgEt_SCQZQCeVrCgnAl-39Y7lCos3pTSV_6jU1ZS0KrIIqnPXmfWyl9md5n54jAT-InD8GveCnqqxzp5RQlTMEYuAQaKARRRHFTaTnelTM-zGFircjsV18T80X0hfauVK8843Q?purpose=inline)

**6. [onetake](https://github.com/feitangyuan/onetake?utm_source=chatgpt.com)**

一镜到底、连贯视觉叙事

学习镜头之间如何自然衔接，而不是每一镜做成一张独立的 PPT。它同样是 PolyForm Noncommercial 许可，不建议直接复制代码。

\*\*GitHub 热度方面：\*\*截至 12 月 2 日的第三方趋势榜快照，HyperFrames、Lemo-Opuscar、OpenMotion 都处于 Motion / Animation 相关项目增长前列。榜单统计的是近期新增 Star，不等于质量排名，但可以作为跟踪社区方向的参考。

[image](https://www.google.com/s2/favicons?domain=https://ossradar.net\&sz=32)

OSS Radar+1



另外，不应该只因为某个项目 Star 多就直接复制它的整套代码。许可证、示例素材、字体、音乐、提示词和第三方组件都需要单独核对。

## **五、我建议 Heron 的目标架构**

现在把上面这些思路合起来。

我建议 Heron 建立一个统一的：

# **Heron Creative Engine**

**入口层：Topic / Candidate / Manual Topic**

热榜、文章、数据集、知识包、手动选题

**Producer Agent · 制片**

选题价值 → 观众问题 → 研究与证据 → 必须讲清的内容

输出 ProductionBrief

**Evidence Gate · 证据闸**

事实来源、引用、数据口径、知识准确性、证据冻结

输出 FrozenEvidenceBundle

**Creative Director · 创意导演**

**Story Grammar**

故事结构

**Narration Mode**

口播模式

**Visual World**

视觉世界

**Music Map**

音乐节奏

输出 Creative Contract + Storyboard

**Visual Recipe Runtime**

镜头技法库、可执行动画组件、场景原语、视觉素材解析、动作组合

Recipe Resolver

Scene Compiler

**Production Runtime**

开场试片 → 有限并行制作 → HyperFrames → FFmpeg → 音频合成

**Quality & Delivery**

内容审查、画面审查、声音审查、授权、人工确认、发布

**成片 + 版本 + 质量报告 + 发布资格**

### **最重要的两个角色**

**制片 Agent**：判断这期讲什么，为什么值得讲，收集什么证据。

**导演 Agent**：决定怎么讲，怎么演，选什么风格，使用哪些镜头技法。

这两个角色不一定需要做成两个独立微服务或两个独立 AgentScope Agent。可以先作为 Java 工作流内的不同模型调用阶段。

Java 继续负责状态机、任务、预算、冻结快照、恢复、质量闸。模型负责需要创造性判断的地方。

这样不需要为了八种叙事方式再创建八个 Agent。

## **六、核心改造：从固定模板升级成可执行 Recipe**

这部分是我认为 Heron 真正能够拉开质量差距的地方。

你之前有 Profile、Template 和 Creative Knowledge，但要让它们之间的职责更加清晰。

我建议这样组织：

| 对象             | 负责什么            | 是否全片统一 |
| -------------- | --------------- | ------ |
| Story Grammar  | 整体讲述结构          | 是      |
| Visual World   | 整体美术、色彩、字体和视觉规则 | 通常是    |
| Scene Recipe   | 某一镜的视觉表现方法      | 否      |
| Component      | 可执行的动画和场景原语     | 否      |
| Shot Plan      | 镜头的具体组织和时间      | 否      |
| Output Profile | 分辨率、比例、FPS 等    | 是      |

举个例子：

选题：为什么人会相信错误的信息？

导演决定：

- 叙事：Dilemma 两难选择。
- 口播：VOICEOVER。
- 视觉世界：温暖寓言风。
- 输出：9:16。
- 视觉技法：角色演绎、信息遮挡、对比揭示、镜头拉近。
- 音乐：轻悬疑。
- 结尾：回到开头的选择，让观众重新理解结果。

于是，一条片可能长这样：

[브런치](https://images.openai.com/static-rsc-4/-3yj4t1EyAjwmfu_MT57cNZereObm_K9adAFjZzx17phbE5T_BHq1xRfbEVLcTVXroyfRyvueiPLJI-xiYFCj2BJ5nwFNYYymHEVEMQjp-L5XLOdD_5BPEDASN6FteYQf2e4jpGlJTEJPYMaoDW08sZiKsPiqhjE27lUqRhBCBE?purpose=inline)

**镜头 1：先让观众选择**

角色面对两个选择，屏幕出现问题，口播发问。

[Pensamiento crítico: qué es, por qué es vital y cómo desarrollarlo - Universidad ORT Uruguay](https://images.openai.com/static-rsc-4/vf2moGyPvw2ESd1P1sQlt77oXNDcTqpgbTr6gSC47NNiipF-XI9ytU5lZJ_rTbYOBgNQVr1wITwq2_-GQUmWET52056Gez3rVIJK3aS332lusVDKd80ZENt_rjdVV-vyO6xbh91x_VJ0uMfRxONNDy_4aNi29Xp9aMatyhyxmP8?purpose=inline)

**镜头 2：展示错误信息**

一个信息被放大，其他线索被遮挡。

[Finding Balance: Embracing the Chaos of Work-Life Integration | by Tokyo | Beautiful Life 101 | Medium](https://images.openai.com/static-rsc-4/F338thol7CYvYd_Z0vlkxWrCFHTyGHxZjj79gLK0hZylBWERB4QIzWz0u-1VYzSpqhR1m-tV3gFKq67sxIo9AMkrzNEUkqkRTYYSk1dQNOSyKP5HMC8IRB1sAL2WyQAWH6Aib_lgB39isq3TXtSkr51m6lXO1Gcfu1oFDwcEMTw?purpose=inline)

**镜头 3：视觉对比**

两条路径展开，角色得出不同结果。

[Dream of Watching Paint Peel To Reveal Hidden Messages — Meaning](https://images.openai.com/static-rsc-4/PHwuT0GoSqlOyC77EYcnRVyZ9gr5w0vpQnpSLtrydpGiSjcUG_8Av8K6Kft62VLn3Z_udv2FjKbflToDhVuUPmcntO057e6C767020zjCoHx7eqsMfkJhckDBlQBrQP2sheKt-tN-4LCqGAWm1KVPX1lNjZBIbpAe7SSQye3ezE?purpose=inline)

**镜头 4：揭示机制**

原先隐藏的线索重新出现，解释偏见如何产生。

同样的心理学题材，也可以换成无口播的字幕片。

但它不应该重新运行一套完全不同的业务流水线。

### **建议的 Recipe 数据结构**

可以先用版本化 JSON/YAML 元数据，执行代码由独立的 JS 模块承载。

```
{
  "recipeId": "object-morph",
  "version": 1,
  "category": "transformation",
  "supportedWorlds": ["nocturne", "parable"],
  "inputSchema": {
    "from": "entity",
    "to": "entity",
    "durationMs": "number"
  },
  "runtime": "hyperframes",
  "deterministic": true,
  "qualityChecks": [
    "subject_visibility",
    "motion_continuity",
    "contrast"
  ]
}
```

每个正式 Recipe 应有五项：

1. Metadata：适用题材、风格、输入参数、能力要求。
2. Executable Component：真正可执行的动画代码。
3. Preview：可预览的效果。
4. Tests：时间、尺寸、遮挡、运动范围和渲染检查。
5. Quality Notes：什么情况好用，什么情况容易失败。

镜头动作通过归一化进度或时间参数确定行为：

\\[ Frame(t)=Render(SceneSpec,t) \\]

这样同一个镜头可以稳定重渲，不用每次让 Agent 重新手写一整份 HTML。

### **首批不要做几百个**

我建议先做 15 个最值得反复利用的动作：

| 优先级 | 可执行组件                   |
| --- | ----------------------- |
| P0  | Kinetic Typography：动态文字 |
| P0  | Number Counter：数字滚动     |
| P0  | Chart Growth：图表生长       |
| P0  | Object Morph：物体变形       |
| P0  | Multiply：物体复制与增长        |
| P0  | Particle Flow：粒子流动      |
| P0  | Camera Push/Pull：推进与拉远  |
| P0  | Match Transition：匹配转场   |
| P1  | Paper Cutout：纸张拼贴       |
| P1  | Hand Draw：手绘过程          |
| P1  | Blueprint Reveal：蓝图揭示   |
| P1  | Evidence Wall：档案证据墙     |
| P1  | Character Acting：角色演绎   |
| P1  | Timeline Morph：时间线演化    |
| P1  | Map Journey：地图穿越        |

这里可以从 huashu-art-motion、mg-styles-15、video-shotcraft 学，但应在 HyperFrames/GSAP 的现有运行时中独立实现，不要把 Remotion 强行引进来。

## **七、Heron 具体怎么落地？不要一上来就大改**

我建议分五个阶段。

1. **Phase 0：固定真实成片基准**

   先把数学、心理、历史、经济、AI 五个题材做成 Golden Video Benchmark。

   每条必须有真实 MP4、分镜、镜头源码、真实视觉审片报告、耗时和失败定位。

   同时记录：
    - 单镜通过率。
    - 整片完成率。
    - 每镜重试次数。
    - 模型与渲染耗时。
    - 成片质量和风格一致性。

   **出口：真实完整成片稳定通过，而不是只有单测通过。**
2. **Phase 1：完善已有 Creative Engine**

   重点修复当前真实验收暴露出来的问题：
    - SceneSpec 缺失、结构化输出不完整。
    - 视觉世界无法跨镜保持一致。
    - 画面主体过小、动作幅度不足。
    - 审片采样范围和镜头时间轴必须准确。
    - 镜头的转场、节拍与动作需要真正编译执行。
    - 无口播时间轴必须独立校验，不能靠语音时长估算冒充。

   这阶段不做新风格大批量接入。
3. **Phase 2：建立多维创作契约**

   在现有 `productionBrief` 和 `creative` 产物基础上，补齐：
    - `storyGrammarId`
    - `narrationMode`
    - `visualWorldId`
    - `outputProfileId`
    - `audioProfile`
    - `recipeRefs`
    - 镜头级 `evidenceRefs`

   先用版本化 JSON 扩展现有产物，暂时不新增一大堆数据库表。

   **出口：同一个选题可以生成不同讲法和不同口播模式。**
4. **Phase 3：Recipe 与风格运行库**

   首批先做 6–8 个视觉世界、8 种叙事语法、15 个执行组件。

   每种风格有可运行样片、元数据和适用范围。

   导演根据内容推荐 3 个合适方案，自动模式则可以自行选择并记录原因。

   **出口：不是只会改变画面颜色，而是实际能做出不同视觉表现。**
5. **Phase 4：生产提速与动态编排**
    - 先确定 2–3 个核心视觉镜头。
    - 锁定整体视觉世界与执行配方。
    - 其他镜头使用已验证组件和有限度 Agent 创作。
    - 视觉审片按镜头组进行，但保留整片审片。
    - 只返工有问题的镜头。
    - Agent 并发与 Chromium 渲染并发分开调度。
    - 复用未变化的镜头和渲染产物。

   **出口：画质提高的同时，减少无效模型调用和整片重复渲染。**

## **八、旧的固定产线到底怎么处理？**

我建议你继续执行 12 月 2 日已经定下来的业务迁移原则。

| 现有部分                        | 最终处置                                |
| --------------------------- | ----------------------------------- |
| `news_explainer`            | 降级为新闻证据来源                           |
| `data_board`                | 降级为数据证据来源                           |
| `trend_insight`             | 降级为趋势证据来源                           |
| `knowledge_explainer`       | 降级为知识包证据来源                          |
| `VideoLanePipelines`        | 历史任务排空后退役                           |
| 旧模板生产分支                     | 新任务不再进入，历史任务处理完再删除                  |
| `TreatmentDirector`         | 根据当前创意规划实现演进，不应因为名字旧就直接删除           |
| `ProfileRegistry`           | 保留其资产锁定、字体、GSAP 等能力，重构成视觉世界与运行时资产管理 |
| `ProductionArtifactService` | 保留并继续复用                             |
| HyperFrames / FFmpeg        | 保留                                  |
| Vue Studio                  | 改成统一的 Vibe 创作工作台                    |

注意：不能直接删除旧 Bean 或枚举。必须确认 `queued/running/cancelling` 的旧任务确实排空，再清理执行器和入口。历史版本、快照、发布回执都要保留。

**真正要删除的是“每个证据来源都拥有独立创作逻辑”，而不是把旧数据库里的字段全部删掉。**

## **九、我还建议加一个能力：Agent 自动研究热门视觉参考**

这和你想做的“让 Agent 自己学习当前热门 Vibe 大赏的表现形式”是匹配的。

但我不建议将它放进每期视频的必经生产流程。

应该独立建立一个 `Reference Intelligence`：

```
热门视频 / 热门知识短片
        ↓
参考视频发现
        ↓
视频分析
        ↓
镜头拆解
        ↓
视觉技法识别
        ↓
技术可实现性评估
        ↓
版权与素材来源检查
        ↓
生成 Recipe 候选
        ↓
人工或自动验收
        ↓
进入 Heron Creative Knowledge
```

可以重点借鉴 OpenMotion 的参考视频拆解、镜头时间线描述方法，也可以借鉴 Lemo-Opuscar 的风格样片组织方式。

但是有条边界：

**学习镜头语言、构图和运动技法，不等于下载热门作品、换几个字和图片就直接发布。**

Heron 应该把视觉研究结果转化为自己的可执行组件，而不是复制别人的作品。

# **十、最终建议：这次真正应该做的决策**

我建议把下面这张表作为 Heron 后续架构的正式约束。

| 设计问题                            | 我的建议                         |
| ------------------------------- | ---------------------------- |
| 要不要有多条视频产线？                     | 不要，维持统一 Vibe Creative Engine |
| 要不要支持口播与无口播？                    | 必须，两者是独立模式                   |
| 要不要支持硬核科普、社科、历史、经济？             | 必须，由叙事语法和题材适配                |
| 要不要有几十种艺术风格？                    | 可以逐步扩展，但必须形成风格家族             |
| 要不要支持一条片混合多种视觉表达？               | 必须，视觉世界统一、镜头技法可以变化           |
| 要不要继续增加完整模板？                    | 不建议，优先转向 Recipe + Component  |
| 要不要把 AgentScope 做成自主多 Agent 框架？ | 不需要，Java 控流程、模型做创造性判断        |
| 要不要换 React / Remotion？          | 不要，继续使用 Vue + HyperFrames    |
| 要不要把参考仓库全部集成进来？                 | 不要，提取可复用思想和独立能力              |

**我认为 Heron 最终需要形成的是：**

一个选题进入系统以后，Heron 自动理解它是什么题材、值得讲什么、应该怎么讲，然后自行组合：

`内容来源 × 叙事语法 × 口播模式 × 视觉世界 × 镜头技法 × 输出规格`

例如：

- 数学题材：夜曲风 + 无口播 + 尺度穿越 + 物体变形。
- 心理题材：寓言风 + 有口播 + 两难选择 + 角色演绎。
- 历史题材：档案纪录风 + 有口播 + 时间旅程 + 地图穿越。
- 经济题材：数据编辑风 + 无口播或有口播 + 对比调查 + 动态图表。
- AI 题材：暗场概念风 + 无口播 + 机制揭秘 + 粒子和空间动画。

这才是你说的“Vibe 知识大赏可以有很多线”的完整实现。

**我的优先级判断：先把 Recipe Runtime 和真实成片质量做出来，再扩展风格数量。** 现在再新增 30 种艺术风格或 10 个 Agent，并不会自动解决视频不好看和生产失败的问题。

下一步最值得做的是把这套方案整理为一份 Heron 正式架构设计文档，具体到现有 Java 类、JSON 契约、资源目录和分阶段迁移任务。