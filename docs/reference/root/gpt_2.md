# **Heron 最新代码审计：我的核心判断**

**现在最该做的不是继续增加 Agent、参考卡或动画效果，而是把 Heron 从“旧视频产线外挂 Vibe 创作模式”，真正改造成“一个统一的 Vibe 创作引擎”。**

我核对了两个仓库的 `dev` 分支：

- 后端：[`31f7641`](https://github.com/zhoupei6251/heron/commit/31f76414196715959e5277ba68fe5eaa92352560?utm_source=chatgpt.com)
- 前端：[`55f76eb`](https://github.com/zhoupei6251/heron-ui/commit/55f76eb36690ad6713eca3d6862ff54f160cb4be?utm_source=chatgpt.com)

当前代码已经有不少正确方向：创意契约、VisualBible、音乐分析、分镜、独立镜头生成、开头试片、视觉审片和局部返工都已出现。但这些能力还没有形成足够成熟的创作系统。

我认为当前有三个最关键的问题：

1. **产线没有真正合并。** `ProductionBizType` 仍保留 `news_explainer`、`data_board`、`trend_insight`、`knowledge_explainer` 四种生产类型；`VideoLanePipelines` 仍通过四个方法调用不同写稿器。Vibe 是在后续交付阶段根据 `creativeMode` 分支进入的，并不是统一的生产入口。
2. **镜头生产过于昂贵。** `CreativeScenes` 按镜头顺序执行，单镜最多尝试 6 次；每次都可能经历 Agent 生成、HyperFrames 检查、渲染、运动检查、抽帧和视觉审片。镜头 Agent 自身还有最多 4 轮推理，单次调用超时为 300 秒。
3. **镜头有创意，整片却缺少真正的剪辑导演。** 当前 `CreativeTimeline.html()` 的主要工作是把独立镜头 MP4 按时间放入时间轴，没有看到它消费 `ShotPlan.transitionOut` 来实现镜头间转场。分镜契约里写了转场，不等于最终合成已经执行了转场。

这几个问题比“再换一个更强的模型”更值得优先处理。

## **一、为什么现在的视频不如刷到的参考视频**

我认为差距主要在视觉创作，而不是数据研究或模型的知识能力。

你仓库最新的 `docs/plans/2026-11-30-creative-world-and-review-design.md` 已经记录了与参考片的对比：

| 指标     | 参考片       | Heron 数学样片 |
| ------ | --------- | ---------- |
| 平均亮度   | 63.5      | 207.2      |
| 帧间运动量  | 1.11      | 0.35       |
| 硬切次数   | 27 秒内 5 次 | 75 秒内 2 次  |
| 平均镜头时长 | 约 5.4 秒   | 约 7.5 秒    |
| 平均响度   | -14 LUFS  | -16.7 LUFS |

这些数据来自仓库设计文档，并非我这次重新渲染、播放 MP4 得出的测量结果。但它们已经很能说明方向：Heron 的视觉表达偏亮、偏静、镜头变化偏少，容易产生“把文字和图表放到画面里”的感觉。

参考片更像是一个持续发生变化的视觉世界：观众看到的不是一张张信息卡，而是一个物体在变化、一种力量在作用、一个隐喻在逐步揭示。

**我建议 Heron 把创作单位从“镜头页面”升级成“视觉事件”。**

例如讲指数增长：

- 不能只是标题出现，数字从 1 增长到 100，再画一条曲线。
- 可以先出现一个小球，持续复制、分裂，逐渐填满画面。
- 镜头拉远，观众发现整个空间已经被指数增长占据。
- 最后再把这个过程映射成曲线和真实数据。

讲心理学：

- 不能只是出现一个标题和一张解释卡片。
- 可以让一个角色做出错误决定，让观众先看到结果，再揭示它背后的心理机制。

讲历史：

- 不能一直展示年代、地图和文字。
- 应该让文明、城市、建筑、贸易路线、战争和人物成为同一个视觉世界里的主角。

这才是 Vibe 知识大赏需要的表达。

## **二、我在最新代码中发现的几个优先级问题**

**P0：分镜契约没有完整落到渲染器**

高优先级

`CreativeContracts.ShotPlan` 已经有 `cameraMove`、`transitionOut`、`actions`、`beatAnchorRefs` 等信息，但当前 `CreativeTimeline.html()` 主要将镜头 MP4 按 `startMs/endMs` 放到时间轴上。

这些字段即使被导演生成，也没有形成统一、确定性的执行机制。镜头之间的转场尤其没有被时间轴明确编译。

建议：新增 Scene Compiler，把这些字段编译成实际的运动、转场、节拍和时间轴指令。

**P0：镜头组审片存在取样问题**

高优先级

`CreativeScenes.repairGroups()` 将整条成片传给 `sheet()`，但抽帧函数没有镜头组的起止时间参数。这样不同镜头组可能拿到相同的整片首、中、尾帧，而不是各自需要审查的画面。

建议：按组的真实时间区间抽取关键帧，并在报告里记录实际取样时间码。否则“针对某一组返工”的审片依据可能不准确。

**P0：审美标准仍偏向排除硬伤**

高优先级

`QualityReviewer.reviewCreativeFrames()` 的判据允许纯品味问题只作为 finding，不阻断交付。`CreativeScenes.review()` 也主要要求硬伤为空、分数达到 80 才能 PASS。

这能拦截部分明显问题，但不保证视频具有爆款参考片的视觉感染力。

建议：建立基于参考样片校准的创意评价，不只检查主体大小、遮挡和静止，还要评估视觉事件、镜头变化、节奏、隐喻是否真正成立。

**P1：每个镜头都是一次昂贵的独立创作**

性能问题

`CreativeScenes` 当前逐镜顺序执行，`ATTEMPTS=6`。单镜创建 `ResearchBudget(8, 160000, 300s)`，之后还要执行渲染、检查、抽帧和 VLM 审片。

`ShotDirectorAgent` 自身的单次调用超时也设置为 300 秒，ReAct 最多 4 轮。`NewsRenderStage` 的 HyperFrames 渲染参数目前是 `--workers 1`。

这就是一条视频容易跑很久的直接原因之一。

**P1：创意参考库还没有变成执行能力**

架构问题

目前已经有大量 Creative Knowledge 卡片，但大部分仍是 Markdown 中的技法说明。Agent 读完以后还需要自己把它重新翻译成完整 HTML。

这造成同一种技法每次都可能被写出不同实现，速度慢、质量不稳定，也很难积累经过验证的优秀效果。

建议：将高价值技法逐步变成可执行、可复用、可预览的组件。

还有一个需要明确的边界：我本次审计的是 GitHub 上最新 `dev` 源码和文档，没有取得你当前运行环境中的最新完整 MP4，也没有执行 Maven 全量测试。因此上面的结论是源码和仓库已有测量报告的架构审计，不是对最新成片逐帧完成的视觉验收。

## **三、从哪些开源项目学习，应该学什么**

我建议重点研究下面五个项目，但不建议把它们全部作为依赖装进 Heron。

[Jung, Archetypes, and AI: The Shapes Beneath Thought | Lewis Connolly](https://images.openai.com/static-rsc-4/beM-7wveZBNblm09-PH12ihGdJVHr_6IcfXc3x52e1aHub5ueJTA3qbWFiSgzcIpttLfVtZgfpg4fYLNzW8GMNZ1e3iUw5qNOq-inrtyFzfocie9innm-HvLetDA9ZAYh2vVVUW9pBpIKC63HX9iPy9IdXAk2ar54ieTAfN3VrA?purpose=inline)

**1. vibe-knowledge-film**

最值得研究创作方法

约 1.4k GitHub Stars

它把爆款 Vibe 知识视频拆成“夜曲”和“寓言”两种不同视觉表达方式，并通过 Canvas + JavaScript 逐帧绘制。它还会先做约 30 秒样片，检查前段的视觉效果，再决定如何继续完成全片。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+2



**Heron 应学：** 参考爆款视觉语言、建立视觉世界、开头试片、镜头变化与转场检查。不要把它的两种风格直接变成 Heron 的固定模板。

[GitHub 仓库](https://github.com/HeyChengC/vibe-knowledge-film?utm_source=chatgpt.com)

[8080.AI — Build with Scalable AI Agents](https://images.openai.com/static-rsc-4/PAo5pLdP-zHMOYolgcQC3JO7UBLGsebKVVoRYPnoAPbOi8SIOslY7bO3pFEHdZwa73Y1jeLBycqvDTmRsf8gZsytQnaZZLRdZBd46mgmu3TzJWEQ09jD7vhbi2Llx349qbwb-G0mrGiiJNHO00clAC2Ib6NCDjq6DLnR7F9FhME?purpose=inline)

**2. video-shotcraft**

最值得研究组件化

152 张技法卡、209 个动效预览

它的重要价值不只是技法卡，而是把技法对应到真实可运行的组件实现，并使用归一化进度 `t` 驱动动画。这样参考卡不是一段说明，而是可以调用、预览、验证的动作。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



**Heron 应学：** Recipe 不只保存 Markdown，还要有实际实现、参数、预览、测试和适用范围。

[GitHub 仓库](https://github.com/digitalpublisher/video-shotcraft?utm_source=chatgpt.com)

[2D Animation – Infographics :: Behance](https://images.openai.com/static-rsc-4/gVm_HGIJwlFBnldVAnSKHZx6wC-p-Tqa5wEjbIAe4G4Vmagezp5CgLpCNjHVp-LOd13VeeLkNsESLWVkDmgVHU5dcf2T_KabUwjxgzWDJZXz_JSSqMTxlH4KSKIY6Yt6hb861-6k42KcJhbh9LRZ0-KXdCHOZyWgmQFnRd9aYfY?purpose=inline)

**3. anything2explainer**

最值得研究工程组织

约 3.7k GitHub Stars

它包含可编译视频工程、图形原语、灯光库、分镜、渲染、量化 QC、并行镜头构建以及完整参考片。它的每帧基于确定性时间计算，可以重现。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



**Heron 应学：** 统一图形原语、可重现动画、并行镜头生产和完整的样片基准。

**不建议直接迁移 Remotion/React。** 它目前以横屏 16:9 为默认视觉规格，文档中给出的 3–5 分钟生产时间约 2 小时，而且它的 Toolkit 使用 PolyForm Noncommercial 许可，商用集成前必须处理授权。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



[GitHub 仓库](https://github.com/Vincentwei1021/anything2explainer?utm_source=chatgpt.com)

[AIエージェントによる自律型動画制作の可能性――オープンソース「OpenMontage」の仕組みを探る｜艶雨](https://images.openai.com/static-rsc-4/8O8JImLTJM-4gtdxHuosuuiQ2P7hDmovrrQQlgiLeAMb2kOJFzege8Nl9eIvy1LiRl0-NL9bM54KaC7BVsVY8m-guuRhfS4phaTv9yawJmJQCN_ckexUiJd8TBtBMBsVlZRpCNtVulYkdvPdmidorV9pa98WVmUzg9HIsveXZ4g?purpose=inline)

**4. OpenMontage**

最值得研究工作流

它通过 YAML pipeline manifest 描述生产阶段、工具、产物、审查重点和成功标准，并用 JSON checkpoint 保存阶段状态和执行结果。它强调工具注册、阶段恢复和生产过程可追溯。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



**Heron 应学：** 让创意阶段也有清晰的输入输出、工具能力声明、预算、checkpoint 和失败恢复。但不需要让 Agent 取代现有 Java 调度器。

[GitHub 仓库](https://github.com/OpenMontageInc/OpenMontage?utm_source=chatgpt.com)

[MoneyPrinterTurbo是什么？一键生成AI短视频的开源神器详解](https://images.openai.com/static-rsc-4/NWxmsLTOq92mvNHD9HlekGBg0BADPlrxUN7BJu1zGvi3BpL8UcYuM0xwGGDrX6ds9z3gSgAet33B81ksM4q7U7av5mhKLGEmen4ri7w6H4pPGXmwwypx6YzzRv_Nb68XhEyTN9RAht5IZ68URQUxLBEJG3_Gc8sXCeCSs7C2EA0?purpose=inline)

**5. MoneyPrinterTurbo**

只研究生产效率

它支持批量视频生成、竖屏输出、素材切换、字幕及 BGM 自动合成。它适合参考自动化和批量候选生产，但不应作为 Heron 的审美架构。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



**Heron 应学：** 同一个选题可以并行尝试少量不同开头或叙事方向，而不是从头到尾只赌一个生成结果。

[GitHub 仓库](https://github.com/harry0703/MoneyPrinterTurbo?utm_source=chatgpt.com)

我的判断是：**vibe-knowledge-film 学创作，video-shotcraft 学动作组件，anything2explainer 学可执行视觉原语，OpenMontage 学工作流，MoneyPrinterTurbo 学批量生产。**

不要把它们的技术栈拼在一起。尤其不需要因为这些项目用了 React，就让 Heron 改成 React。

## **四、Heron 下一步应该改成什么架构**

我建议把 Vibe 创作能力明确拆成五层。

## **Heron Creative Engine**

所有视频生产统一进入这套引擎

**1. 内容与证据层 Content Intelligence**

热点、RSS、数据集、知识包、人工选题 → 统一事实与证据快照

**2. 创意导演层 Creative Direction**

叙事导演 → 视觉导演 → 音乐导演 → 分镜导演

输出 CreativeBrief、VisualBible、MusicMap、Storyboard

**3. 创意知识与执行层 Creative Runtime**

Visual Grammar、Recipe、Scene Components、视觉世界、镜头动作、转场

**4. 生产与审片层 Production & QA**

开头试片 → 并行镜头生产 → 时间轴编译 → 完整渲染 → 多模态审片 → 定点返工

**5. 交付与学习层 Delivery & Learning**

成片、授权、发布资格、作品表现、完播率、创作策略迭代

### **最重要的改变：让 Agent 设计视觉事件，让 Java 编译执行**

我不建议继续让每个镜头 Agent 都从零写一份完整 HTML。

建议新增一套 `SceneSpec`：

```
{
  "sceneId": "s03",
  "worldId": "world-growth",
  "durationMs": 4600,
  "visualConcept": "一个球体不断分裂并填满整个空间",
  "entities": [
    {
      "id": "growth-seed",
      "type": "sphere",
      "material": "matte"
    }
  ],
  "actions": [
    {
      "type": "multiply",
      "target": "growth-seed",
      "startMs": 300,
      "durationMs": 3200,
      "easing": "easeIn"
    },
    {
      "type": "camera-pull-back",
      "startMs": 2800,
      "durationMs": 1500
    }
  ],
  "transitionOut": {
    "type": "match-motion",
    "durationMs": 400
  }
}
```

这里的 JSON 只是结构示意，不是要求 Agent 必须使用这几个动作。

真正需要的是：

- Agent 决定表达什么、画面里发生什么、物体怎么变化。
- Java 校验动作和素材引用、时间范围、事实一致性。
- Scene Compiler 把声明式场景编译成 HTML/CSS、SVG、Canvas 和 GSAP 时间轴。
- HyperFrames 负责渲染和时间轴组合，FFmpeg 负责最终编码、混音和封装。

核心目标是：

\\[ Frame(t)=Render(SceneSpec,t) \\]

相同场景、素材、字体和渲染配置，在相同时间点应该生成一致的画面。

这样既保留 Agent 的创作自由度，又不需要每次都重新编写整套动画代码。

### **Creative Knowledge 应该升级，而不是继续堆卡片**

我建议每个高价值 Recipe 最终都有这些内容：

| 内容                   | 作用                              |
| -------------------- | ------------------------------- |
| Recipe Metadata      | 适用题材、参数、输入输出、版本                 |
| Executable Component | 真正可以执行的 HTML/SVG/Canvas/GSAP 实现 |
| Preview              | 动效预览，可以查看实际效果                   |
| Tests                | 运动范围、时长、文字安全区、性能测试              |
| Quality Notes        | 适合什么叙事、容易出现什么问题                 |

参考卡仍然保留，它负责告诉 Agent 为什么这样设计；真正的动画由可执行组件完成。

**不要一次性做几百个组件。** 先实现 15～20 个高频动作：标题冲击、物体分裂、聚合、粒子、形变、增长、推进、拉远、遮罩揭示、图表生长、空间穿越、匹配转场等。先保证这些动作能产生真正有质感的画面。

## **五、生成太慢，应该怎么改**

我不建议简单把 `ATTEMPTS=6` 改成更小的数字后就结束。应该从生产策略上改变。

### **目前的生产方式**

```
分镜
  ↓
镜头1：Agent写HTML → 渲染 → 抽帧 → 审片
  ↓
镜头2：Agent写HTML → 渲染 → 抽帧 → 审片
  ↓
镜头3：Agent写HTML → 渲染 → 抽帧 → 审片
  ↓
...
  ↓
整片渲染 → 整片审片 → 镜头组返工 → 再渲染
```

### **我建议的生产方式**

```
创意规划
  │
  ├── 视觉世界
  ├── 音乐节拍
  └── 全片分镜
        │
        ▼
  选择 1 个核心视觉锚点
        │
        ▼
  生成 2-3 个关键镜头试片
        │
        ▼
  内部视觉审片与导演修订
        │
        ▼
  锁定视觉体系和组件方案
        │
        ▼
  并行生成其余镜头（有限并发）
        │
        ▼
  渲染队列（独立资源调度）
        │
        ▼
  批量审片 + 最终整片审片
        │
        ▼
  只返工有问题的镜头
        │
        ▼
  最终交付
```

我建议第一版采用以下策略：

| 项目         | 建议                         |
| ---------- | -------------------------- |
| 关键镜头 Agent | 先生成 2～3 个，而不是每镜从零探索        |
| 普通镜头生产     | 首轮并发 2～3 个，控制资源            |
| 单镜技术返工     | 最多 2 次，之后重新判断是否应换方案        |
| 镜头视觉审片     | 按 3～4 镜头组成批次，时间点覆盖每镜的前、中、后 |
| 整片审片       | 仍保留，用于发现单镜审片看不到的连续性和节奏问题   |
| 失败处理       | 明确失败原因，不自动用确定性占位画面伪装成功     |
| 渲染并发       | 单独做资源队列，测量内存后再逐渐增加         |

这里需要特别强调：**Agent 并发和渲染并发要分开。**

Agent 写场景主要消耗模型时间；HyperFrames/Chromium 渲染会消耗 CPU 和内存。你的服务器资源有限，不适合盲目开 8 个浏览器渲染进程。

同时应记录每个阶段的耗时、模型调用次数、Token、重试次数、渲染耗时、QA 耗时、磁盘占用。没有这些数据，不可能知道瓶颈究竟在哪。

## **六、旧的四条固定产线，我建议这样退下来**

这个问题我建议做一次明确的产品架构决策：



目标架构

**四种内容来源，一个 Vibe 视频生产线。**



现在这四条：

- 文稿解说 `news_explainer`
- 数据看板 `data_board`
- 趋势调查 `trend_insight`
- 知识图解 `knowledge_explainer`

它们不应该再是四个独立的视频生产线。它们应该变成四种内容输入方式。

**新的统一输入层**

**新闻来源**

RSS、文章、热点

**数据来源**

数据集、统计、榜单

**趋势来源**

变化、对比、趋势

**知识来源**

知识包、研究、人工选题

**统一证据快照 FrozenEvidenceBundle**

事实、来源、数据、可信度、引用关系

**统一 Vibe Video Pipeline**

# **VIBE_VIDEO**

同一套导演、视觉、音乐、分镜、生产、审片和交付

**Vibe 知识大赏视频**

统一 9:16 输出规格；视觉语言根据题材自适应

### **具体怎么退，不要直接删代码和数据库**

我建议分四个阶段。

**第一阶段：停止新任务走旧产线**

新增 `vibe_video` 生产类型和 `VibeVideoPipeline`，所有新视频都走统一引擎。

旧四条产线不再接收新任务，但暂时保留现有执行器，允许已经排队、正在执行的旧任务完成。

**第二阶段：把旧产线改成 Source Adapter**

不要再让四个作者分别生成四套脚本。

改成：

```
NewsSourceAdapter
DatasetSourceAdapter
TrendSourceAdapter
KnowledgeSourceAdapter
ManualTopicAdapter
          │
          ▼
  FrozenEvidenceBundle
          │
          ▼
     KnowledgeBrief
          │
          ▼
  Vibe Creative Engine
```

数据看板的数字真实性、知识包的引用真实性、新闻来源的事实真实性可以继续保留各自的专门校验，但后续导演和渲染全部统一。

**第三阶段：取消旧生产调度**

这里尤其要注意：当前 `ProductionRunner.tick()` 是遍历 `ProductionBizType.values()` 的，直接删除四个 Pipeline Bean 后，`pipeline(type)` 找不到 Bean 就会跳过领取任务。

因此必须先确认四条旧线都没有待处理任务、没有在途租约，再移除旧 Bean 和执行路径。否则旧任务可能留在队列中无法继续执行。

**第四阶段：清理旧代码**

只有新引擎已经稳定生产后，才逐步删除：

| 旧实现                                                              | 处理建议                        |
| ---------------------------------------------------------------- | --------------------------- |
| `VideoLanePipelines`                                             | 最终废弃                        |
| 四个旧 Pipeline Bean                                                | 切换完成后删除                     |
| `newsExplainer/dataBoard/trendInsight/knowledgeExplainer` 独立写稿流程 | 合并到 Source Adapter 和统一研究层   |
| `TreatmentDirector` 旧导演分支                                        | 迁移完旧任务后废弃                   |
| `DirectorPipeline` 旧分镜规则                                         | 新 Scene Compiler 替代         |
| 旧模板生产分支                                                          | 最终废弃                        |
| `ProfileRegistry`                                                | 暂时保留，迁移字体、GSAP、渲染资产后再判断是否废弃 |

这里有个非常重要的实现细节：`NewsProductionDomain.reserve()` 当前会用 `ProductionBizType.fromKind(kind)` 校验任务类型，并且按业务线选择 Profile。统一成 `vibe_video` 以后，必须解耦：

- `bizType`：生产调度类型，统一 `vibe_video`。
- `sourceType`：内容来源类型，例如 `dataset`、`news`、`knowledge_pack`。
- `kind`：历史快照或内容类型兼容字段，不能再承担生产调度职责。

否则你只是把四个枚举名字改成一个，底层仍然是四条旧流程。

**历史作品、旧任务、产物和审计记录全部保留。** 老版本只读、可回放，不能在这次重构中顺手删表或清除对象存储。前端也应该把原来的四个产线入口收敛成一个创作工作台，在作品上展示“新闻来源 / 数据来源 / 知识来源”等标签即可。

## **七、我建议下一步真正动手的顺序**

不建议现在一口气新建几十个类和十几张表。你已经有不少契约、工作版本、产物系统、任务租约和审片能力，应该在现有基础上演进。

| 阶段      | 工作内容                                             | 验收目标          |
| ------- | ------------------------------------------------ | ------------- |
| Phase 0 | 固定当前代码基线、实际生成时长、四类 Golden Video Benchmark        | 能确定质量与耗时的真实基准 |
| Phase 1 | 修复时间轴、转场编译、组审片取样和 QA 标准                          | 已知画面问题不会被漏过   |
| Phase 2 | 建立 SceneSpec、Scene Compiler、可执行 Recipe/Component | 不再每镜从零写 HTML  |
| Phase 3 | 有限并行镜头生产、批量审片、局部返工、阶段恢复                          | 明显降低串行等待和重复渲染 |
| Phase 4 | 新增统一 VIBE_VIDEO，旧来源改为 Adapter                    | 所有新任务统一生产     |
| Phase 5 | 停止旧任务入口、排空队列、移除旧执行器和模板分支                         | 系统只保留一条视频主产线  |

**Phase 0 我建议先做四条 Golden Video Benchmark：**

[Abstract technological background](https://images.openai.com/static-rsc-4/HClphn11581R_uz7OwBJ3f4bCMIn7xVipUOBRN5q6EvBWQPqYFRHh_5nvjiq68AYTUIP8odTmc9WfHptHyjUN5xoOaYsRpHkdSHWRorZop3_EJCD8a-Xm-PRItVlKM06RcCku3KOCCjooATfZmzUDrWDVKx90_Q6GQ9GdCRq4HfBEXG6gZGc8AH1sXjWYvWo?purpose=inline)

**数学：指数增长**

测试物体复制、空间变化、数据隐喻

[스키너의 비둘기 실험: 행동 심리학의 기초와 학습 원리](https://images.openai.com/static-rsc-4/cW5GSiE08iZH7EZ7v9WVddXGvx4t_iu2Hql2EwbtKKnAxarzKEFXrJBoyyYsC0miCa-YhMKiC7YzuhVCFeK_RtBvpJavKn6z0c18dbd_Z0Qp8pvFNyAE2iIbyrqwaCv6WN-ObTwEgrgICaUvSkF7g6TJLhsbOpdmZcPQTH7L-KE?purpose=inline)

**心理学：人类决策**

测试角色、行为演绎、反转

[Life in Ancient Sumer: 8 Facts About Sumerian Civilization | TheCollector](https://images.openai.com/static-rsc-4/VWMS4U-U8FoaczKXkv4A5frA_mwuQf8xUQ0EFCKJnWAYUEFK217Nubtriai8mh-eTNydCqUAv8K-re7KAmkbFVPfbaYCUsquzVcHoucIrvUkJEkeT8e9mLgv58mGi1FKMKymSDQTJzVcTGs_mb4D_P7ByK5FDAYxauHht26DqOA?purpose=inline)

**历史：文明演变**

测试时代转换、空间延续、视觉世界

[Why Money Behaves the Way It Does | by The Finance Guy | Change Your Mind Change Your Life | Medium](https://images.openai.com/static-rsc-4/EHYgYE2ofDb3iAgkhew-BCWT-82LDnnOopOC03JwUVGHOK4BWDWjy0XSzUA-A-GvOS8jzcdY_tic9jhKKvwMRXBR_iWycMGg-f9_Xl1xJxjgG7U0kY10gRA7NCTGKEVQn63VtWUWOgIemgjh0D_omaO6YWDBhlxpFE_4WOf-yq8?purpose=inline)

**经济学：货币流动**

测试粒子流动、数据变化、系统关系

这四条不是四条生产线，而是四个用来检验同一创作引擎的测试题材。

每条都要记录实际 MP4、分镜、视觉世界、镜头源码、执行耗时、重试次数、视觉审片报告和最终返工情况。四条片不能只是换色板和文字，必须呈现不同的视觉表达。

## **最终架构决策**

我给 Heron 的建议是：

**保留 Java Workflow、MySQL、Redis、MinIO、HyperFrames、GSAP、FFmpeg 和 Vue；统一 Vibe 创作入口；将四条旧产线降级为内容来源适配器；把 Markdown 技法库升级为可执行视觉组件库；把自由 HTML 生成改成 SceneSpec + Compiler；采用有限并行生产和分层审片。**

AgentScope 不需要扩大使用范围。研究、创意决策、少数复杂场景生成和返工可以使用 Agent；普通镜头执行、时间轴、渲染、事实校验和状态管理应该由 Java 和确定性工具完成。

我不建议你再投入时间去增加第五种模板、第六种业务产线或再接几个 Agent。现在最值得投入的是视觉执行能力、动画一致性、镜头衔接和生产效率。

**下一步最适合直接让 Codex 执行的是：先做一次 Phase 0 + Phase 1 的代码施工——固定基线，修复审片取样和时间轴缺口，建立性能账本与样片基准；不要在这一步就批量删除旧类。**