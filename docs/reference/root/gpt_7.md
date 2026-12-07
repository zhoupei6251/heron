Heron 最新 dev 分支架构 Review

发现重大架构升级

这次重新读取后，发现一个非常重要的变化：你的 Heron 在上次审查之后，已经完成了一次图文线 V2 的大规模升级。

所以，上次针对图文线的部分问题已经不能直接沿用。我会以这次最新代码为准重新判断。

本次审查基线

Backend・zhoupei6251/heron

dev · 2026-12-04 11:05:08 UTC

b89f6ed300e02876460ea8e6b97f79ea95b5bcd1

查看本次最新提交

Frontend · zhoupei6251/heron-ui

dev · 2026-12-04 11:05:18 UTC

f319961a5a1a73ddac0defbbf3bd6fd442f8314a

查看本次最新提交

后端最新提交的升级内容包括：



* Topic Engine；

* Project / Run / Task / Artifact；

* 证据与 Claim；

* VoiceProfile；

* 独立审稿；

* 视觉规划；

* 发布对账；

* 指标归因；

* 离线评测。

  前端也已经增加图文 API、图文工作台、编辑台、发布、数据、评测和选题雷达。

这意味着本次不能再简单建议你 “以后增加 Topic Engine”—— 它已经开始落地了。现在真正需要审查的是：这些模块是否形成了正确的领域边界，是否与原有 Vibe 视频链路融合，以及这些新能力是否真的提高了内容质量。

一、先给整体结论

这次我看到的架构进步比上次大得多，但也发现了一个值得特别警惕的问题：

你的 V2 已经增加了很多新领域模型和业务能力，但有些新能力已经接入实际产线，有些目前只是控制器、服务和数据表，并没有真正参与自动生产。

不能把 “项目中有这个类” 当成 “产线已经具备这个能力”。

我目前的初步判断：

领域	最新代码现状	我的判断

图文 V2	Claim、视觉规划、独立审稿、评测、表现数据已加入	架构明显进步，需检查真实链路

Topic Engine	新主题表、特征评分、快照、认领机制已落地	需要确认与采集器、自动产线是否接通

Vibe 视频	独立叙事导演、视觉圣经、音乐、分镜、声明式场景、镜头 Agent	创作框架很丰富，但存在质量、效率和复杂度问题

视频证据层	新闻、数据、趋势、知识仍能进入统一视频创作引擎	方向合理

项目任务系统	视频和图文逐步建立 Project / Run / Task	需要统一真正的执行状态与历史记录

数据反馈	视频归因与图文归因分别建设	图文仍需进一步验证实际策略效果

有一个判断我想提前说清：



* 图文线：已经具备生产高质量图文的基础，但不代表已经验证具备爆款能力。

* Vibe 线：已经不再是普通模板填充式视频生产，具备专业创意编排系统的雏形，但我还不能认定成片达到了你刷到的头部 Vibe 视频水平。

* Topic Engine：这是本次最值得继续投入的公共基础设施，但必须先解决新旧系统接线问题。

二、图文线 V2：这次确实进步很大

先说好消息。

我看到你已经将图文拆成了明确的领域模型：

Article Domain

ArticleProject

一篇长期维护的文章项目

ArticleRun

一次完整生产运行

ArticleTask

Research / Plan / Draft / Verify / Visual / Review / Assemble

ArticleArtifact

策划案、文档、证据、视觉规格、质量报告等

Evidence / Claim

来源与事实断言

Visual

封面与正文视觉

Review

事实和编辑审核

Publication / Metric

发布与表现回流

这个领域分层方向，我认可。

2.1 Claim 证据链是非常值得保留的升级

这次新增了：



* ArticleV2Compiler

* ArticleDocument

* EvidenceSnapshot

* ClaimExtractor

* ClaimLedger

* ClaimVerifier

* ArticleV2Gate

  特别是 EvidenceSnapshotFactory，已经能把原文切成带绝对位置、段落 ID 和 SHA-256 的证据片段。

这比上一版只要求模型给出逐段引用强得多。

而且 ClaimExtractor 会自动检查标题、正文中的数字日期、引语及整段的原文覆盖度。

我认为这套机制以后可以作为 Heron 的公共 Evidence Kernel，而不是图文专属能力。

不过，当前还存在几个关键缺口：

第一，Claim 的语义核验仍然不充分。

现在数字 100 只要在原文任意位置出现，就可能成为文章中数字 100 的词面支持；它并不保证上下文、单位、主体、统计口径和含义一致。

例如原文有：



* A 产品销量 100 万；

* B 产品销量 50 万。

  文章却把 100 万归到 B 产品。数字存在于原文，但事实仍然是错的。

需要让 Claim 至少绑定：

claim

├── subject

├── predicate

├── object

├── value

├── unit

├── time\_scope

├── evidence\_segment

├── evidence\_relation

└── semantic\_verification

对数字、时间、人物、主体和比较关系进行交叉校验。

第二，整段 8 字窗口覆盖不能当作语义真实性。

例如，一段文字直接复制原文前面几句，再接上模型编造的因果解释，仍可能因为拥有若干连续窗口而通过覆盖检查。

我的建议是：



* 词面 Claim：Java 确定性验证。

* 语义 Claim：独立模型验证。

* 因果、比较、推断 Claim：明确要求证据关系。

* 缺乏支持的评论可以保留，但必须与原文事实分开，不能伪装成事实。

  这部分做好之后，图文和视频共用事实核验能力就有了价值。

  2.2 视觉系统已经开始脱离 “段落配图库”

  新代码里有独立的 VisualSpec，也有 ArticleVisualService。

我认可封面与正文视觉分离的设计。

但这里有一个实际实现问题：

ArticleVisualService.claimIds () 目前直接返回：

return source == null ? List.of () : List.of ();

这意味着虽然视觉规格已经设计了 Claim 关联，但目前并没有真正绑定视觉表达所依据的事实。

这会让视觉层失去一个非常重要的能力：

图表和插画究竟在表达哪几条事实？

比如文章说某产品价格下降 30%，数据图表就必须绑定对应的 Claim，而不是只绑定文章段落。

另外，replace () 中用户替换了图片之后：



* 状态设为 PLANNED；

* Rights 状态变成 UNKNOWN。

  这点是正确的安全默认，但替换动作必须继续经过素材授权和文件真实性校验，不能将手动替换直接等同于可发布。

2.3 我发现了一个更大的问题：V2 Run / Task 目前有 “补记账本” 的倾向

这是这次非常重要的审查结论。

看了 ArticleAutoRunner 和 ArticleV2ProjectionService 的调用关系：

实际自动生成仍然主要通过：

ArticleAutoRunner

→ ArticleAutoContent.generate ()

→ PLAN

→ DRAFT

→ 图片检索

→ EDITORIAL REVIEW

→ QualityGate

→ ArticleV2Compiler

→ Bundle

→ Freeze

→ Publish

这是一条已经运行的生产流程。

随后 ArticleV2ProjectionService.project () 才会创建 V2 Project 和 Run。

它甚至会把这些任务全部标记为完成：

for (String stage : ArticleRunService.STAGES) {

runs.completeStage (run.getId (), stage, null, actor);

}

也就是说，当前自动图文 V2 的 Task 记录更像是对已完成流程的事后投影，而不是实际执行任务的调度账本。

需要改进

这不意味着它现在不能产文，而是意味着：



* UI 看到的任务完成时间不一定是实际任务完成时间；

* LLM 调用、图片检索、事实验证没有与对应 Task 一一对应；

* 某个阶段失败时，不能直接通过 Run Task 恢复那个阶段；

* 自动产线和未来工作台手动运行可能出现两套生命周期。

  我的建议：不要只为已有单体流程补造七条已完成任务。要让 ArticleRunService 真正成为生产执行的状态机。

  四、Vibe 视频线：这是本次最值得深入优化的部分

  我先给结论：

你的 Vibe 视频线已经有一套相当完整的创意导演和工业化生产体系。它的技术架构已经明显超出普通的 AI 视频模板填充项目，但视觉表现的一致性、创意命中率、生产成本和真实观众反馈仍有明显提升空间。

我不认为应该推倒重写。相反，你已经积累了不少有价值的技术资产。

4.1 现在的 Vibe 生产链是什么水平？

我重点看了：



* CreativeDirector

* VibeStageOrchestrator

* CreativeScenes

* CreativeReview

* NewsDirectorExecutionStage

* NewsProductionPipeline

* DagRunWorker

* RunTaskServiceImpl

* VideoSignalCheck

* CreativeFourGenresRealTest

  你的 Vibe 线目前大体是这样的：

  Vibe Video・11 Stage DAG

  实际阶段定义与执行代码

1. Brief

   新闻、数据、趋势或知识来源适配；生成脚本和知识摘要

2. Evidence Check

   证据、脚本契约、数据快照核验

3. Creative Director

   叙事语法、开场 Hook、音乐规划

4. Visual Bible

   色彩世界、视觉母题、光效、风格卡

5. Storyboard

   时间轴、动作、镜头、字幕与音乐拍点

6. Opening Render

   先制作开头试片

7. Opening Review

   先审开场，不合格就定点重拍

8. Scene Render

   剩余镜头分批、并行生成，支持通过镜头复用

9. Final Render

   合成、音乐、音效、字幕、技术检测

10. Final Review

    镜头组与整片视觉审片、针对性返工

11. Finalize

    视频、预览、脚本、分镜、审片和资产清单归档

这个设计有三个重要优点。

第一，先拍开场，再投资剩余镜头。

CreativeScenes 会先制作开头约 12 秒的试片，并对其进行审片。这个设计很好，因为开场失败时不应该继续花费全部视频制作成本。

第二，不再要求一个模型一次性生成整片画面。

你已经将任务拆成：

叙事导演 → 视觉导演 → 分镜导演 → Scene Spec → Shot Director Agent → 视觉审稿。

这让不同镜头可以有不同的表达方式，也允许失败镜头单独重拍。

第三，质量审查不再只是检查 MP4 能不能播放。

你有：



* HyperFrames 版式、布局、对比度检查；

* 视觉模型联系表审片；

* 黑屏检测；

* 冻结画面检测；

* 字幕覆盖检测；

* 音轨时长、配乐授权检查；

* 音乐拍点与实际切镜对齐；

* AIGC 元数据和可见标识。

  这里尤其值得保留 CreativeReview 的分层审片方法：单镜、镜头组、开场、整片分别检查，不让一个模型用一张稀疏的整片截图判断所有细节。

  4.2 我发现一个确切的 DAG 依赖错误

  P0・建议优先修复

  这是从 RunTaskServiceImpl.NODES 里直接确认的。

目前定义：

new NodeSpec (

VibeStageOrchestrator.EVIDENCE,

...,

List.of (VibeStageOrchestrator.BRIEF)

);

new NodeSpec(

VibeStageOrchestrator.DIRECTOR,

...,

List.of(VibeStageOrchestrator.BRIEF)

);

也就是：

BRIEF

/  &#x20;

EVIDENCE  DIRECTOR

|

VISUAL

|

STORYBOARD

但是你真正想要的应该是：

BRIEF

|

EVIDENCE

|

DIRECTOR

|

VISUAL

|

STORYBOARD

这里需要严谨地区分实际影响和代码缺陷：

当前 DagRunWorker 一次只领取一个 Run，然后按优先级依次执行就绪节点，因此现有实现通常会先完成 EVIDENCE，再执行 DIRECTOR。不能据此断言现在每次都会绕过证据闸。

真正的问题是，DAG 的声明依赖与实际业务依赖不一致。

这会影响：



* 证据任务失败后的下游失效范围；

* 重试后的执行顺序；

* 未来并行调度；

* 从阶段输出快照恢复时的上游状态选择；

* UI 对任务依赖关系的展示。

  StageOutputCache 当前按优先级取最近成功节点，而不是按显式依赖关系合并输入。因此当前串行执行依赖了隐含顺序。

建议直接改成：

new NodeSpec (

VibeStageOrchestrator.DIRECTOR,

"creative\_director",

"AGENT",

"creative.director",

List.of (

VibeStageOrchestrator.EVIDENCE

)

);

同时让阶段输出明确携带证据校验结果和通过状态。导演阶段只能消费 evidence.check 已通过的输出。

以后再增加并行分支时，使用显式 Join 节点，而不是依赖优先级碰巧先后执行。

4.3 最大的问题：创意质量不稳定，返工成本太高

这是我最担心的部分。

我发现 CreativeScenes 有：

static final int OPENING\_ROUNDS = 8;

private static final int ATTEMPTS = 12;

static final int GROUP\_ROUNDS = 2;

static final int GROUP\_SIZE = 4;

也就是说：



* 开场可以反复审片、重拍；

* 单个镜头最多进行 12 次创作尝试；

* 整片镜头组还有两轮返工。

  这些上限不是每次都会用完，成功就会提前结束。但它们仍然暴露出一个重要事实：

目前镜头生成的成功率和可重复性还不够稳定，系统在用更多返工次数解决模型产出的随机性。

我能理解你为什么不断提高尝试上限。代码注释里记录了多次数学、心理学等题材的真实测试，有些镜头即使经过多次返工，主体大小、尺度、动作和画面连续性仍然会波动。

但继续加轮数不是最好的长期方案。

我建议改变失败处理策略：

失败类型	现有做法应调整为

JSON、代码输出格式错误	定点修复，最多 1～2 次

HTML/GSAP 技术渲染错误	静态检查反馈，修复一次

Scene Spec 不符合画面目标	修改声明式结构后重新编译

视觉比例和构图不合格	允许一次有针对性的重拍

母题本身表达不成立	回到 Visual Bible 或 Storyboard 修改计划

连续两次视觉审片发现相同根因	停止重拍，升级为计划失败

尤其是最后一项：

假设题材是 “损失厌恶”，模型连续三次画出的天平都没有表达出明显的重量变化。

这时问题可能不在镜头代码，而在分镜导演没有设计出一个足以表达知识的视觉事件。

应该重新设计分镜，而不是让 Agent 第 4、5、6、7 次继续修改 HTML。

我建议默认将单镜创作预算控制在 2～3 次，只有明确可以修复且预算允许时才继续。对已经达到视觉合格标准的镜头，继续润色不应占用其他镜头的生成预算。

要优化的是单次创作命中率，而不是最大返工次数。

4.4 Scene Spec 和 Shot Agent 的职责还可以进一步清晰

这条线已经有两种画面制作方式：

Scene Spec

确定性几何图形与动作编译

Shot Agent

自由 HTML / GSAP 镜头创作

当前这两者并存是正确的，但我认为需要建立更清晰的路由规则。

视觉任务	推荐实现

数字增长、比例变化	Scene Spec

几何关系、层叠、折叠	Scene Spec

数据变化、图表动画	Scene Spec + ECharts

复杂空间构图	Shot Agent

多层光影和特殊动态场景	Shot Agent

需要不规则艺术表达的镜头	Shot Agent

超出几何引擎能力的复杂场景	图片 / 视频素材与 Agent 组合

不要让 Agent 为一个简单的长条增长动画写几十 KB HTML。

反过来，也不要强迫 Scene Spec 去模拟复杂的艺术镜头。

建议在 ShotPlan 增加真正有执行意义的实现策略：

visualMethod

implementationType

complexity

visualGoal

evidenceRefs

expectedMotion

acceptanceCriteria

fallbackStrategy

其中 visualMethod 决定画面语言，implementationType 决定执行引擎。这两个字段不应该混在一起。

4.5 视觉风格很多，不等于视频足够有吸引力

你的 CreativeDirector 已经拥有：



* 8 种叙事语法；

* 2～5 个色彩世界；

* 1～3 个视觉母题；

* 3～5 张风格、动效及视觉配方参考卡；

* 音乐拍点、镜头时长、动作和字幕计划；

* 跨镜风格连续性规则。

  这很不错。

但是我发现一个风险：这些约束写进了非常长的提示词，而且有不少是对特定知识题材积累出来的特殊经验。

例如：



* 折纸与倍增的几何规律；

* 层叠主体的宽度和厚度；

* 曲线、吊线、天平等对比关系；

* 世界色彩一致性；

* 主体至少占画面一半。

  这些规则很有价值，但不能把所有题材都按同一套视觉标准审查。

否则，系统虽然会变得越来越 “合规”，却可能越来越容易产出相似的镜头组合。

我建议将审稿规则拆成：



1. 通用视觉规则：主体可识别、动作可见、构图完整、对比度合格。

2. 叙事语法规则：mystery、dilemma、mechanism 等各有不同要求。

3. 母题规则：只检查当前片子的固定视觉主体。

4. 题材规则：数学、心理学、历史、经济和科技各自的特殊知识表达要求。

   这样既保留真实生产经验，又不会形成一份不断膨胀、互相冲突的全局 Prompt。

   4.6 你目前的 Hook 设计还不能证明能够留住观众

   我看到 CreativeDirector.NARRATIVE 增加了前 3 秒 Hook 契约：

* firstFramePromise；

* curiosityGap；

* hookText；

* specificity；

* address；

* stakes；

* curiosity；

* brevity。

  五项总分必须达到 18/25。

我认为这个设计方向正确，但有一个明显的问题：

分数由创意导演模型自己生成。

模型能给自己打 20 分，并不意味着观众真的愿意继续看。

同样，开头很震撼，也不能证明 20 秒后还会有人继续看。

你真正应该建立的是：

视频区间	要观察的问题

0～3 秒	有没有停留理由

3～10 秒	是否开始兑现开场承诺

10～30 秒	知识是否持续推进

30～60 秒	是否发生新的认知变化

结尾	是否完成揭示、呼应或讨论

建议将视觉 Hook 和真实留存分开记录：

hook\_structure\_score 是模型和 Java 的设计审查结果。

retention\_3s、retention\_5s、completion\_rate 则是平台真实反馈。

两者不能混在一个 “爆款质量分” 里。

另外，VideoSignalCheck 检测到的冻结片段目前是观感观察信号，不应该简单理解为冻结就必定失败。有些知识揭示需要短暂停留，这类情况应该交给审片规则，而不是机械地把所有静止都判错。

五、Vibe 视频线是否具备产出爆款的能力？

我把它分成三个层次看：

能力	判断

技术生产	基础较强

视觉与叙事质量控制	已有专业框架

平台传播效果	尚未验证

你当前的 Vibe 线，已经可以通过知识证据、叙事策划和视觉生产，制造出远比简单模板填充丰富的视频。

但我还不能判断它能否稳定达到你刷到的头部 Vibe 知识大赏效果。

原因是目前代码只能证明：



* 内容结构经过校验；

* 画面实际渲染成功；

* 画面有可见变化；

* 叙事和视觉经过审片；

* 音频、字幕、AIGC 等技术要求符合契约。

  它不能证明：

* 开头比竞品更有吸引力；

* 观众能理解而且愿意看完；

* 视频值得收藏或转发；

* 平台算法会给它更多推荐。

  我的判断是：你已经建立了 “专业的创意视频生产系统”，但还没有完成 “以真实观众反馈为目标的内容进化系统”。

这两者之间，差的不是更多 Agent，而是评测数据、黄金样片、账号画像和内容策略迭代。

4.7 这次还确认了一个值得肯定的改进：视频视觉检测已经有实际量化基础

VideoSignalCheck 不只是检查视频文件是否损坏。

它现在会调用 FFmpeg 检测：



* 连续黑场；

* 画面冻结；

* 冻结片段对应的镜头 ID。

  它的黑场阈值是持续 1 秒以上，98% 画面被识别为黑像素；冻结阈值是连续 2 秒以上。

我认可这种 “机器检测客观问题，视觉模型评估主观表现” 的分工。

但目前冻结片段主要作为审片参考，而不是一律阻断。建议进一步区分：



* 有明确叙事意义的停顿；

* 等待揭示的短暂悬置；

* 无意产生的长时间静止；

* Agent 没有完成动作、只交付静态插画。

  对于最后两种，应当提高审片严重程度。

  4.8 还有一个值得调整的设计：CreativeDirector 过度集中

  目前 CreativeDirector 集中负责叙事、视觉、音乐衔接、分镜、Scene Spec 规划和很多修复逻辑。

它的提示词也越来越庞大。

我建议把它从 “一个不断增加规则的超级导演” 调整成真正的创作策略组合：

CreativeDirector

|

+-- NarrativePlanner

\|      └── 叙事语法、Hook、认知揭示

|

+-- VisualDirector

\|      └── 风格、视觉世界、母题、构图

|

+-- MusicDirector

\|      └── BGM、拍点、情绪曲线

|

+-- StoryboardDirector

\|      └── 镜头、动作、时间轴、字幕

|

+-- ScenePlanner

└── Scene Spec / Shot Agent 路由

注意：这里不是要增加五个常驻 Agent。

它们可以只是 Java 中不同职责的服务和不同提示词契约。模型调用仍然由 Java 按阶段执行。

这么做的主要好处，是每个阶段有自己的输入、输出和预算。改音乐不需要重做叙事，改一个镜头不应该重新生成整份视觉圣经。

六、图文 V2：补充几个需要纠正和进一步验证的细节

这里我要补充修正前面的审查结论：

这次的 V2 并不是仅仅把旧图文的结果投影到新表。它已经真正进入旧自动产线的内容审核环节。

我重新核对了最新的 ArticleAutoContent.generate ()：

result = materialize (draft, review, source, offers, provider);

report = quality.evaluate(

result.article(), plan, source, review, title

);

compiled = compiler.compile(

evidence.url(), source, result.article(), plan, v2Options()

);

if (report.pass() && compiled.pass()) {

break;

}

而且这里有一项非常重要的升级：



* 完整原文交给 V2 编译器。

* 可以配置长度的 sourceForModel () 只负责缩减 LLM 上下文。

* 模型上下文截断不再意味着事实核验上下文也被截断。

* V2 失败可以进入定向修复。

* 自动文章最终必须同时通过原有质量检查和 V2 确定性门禁。

  这一点我认为是本次图文升级中最有价值的部分，应该保留。

不过还存在以下问题。

6.1 Claim 门禁有一个实质性漏洞

EvidenceSnapshot.coverage () 的设计意图，是检查文章段落是否有足够的原文依据。

但目前其核心判定是：

public boolean sufficient () {

return matchedWindows >= 3;

}

每个 8 字窗口单独检查是否出现在原文中，只要求累计命中三个窗口。

它没有要求覆盖率达到一定比例，也没有要求这些窗口连续。

举个例子：

文章一段 240 字，只有开头约 10～20 个字来自原文，其余全是模型自由发挥。如果三个窗口都被命中，这个覆盖检查仍然可能通过。

这不是完整的事实支持。

还有一个问题：

EvidenceSnapshot.findToken () 使用字符串包含匹配，而 ClaimExtractor 会把数字与日期拆成 Claim。

例如文章中的数字 20，可能在原文中的 120 里找到；但单位、主体和上下文不一定一致。

建议：

Claim 类别	校验方式

数字	完整数值、边界、单位、主体

日期	年、月、日及事件主体对应

引语	逐字匹配，保存原文精确位置

比较	A/B 两端和统一统计口径

因果	原文明确说明因果，或标成推断

整段覆盖	覆盖比例 + 连续覆盖 + 独立语义审核

这部分不需要模型替代 Java。Java 应负责可计算的校验，语义审核才调用模型。

6.2 视觉与事实 Claim 之间的连接尚未完成

前面提到的 ArticleVisualService.claimIds () 返回空列表，这次再次确认了。

我建议优先完成：

ArticleDocument.Block

|

+-- Claim IDs

|

+-- VisualSpec

|

+-- Claim IDs

+-- Chart Data

+-- Visual Role

+-- Source References

+-- Rights

+-- Renderer

例如一张数据图，不仅要知道它位于文章第 3 段，还必须知道它展示的是哪几个 Claim、使用了什么数据口径。

这样文章里的图片、视频里的场景、文章里的统计卡片才能共享 Evidence 和 Visual Asset。

6.3 Review 的独立性还需要加强

目前 ArticleReviewService 已经分成 FACT、EDITORIAL、PROPAGATION、HUMAN 四种审稿类型，方向很好。

但是自动投影时：



* FACT 使用确定性 V2 编译结果；

* EDITORIAL 使用旧 article-auto-content 编辑审核结果；

* 自动写入的两种审核 independent=false；

* ArticleReviewService.decision () 并没有强制要求独立审稿人；

* PROPAGATION 尚未参与最终发布准入。

  因此，虽然已经建立了独立审稿的数据结构，但目前不能把它等同于已经实现了独立的多模型审稿。

建议至少让传播审核和独立编辑复核成为真正不同的流程，且审核身份、模型版本、输入指纹都可追溯。

6.4 图文效果归因已经有雏形，但目前偏早期

新的 ArticleMetricService 已经支持：

1h / 24h / 72h / 7d

并能统计：



* 阅读量；

* 展现量；

* 点击率；

* 阅读时长；

* 完成度；

* 点赞、评论、转发；

* 关注转化。

  我认为这套设计值得保留。

但现有 refreshStrategyStats () 主要按 angleHash 分桶，而且样本达到 5 条也只是 DESCRIPTIVE\_ONLY。

建议下一步让它支持：



* 标题公式；

* 封面类型；

* 视觉风格；

* 正文骨架；

* 信息密度；

* 题材；

* 发布时间；

* 账号。

  尤其要注意，点击率应该和展现量一起分析，不能仅凭阅读量比较标题好坏。

另外，当前 ArticleMetricService.capture () 接受了非负的数字，但应补充 CTR 和完成率的取值范围、分母约束，以及 API / 导出数据的真实性和采集时间校验。

七、Topic Engine：目前最值得做成公共核心的地方

这部分我想给你一个更明确的建议。

Heron 应该从 “新闻候选池” 升级成 “主题与内容机会池”。

两者不是一回事。

一个新闻候选只是一个来源条目，而一个 Topic 可以有多个来源、多个观测信号、多个事实证据、多个产出方向。

例如：

主题：某款 AI 产品推出新功能

|

+-- 微博热榜

+-- 百度热搜

+-- 产品官网公告

+-- 科技媒体报道

+-- 用户讨论

+-- 历史技术资料

+-- 相关行业数据

然后同一个主题可产生：



* Vibe：这个功能背后的机制是什么；

* 图文：新功能对普通用户有什么影响；

* 趋势洞察：这个产品与行业变化有什么关系；

* 知识解释：实现这个功能需要哪些技术。

  这才是可复用的选题资产。

  7.1 现在的 Topic Engine 有四个确定的问题

  优先级	代码问题	影响

  P0	旧自动视频线和图文线未统一迁移	新 Topic Engine 还不是自动生产的唯一入口

  P1	评分没有真正使用 Signals	有信号数据，但选题排序未充分利用

  P1	主题快照先按 lastSeenAt 取前 N 条	可能漏掉真正高价值的主题

  P1	Reservation 未强制绑定快照决策及项目消费条件	HOLD/REJECT 等主题可能被直接认领

进一步解释一下。

问题一：评分系统存了很多信号，却没有使用。

TopicFeatureScorer.score () 的签名接收 signals，但目前计算没有真正使用这个参数。

而 TopicIngestService 已经把 HEAT 和 RANK 存进了 heron\_topic\_signal。

因此，目前你已经有热度信号的数据库模型，却还没有真正利用它来衡量热度变化速度。

我建议至少增加：

$ 
Velocity = \frac{H_t-H_{t-\Delta t}}{\Delta t}
 $

其中 $H_t$ 是同一来源、同一归一口径下的当前热度。

同时增加：



* 热度加速度；

* 排名上升速度；

* 跨来源热度一致性；

* 事件年龄；

* 证据质量变化。

  问题二：freshness 主要依赖 lastSeenAt。

现在一个老新闻只要不断被采集，也会持续获得较新的 lastSeenAt。

建议分开存储：



* firstSeenAt：首次发现；

* publishedAt：内容发布时间；

* eventAt：事件实际发生时间；

* lastSeenAt：最近观察时间。

  这样才能避免持续采集的老话题伪装成新事件。

问题三：视觉潜力、账号匹配还比较粗糙。

现在：

private static final Set VISUAL\_WORDS = ...;

double visual = visualPotential(topic.getTitle());

double account = 0.70;

这两个变量目前不适合长期做正式生产决策。

“标题包含排行榜” 不等于存在值得制作的图表；“包含价格” 也不意味着适合一条 Vibe 动画。

建议把视觉潜力提升成内容可表现性分析：



* 是否存在可信数据；

* 是否能表达前后变化；

* 是否能建立直观的视觉对比；

* 是否能构造连续动作；

* 是否需要人物或实物；

* 是否可以形成一个明确的知识揭示。

  账号匹配则应该按账号画像独立计算，不能全局固定成 0.70。

问题四：主题归一仍主要是标题归一。

TopicNormalizer.canonicalKey () 主要通过 NFKC、大小写、标点和空白归一化。

这可以解决：

“iPhone 17 发布！” 和 “iPhone 17 发布” 一类重复。

但解决不了：



* 某公司推出新模型；

* 某公司的新 AI 模型正式上线；

* 该模型开始面向用户开放。

  它们可能是同一个事件的不同表达。

建议使用：

Java 规范化

↓

实体与关键词抽取

↓

向量相似候选

↓

事件关系判定

↓

模型辅助合并建议

↓

Java 硬规则确认

不要直接让模型合并主题。所有合并都必须留有依据，且允许人工拆分。

7.2 Topic Snapshot 也需要进一步增强

你的 TopicSnapshotService 已经生成 snapshotHash，并将主题、来源、Signals 写进输入 JSON，这是很好的基础。

但迁移 SQL 已经预留：

input\_artifact\_id bigint NULL

目前代码没有真正写入这个字段。

并且 loadSignals () 现在会把池子内主题的全部信号读取进来，没有时间范围和数量上限。

随着每天多次采集、多个来源共同更新，信号数量会不断增长。

建议：



* 保存完整不可变快照 Artifact；

* 在快照中冻结输入数据；

* 记录 scorerVersion、normalizerVersion；

* Signals 按小时、天和周聚合；

* 原始 Signals 继续作为历史证据保留；

* 模型决策记录独立于确定性评分。

  这样未来修改评分算法，仍能用同一批冻结输入对比新旧算法。

  7.3 Reservation 不应该只是认领一条主题

  现有唯一键：

  topic\_id + line + account\_id + angle\_hash

这个方向是正确的。

但 TopicReservationService.claim () 目前主要校验主题是否 ACTIVE，以及产品线是否合法，并没有强制要求它属于某一份正式快照中的 ARTICLE / VIDEO 放行决策。

另外 consume () 和 release () 没有形成严格的状态 CAS 或显式行锁保护，也没有在消费时充分核对项目与认领的账号、产线和主题一致性。

我建议：

SnapshotItem

|

EditorialDecision

|

TopicReservation

|

ContentProject

|

Run

认领只能针对通过准入的主题和有效角度，消费时必须在同一事务中验证项目归属与状态。

同一个主题允许图文和视频分别使用不同角度，不应该被全局锁死；但相同账号、相同产线、相同角度的重复生产必须被拦截。

八、GitHub 上真正值得 Heron 借鉴的项目

我不建议把 GitHub 上所有热门 AI 创作项目都接进来。

你的主要技术栈是 Java、Spring、Vue、HyperFrames、GSAP、FFmpeg。最有价值的，是研究这些项目的成熟方法，再由 Heron 自己实现领域契约。

下面我按实际收益排序。

第一梯队：值得深入研究



1. ZJU-REAL/Easel

   最值得学习

   约 5.1k Stars・Apache-2.0

这是我认为最值得借鉴的整体内容运营项目。

重点研究它的：



* 账号画像与内容定位；

* 选题发现、内容策划和生产；

* 发布检查与内容日历；

* 多模态内容制作；

* 发布清单、运行记录；

* 内容表现归因。

  对 Heron 来说，最有价值的是它把内容生产、账号运营和效果反馈作为一个整体，而不是孤立地生成文章和视频。

GitHub+2

建议：重点抄工作流和领域能力，不需要复制它的 Python 或 Agent 运行环境。



1. motion-canvas/motion-canvas

   Vibe 视觉参考

   Motion Canvas 很适合研究知识动画的时间轴设计、场景组织、动画组合和实时预览。

特别适合参考：



* 一组图形如何形成一个完整知识事件；

* 场景间如何连续过渡；

* 动作如何与音频和讲解同步；

* 如何组织可复用动画组件。

  我的建议：暂时不替换 HyperFrames，先研究它的动画表达和编辑体验。 可以以后针对特定视觉类型做渲染适配器。

GitHub+1



1. ManimCommunity/manim

约 42.9k Stars・MIT

这是数学知识动画非常好的参考。

值得学习：



* 数学公式的逐步揭示；

* 图形之间的几何关系；

* 数学对象与动画动作的对应；

* 数学推导中的镜头节奏。

  不建议把整个 Manim 引入所有 Vibe 视频；可以考虑把它作为数学题材的独立渲染工作器。

GitHub



1. apache/echarts

   建议优先使用

   约 67.9k Stars・Apache-2.0

这是图文线与 Vibe 视频线都可以使用的组件。

图文：



* 数据对比图；

* 排名图；

* 趋势图；

* 时间线；

* 指标卡片。

  视频：

* 趋势变化动画；

* 数据增长；

* 排名变动；

* 多指标可视化。

  建议由 Java 负责数据校验和动画数据契约，ECharts 负责图表绘制，FFmpeg/HyperFrames 负责视频时间轴和最终合成。

GitHub+1

第二梯队：图文设计和创作流程



1. aiworkskills/wechat-article-skills

约 786 Stars

研究它如何把文章策划、正文、审核、排版、图片和发布拆成独立的交付环节。

对 Heron 的价值主要在内容工作流，不在于采用它的框架。

GitHub



1. isjiamu/gzh-design-skill

AGPL-3.0

借鉴它的主题系统、排版组件、设计令牌、视觉 QA。

但它的 AGPL 许可需要特别注意，闭源商业产品不能不做许可证评估就直接复制它的实现。

GitHub+1



1. ComfyUI

约 145k Stars・GPL-3.0

值得作为图文和 Vibe 的独立图像生成服务研究。

特别适合：



* 原创封面；

* 解释性插画；

* 角色和场景素材；

* 统一风格的系列图片。

  不建议让它成为 Heron 的核心工作流引擎，也要提前评估 GPL-3.0 相关合规要求。

GitHub+1

第三梯队：不建议全量接入，但值得研究

项目	评价	我建议的用途

Remotion	约 75.8k Stars，React 视频体系成熟	研究时间轴、批量合成、组件复用，不建议替换当前引擎

AntV G2	约 12.6k Stars，MIT	研究图形语法；第一阶段不与 ECharts 重复接入

SearXNG	约 39.8k Stars，AGPL-3.0	作为可选聚合搜索服务，不必重建现有新闻采集系统

Remotion 有自己的授权规则，不能只看到仓库开放就默认任何规模的商业使用都不需要付费。

GitHub+3

我的最终取舍是：



* Easel：学习整体内容生产和运营；

* Motion Canvas：学习知识动画表达；

* Manim：数学及精确图形表达；

* ECharts：真正接入图文和视频的数据视觉；

* ComfyUI：作为独立素材生成服务；

* wechat-article-skills：学习编辑部 SOP。

  不要再引入一整套新的 Agent 框架。 Heron 已经有 Java 调度、AgentScope 镜头 Agent、LLM 和可选 JEV 审核。现在缺的是把这些执行能力变成统一、可复用、可度量的系统。

九、其他视频线和选题来源，怎样真正发挥作用？

你现在并不只有传统新闻热点。

旧的 NewsAutoService 和 VideoLanePipelines 已经包含：

现有来源 / 产线	可以提供给 Vibe 的价值	图文可以怎么复用

DATA\_BOARD	数据变化、排行、异常	数据解读和对比文章

TREND\_INSIGHT	趋势、变化原因、未来影响	趋势分析文章

NEWS\_EXPLAINER	热点原文与多来源新闻事实	热点解析文章

KNOWLEDGE\_EXPLAINER	常青知识、专业知识包	系列知识文章

Research	调查发现和研究结果	深度专题

DataOpportunity	数据趋势和异常机会	数据驱动的专题图文

这些来源应当成为 Topic Engine 的不同输入适配器，而不是继续各自维护完全不同的候选池。

我特别建议给知识选题增加一种独立的生产策略：

热点选题 + 常青知识选题双池。

热点池

实时

跟随新事件、趋势和用户讨论，强调时效。

常青池

长期

原理、认知误区、历史知识、科学实验，可持续生产。

对于热点池，时效和热度的权重可以很高。

对于常青池，则应该更重视：



* 读者价值；

* 解释深度；

* 视觉表达空间；

* 可长期复用；

* 账号定位；

* 与已发布知识的差异。

  这样 Heron 不至于每天只能依赖热榜有没有好选题。

十、我建议的 Heron 最终架构

现在真正应该做的，不是再为图文线和 Vibe 线各增加一堆新模块。

而是建立一套真正共享的内容生产基础设施。

HERON CONTENT ENGINE

目标架构・Java 主导，领域隔离，产线可扩展

01・Source Ingestion

Hot

News

Data

Knowledge

Research

Discussion

02 · Topic Engine

主题聚合、实体、事件、来源、时间线和重复检测

Topic / TopicSource / TopicSignal / EvidenceSnapshot

03 · Opportunity Intelligence

确定性特征评分 + 账号匹配 + 内容可表现性 + 风险判断

每条主题独立计算 ARTICLE / VIDEO / KNOWLEDGE 等适配度

04 · Editorial Director

在冻结 Topic Snapshot 中选择候选，决定账号、产线、角度和读者价值

Snapshot + Decision + Reservation

快照不可变、决策可审计、认领有幂等保障

05-A · Article Pipeline

Research → Claim → Draft → Review → Visual → Assemble → Publish

今日头条图文

05-B · Vibe Pipeline

Knowledge → Narrative → Visual Bible → Storyboard → Scenes → Review → Render

Vibe 知识视频

05-C · Data Pipeline

Data Fetch → Analysis → Visual → Narrative → Delivery

数据视觉内容

05-D · Knowledge Pipeline

Knowledge Pack → Explanation → Visual → Content

常青知识内容

06 · Shared Execution Kernel

Project / Run / Task / Attempt / Event / Artifact / Stage DAG

统一幂等、租约、重试、恢复、预算和产物指纹

07 · Distribution & Feedback

平台发布、回执、文章指标、视频指标、表现归因、账号策略更新

10.1 数据库如何调整

不建议再造一张巨大的 heron\_content 万能表。

我建议分四层设计。

领域层	核心数据

Topic	Topic、TopicSource、TopicSignal、TopicSnapshot、TopicSnapshotItem、TopicReservation

Execution	Project、Run、Task、TaskAttempt、RunEvent、Artifact、ArtifactRelation

Content	ArticleDocument、ArticleClaim、ArticleVisual、VideoCreative、Storyboard、Scene、MediaAsset

Distribution	Publication、PublishAttempt、ArticleMetric、VideoMetric、StrategyStat

其中有三个关键原则。

第一，Topic 是共享主题，不是内容项目。

一条 Topic 可以有多个不同的 ArticleProject 和 VideoProject。

同一主题的不同产物应使用不同的角度、叙事、内容指纹和发布记录。

第二，Project / Run / Task 是统一执行基础设施，不是统一内容数据结构。

ArticleProject 和 VideoProject 继续保持各自的领域模型。

共享的是任务调度、幂等、租约、事件、产物和恢复能力。

第三，Evidence 和 Visual 应该成为公共服务。

例如：

文章中的数据图与视频中的动画曲线，可能使用同一个可信数据集和同一组 Claim。

它们只是不同的输出表现形式。

10.2 我特别建议改造 Run / Task 的实现

现在视频已经使用了比较完整的 RunTaskServiceImpl，包含：



* heron\_run\_task；

* heron\_task\_dependency；

* heron\_task\_attempt；

* heron\_run\_event；

* output\_snapshot；

* Lease 与恢复。

  而图文另建了一个 ArticleRunService。

我建议后者向同一套通用执行内核迁移。

同时修复以下问题：

目前问题	改造方向

自动图文事后补记所有阶段已完成	将任务真正置于执行链中，或清楚标为历史投影

Task 完成不检查 RUNNING 和租约所有者	CAS + Lease Owner + Fence Token

两个 Worker 可能同时 Lease 一个任务	条件更新或行锁

重试单个任务不使下游过期	失效所有依赖该任务输出的下游节点及 Artifact

Task 完成时 outputArtifactId 经常为空	强制要求有效输出或明确的无产物原因

Vibe 的 DAG 部分依赖优先级	改为显式依赖与输入快照

特别是 ArticleRunService.retryTask ()：目前主要重置失败任务自身，没有同步失效已经成功的下游任务。

如果以后 VERIFY 上游任务使用了新版本的 Evidence，而 REVIEW 仍沿用老版本的输出，就会出现新旧结果混合。

这属于执行一致性问题，应优先解决。

10.3 前端应该形成真正的内容控制中心

这次最新的 Vue dev 已经有：



* src/views/heron/article/work

* src/views/heron/article/studio

* src/views/heron/article/publish

* src/views/heron/article/analytics

* src/views/heron/article/eval

* src/views/heron/topic/radar

  所以前端并不是完全没做图文工作台了，这是本次确认的另一个进步。

我建议后续把这些页面与现有视频项目工作台进一步融合，形成：

内容项目列表 → 项目工作室 → Run 历史 → Task DAG → Artifact 预览 → 发布 → 表现分析。

这样用户平常不必看一堆 Agent 日志，而是可以直接看到：



* 哪个选题正在生产；

* 当前在哪个阶段；

* 为什么失败；

* 哪个模型调用失败；

* 消耗了多少预算；

* 上次通过了哪些质量检查；

* 生成了什么产物；

* 是否发布成功。

十一、下一步具体应该做什么？

我不建议你同时开展十几项重构。我会把工作分成四个批次。

Phase 1：先完成正确性修复

P0・必做

改造项	具体任务

Vibe DAG	director.main 显式依赖 evidence.check

Claim	修复 8 字窗口覆盖漏洞、数字边界和单位校验

Article Task	加入真正的租约 CAS、下游失效和任务恢复

视觉证据	将 ArticleVisual 与 Claim IDs 连接起来

Topic Reservation	强制验证快照决策，增加消费事务校验

Topic Snapshot	完整保存不可变输入 Artifact

自动发布	保留原来发布回执和未知状态保护

这一批完成后，应该能证明：每份内容的来源、输入、事实检查、模型调用、产物及发布结果都可以追溯。

Phase 2：统一 Topic Engine

P1・核心架构改造

我建议按以下顺序：



1. 先给已有 Hot、RSS、Knowledge、DataOpportunity 等采集器增加 Topic Adapter。

2. 保留旧 heron\_news\_candidate，通过适配器迁移，不要一次性删旧表。

3. 让 NewsAutoService 从新 Topic Snapshot 消费候选。

4. 让 ArticleAutoRunner 也从同一套 Snapshot 消费候选。

5. 增加按账号、按产线的主题适配度和角度决策。

6. 统一 Reservation 与 Project 创建事务。

   特别注意：同一个主题可以进入 VIDEO 和 ARTICLE 两条路线，不建议让一个全局的 decision=ARTICLE/VIDEO 决定这个主题只能走一条线。

建议改成独立的产线适配度：

{

"topicId": "10001",

"lineFitness": {

"ARTICLE": {

"score": 0.86,

"decision": "ELIGIBLE",

"angle": "用户实际影响"

},

"VIDEO": {

"score": 0.93,

"decision": "ELIGIBLE",

"angle": "机制可视化"

}

}

}

这只是目标数据契约示例，不是现有接口。

Phase 3：专门提升 Vibe 创意质量

P1・内容竞争力

我建议按这个顺序优化：



* 开场 3 秒独立评测；

* Visual Bible 与题材的匹配；

* Scene Spec / Shot Agent 自动路由；

* 镜头动作表达；

* 画面与事实一一对应；

* 返工次数、单镜成功率和模型成本控制；

* Golden 视频库与视觉回归。

  尤其是 Golden 视频库。

不要只保存生成成功的视频，还应该保存：



* 题材；

* 叙事语法；

* 视觉风格；

* 分镜；

* 音乐；

* 生成成本；

* 审片问题；

* 最终结果；

* 发布后的真实表现。

  以后每次改 Prompt、Scene Spec 或视觉规则，都要使用同样的输入进行回归比较。

  Phase 4：真正建立爆款学习闭环

  长期竞争力

  图文与视频应该分别学习，各自保留符合其平台特点的指标。

  视频表现

  3 秒留存

开头有没有停留理由

5 秒留存

有没有兑现开场承诺

完播率

叙事和节奏是否成立

收藏、分享

内容是否值得传播

图文表现

点击率

标题与封面吸引力

平均阅读时长

正文内容吸引力

完成度

文章结构和信息密度

收藏、转发

实际使用与传播价值

共同反馈

按账号、题材、选题来源、表达角度、发布时间和视觉策略进行分组分析。样本不足时，只形成假设，不自动改变正式生产策略。

我建议沿用你视频归因里已经采用的中位数、样本等级、离群值和稳定性检查。图文可以单独采用自己的指标口径。

十二、我的最终架构评分

这不是行业排名，也不是爆款预测，而是对目前静态代码架构成熟度的判断。

领域	架构成熟度	核心短板

图文生产	较高	Claim 语义、执行状态、视觉绑定

Vibe 创意	较高	镜头命中率、成本、观众反馈

视频质量控制	较高	部分视觉规则需要校准

Topic Engine	中等	未统一接入自动产线，评分不充分

统一执行引擎	中等偏高	Article 与 Video 生命周期不统一

运营与表现归因	中等	图文表现回流尚不成熟

我认为现在不应该做的事情



1. 不要再增加 Agent 数量。

目前模型调用已经覆盖策划、写作、创意导演、镜头制作、审片等岗位。先提高它们之间的契约和执行质量。



1. 不要推翻 HyperFrames 和 FFmpeg。

你已经有完整的渲染、素材、时间轴、AIGC 和质量检测基础。Remotion、Motion Canvas、Manim 可以作为特定任务的可选渲染能力，而不是为了新技术而整体替换现有链路。



1. 不要让 Topic Engine 只成为一个新的选题管理页面。

它应该成为自动生产和人工选题共用的决策入口。



1. 不要把 AI 自评分数当成真实传播效果。

最终要让平台数据说话。

十三、最后给你的明确建议

如果我是这个项目的架构负责人，我不会让你现在再去建第三条、第四条、第五条生产线。

我会把下一轮工程重点定为：

Heron 下一阶段工程重点

第一优先：Topic Engine 接管两条自动产线。

第二优先：统一 Article / Vibe 的 Run、Task、Artifact 执行底座。

第三优先：修复 Claim 和 DAG 依赖等正确性问题。

第四优先：建立 Vibe Golden 样片与真实观众表现评测。

第五优先：提高原创图文视觉、视频视觉的表达质量。

我的核心判断是：

你的 Heron 现在最缺的已经不是更多模型、更多仓库或更多模板。

它需要形成一条完整的循环：

发现真正值得讲的主题 → 找到可靠证据 → 确定最适合的表达方式 → 生产高质量内容 → 通过技术与编辑检查 → 发布 → 收集真实反馈 → 改进账号策略和下一次创作。

这样它才会从一个 AI 内容生成项目，逐步成为真正具备自主选题、内容创作、发布和学习能力的内容生产平台。

本次审查基于 2026 年 12 月 4 日读取的 Backend b89f6ed 和 UI f319961。 我核对了主要 Java 实现、SQL 迁移、提示词、真实模型测试源码、渲染测试源码和前端模块，但没有在你的本地环境执行 Maven 全套测试，也没有实际连接头条、抖音账号测量发布后的播放与阅读表现。因此，关于代码结构和实现缺陷的判断有源码依据；关于能否成为爆款，仍需要真实发布样本才能验证。

我认为最合理的下一项工程任务，是以这次 Review 为基线，正式制定并实施 Topic Engine + Article/Vibe 统一执行架构 V3，先修 P0，再按迁移顺序逐步接入两条自动产线，而不是继续叠加新框架。