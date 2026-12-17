# Vibe 视频交付与上游源码对照

2026-12-16 核对 Heron 后端 dev 的工作区。下文区分已接线行为、这次的修复和可选研究项。代码审计不能证明已产出可发布视频。

## 从入口追到成片

| 入口 | 代码行为及边界 |
| --- | --- |
| 自主选题 | [VideoAutoService](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/auto/VideoAutoService.java#L190) 由总编选线，分线编辑从当次池子取候选。认领后调用 generateForAuto，槽位记录的是提交结果。成片状态需继续看任务。 |
| 人工输入 | [VideoProjectServiceImpl.createRun](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/workbench/VideoProjectServiceImpl.java#L162) 检查权限、项目与当前版本，按冻结 kind 发起任务。[sourceTypeOf](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoProductionSnapshot.java#L198) 仅把纯手工新闻摘要标为 manual_topic。 |
| 选题池决策 | [TopicController.launchVibe](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/app/controller/intake/TopicController.java#L134) 调用 [TopicVibeLaunchService.launch](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/workbench/TopicVibeLaunchService.java#L74)，核验 VIDEO 决策、冻结 HTTPS 来源与已抓正文，按决策幂等创建视频项目、工作单和任务。这里显式选 NEWS_EXPLAINER。其余三种证据路径由视频引擎提供，不能据此声称池入口支持四线任选。 |
| 共享调度 | [DagRunWorker.poll](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/kernel/execution/DagRunWorker.java#L146) 分别领取 vibe_video 和 article_line。[视频执行器](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoStageExecutor.java#L26) 仅接受 videoLanes，[图文执行器](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/article/pipeline/ArticleStageExecutor.java#L25) 处理图文任务。共用调度、阶段尝试和事件，各自完成生产与验收。 |

[VideoLanePipelines.prepare / validate](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoLanePipelines.java#L60) 与 [按版本选择的必需检查](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoProductionChecks.java#L29) 确定证据边界。

| 冻结 kind | 证据入口 | 额外核对内容 |
| --- | --- | --- |
| article | news_explainer | 冻结网页或手工摘要，脚本的来源、抓取时间、正文摘要值与证据对应 |
| data_board | data_board | 数据快照、数据来源、时间窗。有冻结故事计划时复核策划证据 |
| trend | trend_insight | 基于数据快照计算趋势，额外生成 trend.json，核对方向和证据锚点 |
| knowledge_explainer | knowledge_explainer | 固定版本知识包和指定条目，导出 citations.json，校验引用与逐字复用上限 |

[VibeStageOrchestrator](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VibeStageOrchestrator.java#L24) 共 11 个节点。brief.main 与 evidence.check 先写稿并核对证据。[导演、视觉和分镜](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VibePlanningStages.java#L101) 在 director.main、visual.bible、storyboard.main 依次产出叙事方向、视觉方案和分镜。音轨使用 [NarrationMode](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/domain/creative/NarrationMode.java#L32)，制作单显式选 music 或 voiceover 时优先，否则再看配置。auto 允许模型选择。保留当前配置和既有画幅、风格参数。

[开场与逐镜制作](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VibeOpeningStages.java#L83) 经 opening.render、opening.review、scene.render 先审开头，再制作其余镜头。[成片与交付](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VibeFinalStages.java#L59) 在 final.render 混音、校验字幕、元数据、画面和信号，在 final.review 结合实际联络表审片。[镜头返工](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/CreativeScenes.java#L606) 按目标镜头修复，整片返工上限为两轮。finalize.main 交付成片、审片报告、清单与可选封面。[VideoProductionDomain.complete](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoProductionDomain.java#L169) 仍须核对版本、检查报告及产物归属。

## 本次修复

- [videoSignalGate](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoRenderStage.java#L305) 固定写入 freezeSpans。旧验收只接收数值、布尔值和数字字符串资产 ID，连空数组也会在任务完成时触发 news_checks_invalid。音轨选择和封面文案同样包含字符串。[按闸和字段校验](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoProductionChecks.java#L255) 对冻结段只接收时间窗及合法镜头 ID，兼容旧的计数。音轨限定已有选项，封面限定实际版次和文案长度。其他闸继续使用原来的标量约束。
- [阶段化封面](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VibeFinalStages.java#L171) 与普通交付共同读取 [冻结钩子方案](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoDeliveryOrchestrator.java#L119)。原来在 creative.json 产出前读取它，可能得到空文案，重试还可能拿到旧报告。现在封面和首镜一致性检查使用本次冻结方案。
- [交付回归用例](../../ruoyi-modules/ruoyi-heron/src/test/java/org/dromara/heron/video/pipeline/VideoDeliveryChecksRegressionTest.java) 模拟探针和 FFmpeg 返回，走真实信号解析、阶段状态序列化与验收。覆盖跨镜头冻结、空列表、旧计数、音轨与封面、结构异常、黑场及缺失证据。实片的动态表现和观看体验仍需单独抽样。

## 上游核对

链接指向核对时默认分支的具体提交。最近推送取自 GitHub 仓库 pushed_at 的 UTC 日期，五个仓库当时均未归档。推送时间只反映仓库活动。未执行上游脚本，未新增依赖、素材或模型调用。

| 仓库与源码 | 默认分支与提交 | 仓库许可 | 最近推送 |
| --- | --- | --- | --- |
| [alchaincyf/huashu-art-motion](https://github.com/alchaincyf/huashu-art-motion/blob/ca7faa69ef7fd4e811a097ed4363d04810767157/scripts/film_gate.py#L499-L518) | main · `ca7faa69` | [MIT](https://github.com/alchaincyf/huashu-art-motion/blob/ca7faa69ef7fd4e811a097ed4363d04810767157/LICENSE) | 2026-12-11 |
| [andyhuo520/vibe-knowledge](https://github.com/andyhuo520/vibe-knowledge/blob/c3a13a85f7cc560e5d396f063baecea4b2748e1e/skills/vibe-knowledge/tools/qa.py#L17-L49) | main · `c3a13a85` | [MIT](https://github.com/andyhuo520/vibe-knowledge/blob/c3a13a85f7cc560e5d396f063baecea4b2748e1e/LICENSE) | 2026-10-28 |
| [HKUDS/ViMax](https://github.com/HKUDS/ViMax/blob/06cb0daff886cff13f94d80db3e0ca45b5dd8410/pipelines/script2video_pipeline.py#L740-L760) | main · `06cb0daf` | [MIT](https://github.com/HKUDS/ViMax/blob/06cb0daff886cff13f94d80db3e0ca45b5dd8410/LICENSE) | 2026-12-16 |
| [heygen-com/hyperframes](https://github.com/heygen-com/hyperframes/blob/9b51463f5cf4b8b86a0fb14a887553d8941152cf/packages/cli/src/commands/check.ts#L343-L383) | main · `9b51463f` | [Apache-2.0](https://github.com/heygen-com/hyperframes/blob/9b51463f5cf4b8b86a0fb14a887553d8941152cf/LICENSE) | 2026-12-16 |
| [JuneYaooo/rea-video](https://github.com/JuneYaooo/rea-video/blob/172c32da3a325fd6b3d21f579c20cab6e6bb007e/rea_video/review.py#L108-L129) | main · `172c32da` | [Apache-2.0](https://github.com/JuneYaooo/rea-video/blob/172c32da3a325fd6b3d21f579c20cab6e6bb007e/LICENSE) | 2026-12-16 |

| 上游行为 | Heron 取舍 |
| --- | --- |
| huashu-art-motion 在切换、淡化附近排除干扰，再按梯度检测空画面时段。[持续时间聚合](https://github.com/alchaincyf/huashu-art-motion/blob/ca7faa69ef7fd4e811a097ed4363d04810767157/scripts/qa.py#L180-L204) 有助于减少瞬时误报。 | 保留已有黑场与冻结分级。非黑纯色空镜可在抽样时对照，暂不引入 OpenCV 或移植颜色阈值。 |
| vibe-knowledge 同时生成带时间码的联络表、响度和静止段。 | 采用保留时间码与镜头号的做法，保障 [静止段诊断](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/quality/QualityCriteria.java#L372) 能定位镜头。沿用 Heron 的 FFmpeg 结果，无需新模型。[素材说明](https://github.com/andyhuo520/vibe-knowledge/blob/c3a13a85f7cc560e5d396f063baecea4b2748e1e/NOTICE.md) 单列演示片、音乐和音色，未复用这些资产。 |
| ViMax 恢复 camera_tree.json 前校验当前分镜与缓存的镜头归属。 | 借用“当前计划优先”的原则，封面直接读本次冻结方案。保留 Java 调度和现有检查点，避免另起一套模型编排与渲染预算。 |
| HyperFrames check 输出 JSON 及退出码。[严格捕获选项](https://github.com/heygen-com/hyperframes/blob/9b51463f5cf4b8b86a0fb14a887553d8941152cf/packages/cli/src/commands/render.ts#L338-L345) 支持媒体未就绪时失败。 | [现有渲染入口](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/video/pipeline/VideoRenderStage.java#L53) 使用 check --json 与 render --no-best-effort。仅核对上游参数含义，未升级或验证本机安装版本。 |
| rea-video 将低置信或有争议的镜头优先列审，[审片上下文](https://github.com/JuneYaooo/rea-video/blob/172c32da3a325fd6b3d21f579c20cab6e6bb007e/rea_video/review.py#L158-L176) 包含镜头时间、证据和关键帧。 | 冻结段继续保留镜头 ID。后续可按异常段排序抽样，避免把主观判断扩展成整片阻断或重复提交全部图片。未引入拆片流程或外部视频。 |
