Heron 最新 dev 架构 Review：我的结论
建议：先继续完成 V3，不要马上铺开 V4。 你现在已经有了比较完整的内容生产底座，但距离“稳定产出高质量内容，并且能根据发布表现持续变好”还有一段距离。下一步的重点不是再增加 Agent、工作流框架或几十种模板，而是把 V3 的安全门禁、选题决策、产线分发和真实效果验证做扎实。

本次按 2026 年 12 月 7 日 的 GitHub dev 分支检查：
仓库	当前提交	提交说明
heron	1379ccbd	内容引擎 V3，图文与 Vibe 共享执行链路
heron-ui	1e6c0ca8	Topic 决策、共享执行视图与图文 V3 页面

相比 12 月 4 日的版本，这次最重要的进步是：图文正式进入共享 Run/DAG，不再只是生成结束后补任务记录；Topic 有了快照、按产品线和账号冻结的 Decision、Reservation；Vibe 也有了明确版本化的执行计划。整体方向是正确的。

但是，我发现了几个不应该带入生产的缺口，尤其是图文自动发布门禁和 Topic 产品线分发。它们比新增生成能力更重要。
一、先看整体成熟度
这是基于代码结构的架构评估，不是实际内容效果评分，也不是测试通过率。
领域	当前判断	主要原因
Java 执行内核	基本成形	Run、Task、Attempt、Dependency、租约、重试、事件已有统一方向
图文生产	有较好基础，尚未闭环	证据、Claim、视觉和独立审稿已接入，但自动发布有门禁缺口
Vibe 视频生产	创作架构较完整	导演、视觉 Bible、分镜、开场试片、镜头渲染和审片都有设计
Topic 选题池	从 CRUD 进入决策阶段	快照和 Decision 已落地，但多产线适配与评分仍不成熟
多产线协同	还不完整	Topic→Vibe 目前固定映射到 NEWS_EXPLAINER
前端工作台	基础不错	DAG 和图文工作台已接入，但 Topic 的 Vibe 启动入口尚未接通
爆款反馈闭环	尚未形成	有指标记录和归因结构，但没有充分的真实平台数据反馈来校准生成策略

对你最关心的两个问题，我的判断是：

图文线： 已经具备生产结构化、可追溯图文的基础，但还不能认定能稳定产出爆款图文。现在更需要解决标题与封面点击率、内容差异化、视觉表达和真实发布门禁。

Vibe 视频线： 已经有比较强的创意生产管线，具备做出好看视频的技术条件，但不能据此证明能做出爆款。当前缺少足够的真实发布数据，证明它的开头、叙事、视觉和节奏能带来更高留存与完播。

二、V3 必须先修的几个问题
P0：Topic 图文自动发布没有强制检查当前版本的 QualityDecision
这是我认为最需要优先修的地方。

ArticleV3StageService.assemble() 会计算：
ArticleReviewService.QualityDecision decision = reviews.decision(versionId);


它能得到 publishAllowed，图文发布工作台的 Prepare 流程也明确要求 PUBLISH_READY。

但 Topic 自动生产走的是另一条路径：
ArticleAutoRunner.reconcileTopic()
    → TopicArticleConsumer.state()
    → ArticleAutoRunner.publish()
    → sandbox.run()
    → liveAllowed()
    → worker.invoke()


我检查了 ArticleAutoRunner.publish()：真实发布判断主要依赖：
- 是否打开 live 发布开关；
- 当前来源是否在准入列表；
- 是否积累了足够的历史沙箱审核通过记录；
- 账号发布配置是否有效。
它没有在真实发布前重新读取当前 V3 版本的 QualityDecision.publishAllowed。

这意味着：如果该账号和来源已经积累了足够的历史沙箱通过记录，新生成的 V3 文章即使仍处于 NEEDS_REVIEW，也可能绕过独立发布工作台的 Prepare 门禁，进入旧的自动发布路径。

生产配置目前把 Topic 消费模式留在 LEGACY，所以这条新路径并没有默认自动切入；但不能把配置关闭当成代码安全保证。

修改建议：

把所有图文发布入口收敛到一个 ArticlePublishAdmissionService：
QualityDecision
    + 当前版本 SHA
    + Claim / Evidence 审计
    + 视觉素材许可
    + 账号发布策略
    + 当前版本审核状态
        ↓
PublishAdmission
        ↓
允许 / 拒绝 / 需要人工审核


手工发布、自动发布、Topic 发布必须调用同一个服务。不能让 ArticleAutoRunner 自己再实现一套发布判断。

至少补一个反例测试：即使此前已有三篇沙箱审核通过的文章，只要当前 V3 版本 publishAllowed=false，就绝不能调用真实发布 Worker。
P0：独立审稿标记目前可以由前端提交
另一个安全边界问题在 ArticleStudioController 和 ArticleReviewService。

前端审稿表单暴露了：
- reviewerIdentity
- independent
- decision
后端 ArticleReviewService.submit() 直接接收请求中的 independent 和 reviewerIdentity，没有从登录身份、稿件作者身份或审稿人身份关系中验证独立性。

而 ArticleReviewService.decision() 会使用最新的 FACT、EDITORIAL 记录，并把 independent=true 作为是否满足独立审稿要求的依据。

这就使得“独立审稿”目前更像一个可写入的标记，而不是可信的身份事实。

建议改为服务端判断：
- 审稿人身份从登录用户取得，不允许任意填写身份字符串作为可信身份。
- 是否独立由服务端根据作者、审稿人和审核策略判断。
- 模型审稿的独立性由服务端记录模型身份、模型配置和 Prompt 版本。
- 前端不允许直接决定 independent=true。
否则，即使 V3 把自动审稿接进来了，人工接口仍可能成为绕过门禁的入口。
P1：Topic 快照计算了 Top-N，但最终没有真正截断
在 TopicSnapshotService.create() 里面：
1. 根据请求和配置计算了 size。
2. 用 scanLimit 扫描候选池。
3. 对扫描池评分。
4. 排序后写入 Snapshot。
问题在第 4 步：代码对整个 pool 执行 insertItem()，没有在排序后再 .limit(size)。

所以调用：
createSnapshot({ limit: 20 })


并不保证最终快照只包含 20 条。当前实际快照项数可能是整个扫描池的数量。

这会让 UI 上的快照项膨胀，也会影响后续 Decision 和候选调度。

正确做法：
扫描候选池（有上限）
    → 特征计算
    → 风险过滤
    → 全池排序
    → Top-N 截断
    → 冻结 Snapshot


同时保留 candidateCount、excludedCount 和每条候选的排除原因，便于之后判断哪些选题被淘汰。
P1：人工改判后的 Snapshot 输入 JSON 与快照条目不一致
TopicSnapshotService.manualDecision() 会复制旧快照的 inputJson，但同时修改复制后的 SnapshotItem 的 decision、angle 和 rejectCode。

也就是说：
- 数据库 SnapshotItem 里是人工改判后的决策；
- inputJson 里仍是父快照的原始内容；
- snapshotHash 是另行拼接的哈希，并不是对修改后的完整有效输入计算的哈希。
因此，新快照并不能单靠自己的 inputJson 还原最终生效的决策。

应该把人工改判作为一个新的规范化输入对象：包含父快照哈希、人工决策、操作者、理由、修改后的所有条目，然后对它实际序列化后的内容计算 SHA-256。

这不是 UI 展示问题，而是审计和回放问题。
P1：Topic→图文和 Topic→Vibe 的产品线约束不完整
后端有两个入口：
- /heron/topics/decisions/{id}/article-runs
- /heron/topics/decisions/{id}/vibe-runs
但我检查到 TopicArticleLaunchService.launch() 虽然调用 requireEligible()，没有明确检查 decision.line 必须是 ARTICLE。

Vibe 的 TopicVibeLaunchService 则明确检查了 VIDEO。

这导致后端的 Article 启动服务缺少应有的产品线边界，不能只靠前端传对参数。

必须在后端做到：
ARTICLE endpoint → decision.line == ARTICLE
VIBE endpoint    → decision.line == VIDEO


两边都要做服务器端验证，不能只在 Vue 上隐藏按钮。
P1：Vibe 的 Topic 启动入口，后端有，前端没有真正接通
这个问题在新 UI 里非常明显。

后端 TopicController 已有：
POST /heron/topics/decisions/{id}/vibe-runs


但 heron-ui 的 src/api/heron/topic/index.ts 目前只有 launchArticleFromDecision()，没有 launchVibeFromDecision()。

Topic 雷达的表格操作也是统一显示“启动图文 V3”，提交时总是调用图文 API。没有根据 row.line 分流的 Vibe 启动按钮。

因此，后端虽然加了 Topic→Vibe 接口，但目前前端没有提供完整的 Topic→Vibe 操作路径。

建议按 Decision 的 line 来决定动作，而不是给所有 ELIGIBLE 决策展示同一个启动按钮。
P1：Vibe Topic 入口把所有 VIDEO 都变成 NEWS_EXPLAINER
这个是我认为 Topic 与现有视频产线整合时最大的架构问题。

TopicVibeLaunchService.launch() 里直接创建：
new EditorialSelection(
    EditorialSelection.NEWS_EXPLAINER,
    candidate.getId(),
    ...
)


所以无论 Topic 决策来自什么主题，启动后都会进入 NEWS_EXPLAINER。

但你现有视频内容能力并不只有新闻解释，还包括：
- NEWS_EXPLAINER：新闻事件解释。
- DATA_BOARD：数据看板和数据故事。
- TREND_INSIGHT：趋势变化和洞察。
- KNOWLEDGE_EXPLAINER：知识点讲解。
这些产线的素材和叙事逻辑完全不同。比如一个主题如果有同口径的历史数据，应该优先进入 DATA_BOARD 或 TREND_INSIGHT，而不是强行变成新闻解释。

我建议把三个概念彻底拆开：
概念	决定什么	例子
SourceType	依据来自哪里	RSS、热榜、数据集、知识包
ContentLine	内容采用哪种编辑逻辑	NEWS、DATA、TREND、KNOWLEDGE
FormatProfile	成品以什么形式表现	Vibe 无旁白竖屏、口播讲解、横屏动画

Vibe 不应该成为一种新的内容来源，也不应该把其他产线都改成 NEWS_EXPLAINER。它应该是一种可以被不同内容线调用的创作和表现方式。

这是 V4 值得做的架构演进，但在 V3 阶段先完成正确的路由契约和现有线路接入即可。
P1：Topic 的评分还没有真正做到“每条产线分别评估”
TopicFeatureScorer 已经使用了热度、增长、来源广度、证据覆盖、视觉潜力等特征，比旧版只看标题和更新时间强不少。

不过还有两个问题：

第一，accountFit 目前是固定的 0.70，并不是真正根据账号画像、受众、内容定位计算的适配度。

第二，TopicDecisionService.decisionFor() 对 ARTICLE 和 VIDEO 的处理，允许一个被判为 ARTICLE 的 SnapshotItem 也生成 VIDEO 的 ELIGIBLE Decision，反过来也一样。

这意味着现在的评分实际上仍是一个综合主题分，再通过 Decision 转成不同产品线的资格，而不是两个独立的产品线评分。

建议升级为：
Topic
 ├─ articleFitness
 │    ├─ 时效与信息价值
 │    ├─ 来源可信度
 │    ├─ 读者需求
 │    └─ 文章独特角度
 │
 ├─ vibeFitness
 │    ├─ 视觉可表现性
 │    ├─ 反直觉程度
 │    ├─ 叙事冲突
 │    ├─ 知识价值
 │    └─ 画面可实现性
 │
 ├─ dataFitness
 │    ├─ 数据是否完整
 │    ├─ 时间序列是否成立
 │    └─ 是否有值得讲的变化
 │
 └─ trendFitness
      ├─ 增长速度
      ├─ 增长加速度
      ├─ 多来源验证
      └─ 趋势持续性


同一个 Topic 可以同时具备 ARTICLE 和 VIDEO 资格，但必须有不同的角度、读者承诺和内容价值，不能只是把一个选题重复生成两遍。

三、图文线：能不能产出爆款图文？
我认为你现在的图文线已经从简单的“抓文章→模型改写→打包”进步到了比较正规的生产系统。
已经做对的部分
1. 证据体系有实质进步。

ArticleV2Compiler、EvidenceSnapshot、ClaimExtractor、ClaimVerifier 和 ClaimLedger 已经把文章里的事实主张与原始来源建立了联系。

而且，V3 的 ArticleV3StageService.research() 会把抓取到的原始 HTML 保存为 RAW_SOURCE，后续生成阶段从冻结的原始来源读取内容，不再重新依赖实时网页。这是正确的设计。

2. 图文视觉开始从“找图”转向“先定义视觉作用”。

ArticleVisualService 能够区分 COVER、INLINE 和不同的视觉决策，也已经能把 Claim 关联到对应段落。DATA_CARD 没有事实 Claim 时会拒绝通过。

这比简单地把几张网络图片插到文章中好得多。

3. 文章质量审查开始独立于写稿过程。

ArticleQualityReviewService 会用不同于作者模型的审稿模型做语义复核，不能把模型调用失败伪装成 PASS。

ArticleReviewService 将 FACT、EDITORIAL、PROPAGATION 和 HUMAN 分开记录，这种审稿域划分是合理的。

4. V3 的生产流程开始真正任务化。

目前图文 V3 采用：
research.fetch
    ↓
content.generate
    ↓
bundle.assemble


每一步有真实的 RunTask，不再是文章生成完毕后才补几条成功记录。
仍然不足的地方
1. Claim 审核存在静默截断。

ArticleQualityReviewService.limitedClaims() 最多取配置数量的 Claim，默认值是 40。
claims.stream()
    .filter(...)
    .limit(limit)
    .toList();


但是它没有在超过 40 条时把稿件标记为“部分事实尚未审核”。

例如，一篇文章抽取出 60 个 Claim，语义审稿只处理前 40 个，剩余 20 个没有进入独立审稿结果。只要已审核的部分全部通过，factPass() 就有可能返回 true。

建议二选一：
- 超过审核预算就切片，多轮覆盖全部事实 Claim。
- 或者直接返回 PARTIAL_REVIEW，禁止自动发布。
绝不能让未审核的 Claim 因为被 limit() 排除，就被当成通过。

此外，语义复核现在送入的是有限长度的正文和 Claim 证据引用。建议把每个 Claim 对应的完整证据段、前后语境、数字单位及来源信息一并提供给审稿器，而不是仅提供一段截断文本和引用片段。

2. V3 的三阶段还是比较粗。

content.generate 内部仍然包含策划、写稿、质量门禁、Claim 编译、视觉和审稿等工作。

这意味着如果写稿已经成功，但后面的独立审稿失败，重跑这个大节点可能又要重复一部分前面的模型调用。

不过，这并不代表你现在就必须拆成七个阶段。

我支持先保留三个真实节点，验证：
- 原始来源冻结是否可靠。
- 生成结果是否能按 SHA 恢复。
- 组装是否幂等。
- 失败重试是否会产生重复版本或产物。
等这些通过后，再拆 PLAN、DRAFT、VERIFY、VISUAL、REVIEW、ASSEMBLE。

3. 内容策略仍然缺少真正的头条编辑能力。

现在的系统有证据和质量审稿，但一篇文章要获得高阅读量，不仅需要正确，还需要：
- 选题与目标读者的关系；
- 标题是否让人愿意点击；
- 开头是否迅速给出冲突或价值；
- 正文是否有自己的分析，而不是重复来源；
- 封面是否能传达文章最有价值的信息；
- 文章是否值得收藏、转发或讨论。
你现在的 ArticlePlan 和 VoiceProfile 是基础，但还没有把这些能力变成可测试、可学习的编辑策略。

4. 视觉能力还需要明显增强。

现在视觉槽位、许可状态、素材和 Claim 关联已经存在，但真正有信息密度的文章还需要：
- 数据对比图；
- 时间线；
- 流程图；
- 多组对比卡；
- 关键数据摘要；
- 有来源的图注；
- 有信息价值的封面。
我建议把 ECharts 接入图文视觉渲染和 HyperFrames，复用同一套数据图表描述，而不是给图文和视频分别开发两套数据图表系统。

5. 指标系统有了，但还没有形成真正的学习闭环。

ArticleMetricService 已经支持 1h / 24h / 72h / 7d 指标窗口，也能生成分位数统计。

但是目前它接受 API、导出或人工录入，并不等于已经自动采集到今日头条的真实指标。

另外，统计只看 24 小时 views、completion 等字段，样本少于 5 也明确标记为不足。这个做法是稳妥的，但不足以指导模型自动改变写作策略。
我的图文线目标
图文 V4 应该做到：
选题
  ↓
读者和内容价值判断
  ↓
编辑角度与标题候选
  ↓
事实资料冻结
  ↓
文章结构
  ↓
正文生成
  ↓
事实审核
  ↓
视觉规划与素材
  ↓
排版与预览
  ↓
独立审稿
  ↓
发布门禁
  ↓
发布与指标回收


重点不是多调几次模型，而是让标题、封面、文章内容、数据图和发布表现彼此关联。

四、Vibe 视频线：能不能产出爆款视频？
你的 Vibe 视频架构其实是当前 Heron 最值得保留和继续打磨的部分。
已经比较成熟的地方
当前 VibeStageOrchestrator 的 11 个阶段是：
BRIEF
  ↓
EVIDENCE
  ↓
DIRECTOR
  ↓
VISUAL
  ↓
STORYBOARD
  ↓
OPENING_RENDER
  ↓
OPENING_REVIEW
  ↓
SCENE_RENDER
  ↓
FINAL_RENDER
  ↓
FINAL_REVIEW
  ↓
FINALIZE


其中值得肯定的设计：
- 导演先选择八种叙事语法，而不是直接套固定模板；
- Visual Bible 先定义色彩世界、视觉母题和技法；
- 分镜不再简单对应事实条数；
- 先做开场试片，再决定是否继续整片；
- 镜头单独渲染、审查和替换；
- 整片做联系表和视觉复核；
- HyperFrames 与 FFmpeg 负责画面合成、音频和技术检查；
- Run 有阶段产物、输入输出快照和失败记录。
这不是简单的“模板填文字”，而是已经具备创意制作系统的形态。
目前最大的不足
1. 自己给 Hook 打 18/25 分，不代表观众会留下来。

CreativeDirector 让模型给 Hook 的 specificity、address、stakes、curiosity、brevity 五项打分，总分达到 18 才通过。

这能减少明显空洞的开场，但它仍然是模型自评。

实际平台留存要看观众行为。真正需要知道的是：
- 前 3 秒有多少人离开；
- 前 5 秒留存如何；
- 开场试片承诺的悬念是否兑现；
- 观众在哪个时间点开始退出；
- 哪一段最容易被重播；
- 是否引发收藏、评论和转发。
下一步需要用真实视频表现校准 Hook，而不是继续把提示词里的分数门槛提高。

2. 镜头返工预算太高。

现在的 CreativeScenes：
参数	当前值
单镜头最大尝试	12 次
开场返工轮数	8 轮
整片镜头组返工	2 轮
镜头分组大小	4

虽然它们都有提前成功退出机制，但这些上限反映了目前生成稳定性仍有问题。

我不建议继续增加次数。更合理的处理是：
第一轮：生成镜头
    ↓
第二轮：按审稿意见定点修复
    ↓
仍然失败：重新规划该镜头
    ↓
仍然失败：使用可控的降级画法或人工处理


对于单个镜头，通常最多让模型做两到三轮有意义的修复，再失败就应该改变表达策略，而不是继续让模型随机重画。

3. 视觉审片和真正的观众理解不是一回事。

现在有很多视觉检查，例如：
- 视觉事件；
- 构图；
- 连续性；
- 节奏；
- 主体大小；
- 画面变化；
- 音画同步。
这些都很好。

但还缺少一个比技术视觉审核更重要的问题：

遮住字幕，让一个第一次看到视频的人看画面，能不能理解这个知识点正在发生什么？

我非常建议你借鉴 HeyChengC/vibe-knowledge-film 的讲解设计方法：
- 每个概念先找一个观众认得的具体形象；
- 画面里的动词必须真的发生；
- 画面不能只是给字幕做装饰；
- 每一镜都能回答“这是什么、它在干什么、观众明白了什么”；
- 开头 30 秒先做扎实，再铺全片。
这比单纯增加动画效果更重要。

4. 视觉类型仍然需要更多真实素材与表现方式。

当前代码生成的几何场景、动画组件和视觉母题已经比较丰富，但不同题材并不适合总用类似的图形表达。

我建议把镜头的表现手段扩展为可路由的 Renderer：
Renderer	适合内容
Vector / SVG	机制、对比、流程、知识结构
Data Chart	数据、趋势、变化
2D Character	人物行为、心理机制、故事
Illustration	自然、历史、复杂知识意象
3D / Isometric	空间结构、机械、微观和宏观
Kinetic Typography	观点、文字、语言和节奏
Footage	真实事件、地点、历史场景素材

不是每个镜头都要生图，也不是每个镜头都要代码画图。由导演根据内容选择表现方式。

5. 60–90 秒、竖屏现在更像固定输出契约，而不是完整的产品线能力。

CreativeDirector 中目前只允许 vertical-60-90s。

作为默认规格没有问题，但如果你未来要做多种 Vibe 视频，应该逐步把时长、画幅、音频模式和叙事形态放进独立的 FormatProfile。

你的默认无旁白竖屏配置可以继续保留，不需要为了支持其他类型就改变默认值。

6. 还没有真实表现数据证明这套视频管线已经做好了。

当前 NewsMetricServiceImpl 可以录入 plays、completionRate、fiveSecondRetention、likes、comments、shares，并做归因分析。

但它是指标记录与分析服务，不等于已经接入平台自动回收表现数据。

同样，CreativeFourGenresRealTest 是真实模型测试入口，CreativeRenderSmokeTest 是渲染烟测。它们不能替代真实内容发布后的留存和完播数据。

仓库 README 也仍明确写着：完整的 11 阶段成片还待验收，生产默认不启用。

所以我的判断是：架构具备制作高质量 Vibe 视频的能力，但现在还不能宣称它能稳定产出爆款视频。

五、选题池应该怎么升级？
我认为 Topic Engine 是 Heron 下一阶段非常值得投入的核心能力。

目前它从简单候选池逐渐发展成：
Topic
  ↓
TopicSource / TopicSignal
  ↓
TopicSnapshot
  ↓
TopicDecision
  ↓
TopicReservation
  ↓
Article / Vibe Project


这是正确方向，但还需要让选题池真正理解“这条主题适合做什么”。
我建议的选题架构
第一层：多来源采集

热榜、RSS、新闻、搜索、数据集、趋势、知识包、用户讨论

Source Adapters

保留来源 ID、URL、时间、原始热度、证据和许可信息

Topic Cluster

同一事件聚合、相似主题去重、实体与事件关系

Signal & Evidence

热度、增长速度、增长加速度、来源广度、证据质量、饱和度

Topic Snapshot

冻结输入、评分版本、信号窗口和 SHA-256

Line Fitness：分别评估适合哪条线
ARTICLE
读者需求、信息价值、标题潜力
VIBE VIDEO
视觉化、叙事冲突、知识揭示
DATA BOARD
数据完整性、指标差异、可视化
TREND / KNOWLEDGE
趋势证据或知识包完整性


Editorial Director

从高分候选中选择角度、受众、承诺、Hook 和内容路线

Decision → Reservation → Project → Shared Run

发布 → 指标回收 → 学习

把真实表现反馈到账号画像和选题评分，而不是直接自动改提示词


这里有一个很重要的设计原则：

Java 先筛选，模型做编辑判断。

不要把几百条 Topic 全部扔给模型做昂贵分析。先用 Java 确定性规则和评分过滤出 Top 20 左右，再让模型作为总编辑，判断哪些主题值得讲、适合什么账号、适合哪条线。

输出一个冻结的 Editorial Decision：
{
  "line": "VIDEO",
  "accountId": "douyin-main",
  "angle": "真正要讲的独特角度",
  "audience": "目标受众",
  "readerPromise": "观众看完能明白什么",
  "hookOptions": [],
  "visualPotential": 0.88,
  "riskFlags": [],
  "reason": "为什么值得生产"
}


这里的模型输出必须经过格式、来源和业务规则校验。模型不能自己补造热度、证据或风险判断。

另外，选题池要保存的不是简单的标题，而是完整的来源证据和信号历史。未来复盘时，你才能知道一篇爆款究竟是因为主题本身、角度、表达还是账号受众。

六、值得借鉴的 GitHub 项目
下面的 Stars 是我通过 GitHub API 查看时的快照，约为 2026 年 12 月 7 日。Stars 只能说明项目受欢迎程度，不代表已经验证适合 Heron。
最值得研究的项目










ZJU-REAL/Easel

优先研究
 约 5.2k Stars · Apache-2.0
它覆盖发现、策划、创作、发布、归因五个环节，README 也列出了今日头条在内的多个平台。

借鉴： 账号画像、热点雷达、内容日历、平台适配、发布审查、表现归因。不要把它的 Python/OpenClaw 运行时整体搬到 Heron。













HeyChengC/vibe-knowledge-film

约 1.8k Stars · License 未明确声明

借鉴： 讲解设计。先找知识的视觉形象，再写文案和分镜；画面里的动词必须真的发生；用“这是什么、它在干什么、观众明白了什么”检查每镜。

这是我认为最值得用于改善 Heron Vibe 画面质量的参考之一。不要在未核实授权前直接复制它的代码。













andyhuo520/vibe-knowledge

约 1.1k Stars · MIT

借鉴： 风格体系和素材组织。它有 44 套风格参考，适合研究不同主题怎样选择色彩、字体、镜头语言与素材。

Heron 已经有 creative-knowledge、风格配方和组件库，我不建议再复制 44 套模板进来。应该提取可复用的技法、资产和设计约束。













apache/echarts

约 67.9k Stars · Apache-2.0

建议实际使用。 将文章中的统计数据、趋势和对比生成 SVG/Canvas 图表，也可以把图表作为素材交给 HyperFrames 动画化。

不需要再建立一个新的图表引擎。













ManimCommunity/manim

约 43.6k Stars · MIT

建议作为专用 Renderer 参考。 特别适合数学、物理、公式推演、空间关系，不应取代 HyperFrames。













motion-canvas/motion-canvas

约 20.8k Stars · MIT

借鉴： 时间轴驱动、动画状态和代码可视化。可以作为另一种专业动画 Renderer 的研究对象，但当前不值得替换 HyperFrames。













ComfyUI

约 150k Stars · GPL-3.0

可作为可选图片生成服务。 比如复杂封面、角色、背景和插画。不要把它变成 Heron 的主流程依赖，注意 GPU 部署和 GPL-3.0 的使用边界。



图文排版和内容流程项目
项目	Stars / License	建议用途
isjiamu/gzh-design-skill	约 4.6k / 未明确声明	借鉴 Markdown→HTML 设计、主题系统和排版审查；不是今日头条专用发布器
aiworkskills/wechat-article-skills	约 791 / Apache-2.0	借鉴选题、写稿、审稿、排版、配图的作业流程；它面向微信公众号，平台适配不能直接照搬

我不会建议你现在引入 Remotion 替换 HyperFrames。 它虽然约有 78k Stars，但主要是 React 视频组合体系，和你目前 Java + Vue + HyperFrames 的技术路线重复，而且有单独的商业授权条件需要评估。

我也不建议把 GitHub 项目里的完整 Skill 运行时全部搬进 Java。你需要的是吸收它们的视觉技法、内容流程、工具能力和质量标准，继续由 Java 统一编排。

七、V3 还要继续做什么？V4 应该做什么？
我的版本裁决是：

继续 V3
 先完成正确性、产线接通和真实内容验收。
现在就开 V4 做大规模重构，我认为太早。
V3.1：先把正确性和安全性补完
优先完成：
1. 图文自动发布强制检查当前 QualityDecision.publishAllowed。
2. 独立审稿由服务端判定，不能由前端勾选。
3. Topic Article 和 Vibe 启动服务都检查 Decision 的 line。
4. 修复 Snapshot 的 Top-N 截断。
5. 修复人工改判 Snapshot 的 inputJson 和哈希。
6. 补齐 Topic→Vibe 的 Vue API 和页面入口。
7. Vibe 的 TopicVibeLaunchService 不再固定走 NEWS_EXPLAINER。
8. 语义审稿超过 40 个 Claim 时不能静默跳过。
9. 检查 VibeRunPlanProvider 对 vibe-dag/1 和 vibe-dag/2 是否真正使用不同的节点依赖定义。当前代码对旧版返回的节点列表仍是新版结构，linkDependencies() 又只会补边，不会清除旧边；存在旧 Run 被添加新依赖的风险。
V3.2：把选题池真正接入现有产线
我建议先通过现有入口迁移，不要重写所有候选采集器。

逐步把旧有：
- 新闻候选；
- RSS；
- 热榜；
- 数据机会；
- 趋势素材；
- 知识包；
变成 Topic Source Adapter。

然后按每条产线的资格进行分发。没数据、证据不完整、无法视觉化的主题就 HOLD，不要硬生成。

旧池子和旧的 NewsAutoService 不应该立刻删除，等 Topic 入口连续稳定工作后再退役。
V3.3：做真正的内容验收
这一阶段需要的不是更多代码，而是拿真实选题做端到端生产。

图文验收：

至少选取不同来源、不同主题类型的文章，检查事实准确率、标题吸引力、原创分析、视觉有效性、封面效果、发布包完整性。

不要只看 Run 成功率。

Vibe 验收：

建议用四类不同题材，分别生产多个真实样本：
- 机制解释；
- 数据反差；
- 人物或事物变化故事；
- 抽象知识视觉化。
每条都保留导演方案、分镜、开场试片、联系表、最终成片、审片结论和成本。

重点看观众能不能理解，不是只看 FFmpeg 是否成功、审片分数是否通过。
V4：内容增长智能系统
等 V3 的生产链路和安全门禁通过后，我建议 V4 主要做五件事。

第一，选题智能。

构建真正的多产线选题评分，识别热点的增长速度、加速度、来源广度、受众相关度、视觉潜力和饱和度。

让 Editorial Director 负责角度、Hook 和受众承诺，而不是只做 ARTICLE / VIDEO 二选一。

第二，文章增长优化。

支持多版标题、封面和开头测试；用头条真实曝光、点击、阅读、收藏、分享等结果，学习哪种标题与内容结构更适合账号。

第三，Vibe 创意优化。

支持不同叙事与视觉配置，不要将所有主题都渲染成类似的几何动画。

建立真正的 Renderer Registry 和版本化 Recipe Library，让每个镜头根据主题选择合适的视觉技术。

第四，发布表现回收。

对文章和视频分别形成统一的发布记录及指标快照：
- 曝光与点击；
- 3 秒、5 秒留存；
- 平均观看时长；
- 完播率；
- 点赞、评论、收藏、分享；
- 关注转化。
记录发布时间、账号、格式、题材、Hook、风格、时长和版本 SHA，避免把不同条件下的数据混在一起。

第五，策略学习。

建立账号画像和策略统计：哪些主题、内容角度、视觉技法、开头结构真正有效。

先做有置信度的分析和推荐，再逐步进行自动实验。不要让模型根据一两条播放数据就自动改写 Prompt 或全局调参。

八、最终建议：下一步的优先级
顺序	工作	版本	是否应立即做
1	修复图文自动发布门禁与独立审稿身份	V3.1	必须
2	修复 Topic Snapshot、Decision 和产线分流	V3.1	必须
3	接通 Topic→Vibe 前端入口，修复多视频线映射	V3.1	必须
4	补齐 V3 高风险路径的并发、幂等、恢复测试	V3.2	必须
5	真实图文和 Vibe 内容验收	V3.3	必须
6	多产线 Editorial Director 和账号适配	V4	后续
7	A/B 测试、效果归因和策略学习	V4	后续
8	更多视觉 Renderer、角色与 3D 资产能力	V4	按样本效果投入

最后说一个我认为最重要的判断：

Heron 不应该继续演变成一个“有很多 Agent、很多模板、很多节点”的内容生成框架。它应该成为一个能发现有价值的主题、判断适合哪种内容、生产高质量成品、验证发布质量，并且根据真实平台数据不断改进的内容工厂。

你的 Java 执行内核、图文 Claim、Vibe 导演与审片、Topic 快照和 Reservation，已经为这个方向打下了基础。下一步最缺的是正确的选题分发、可信发布门禁和真实效果数据，而不是再增加一套 Agent 框架。

本次是对 GitHub 当前代码和配置的静态 Review，我没有在你的本地环境执行 Maven 全量测试、真实浏览器发布或实际 Vibe 成片验收。因此，不能将上述代码结构判断当作生产验收结论。

我的最终裁决：先完成 V3.1–V3.3，再正式启动 V4。

是，而且 **Heron 里有相当多的 I/O 密集型环节适合使用 JDK 21 虚拟线程**。我甚至建议把它作为 V3 后续的执行层优化之一。

但先纠正一个概念：JDK 21 的虚拟线程通常不是传统意义上的“虚拟线程池”。推荐使用 `Executors.newVirtualThreadPerTaskExecutor()`，**每个任务创建一个虚拟线程，不需要像平台线程那样维护一个固定大小的线程池**。需要限制的是外部资源并发量，而不是虚拟线程数量。

## **1. Heron 哪些地方适合改**

| Heron 模块                | 适用程度         | 理由                            |
| ----------------------- | ------------ | ----------------------------- |
| 多源 Topic 采集：RSS、热榜、搜索接口 | 很适合          | 大量 HTTP 请求，主要时间花在等待响应         |
| LLM / VLM 调用            | 很适合          | 网络等待时间长，可提高并发任务的执行效率          |
| 图片、视频、素材下载              | 很适合          | 典型网络 I/O 密集型任务                |
| MinIO 上传、文件元数据操作        | 很适合          | 大量远程 I/O 等待                   |
| 头条文章发布、平台接口调用           | 很适合          | 外部接口调用和响应等待                   |
| Run DAG 的 Task 执行       | 适合           | 每个已领取的 Task 可以在虚拟线程中执行阻塞式阶段逻辑 |
| 数据库查询、MyBatis 操作        | 有条件适合        | JDBC 阻塞调用可以使用虚拟线程，但仍受连接池容量限制  |
| FFmpeg 视频渲染             | 不适合直接靠虚拟线程提速 | 渲染是 CPU、内存、磁盘和外部进程资源密集型工作     |

尤其是 Topic 采集、LLM 调用、素材下载、文章发布这些地方，虚拟线程的收益比较明确。

## **2. 我建议 Heron 采用的执行模型**

不要把现有 Run / Task / Attempt 执行体系推倒重来。它们负责的是持久化任务状态、依赖关系、租约、重试和恢复；虚拟线程负责的是**任务被领取之后，怎样高效执行阻塞式代码**。

可以形成这样的结构：

```
Run / Task 持久化调度
        │
        ▼
Task Claim / Lease
        │
        ▼
Virtual Thread Executor
        │
        ├── Topic Source Adapter
        ├── LLM / VLM Client
        ├── Image / Video Downloader
        ├── Article Publisher
        └── MinIO Client
```

资源限制单独管理：

```
全局并发限制
    ├── LLM：按模型供应商限制并发
    ├── 数据源：按站点限制并发
    ├── 数据库：受连接池容量约束
    ├── MinIO：按上传带宽和请求能力限制
    └── FFmpeg：独立渲染并发队列
```

这样能避免一个问题：虚拟线程可以创建很多，但不代表模型服务、数据库、MinIO 或 FFmpeg 能承受同样多的并发。

## **3. Java 代码应该怎么写**

建议在 Spring 容器中维护一个共享的虚拟线程执行器，而不是每次调用都创建一个：

```
@Configuration
public class HeronExecutorConfig {

    @Bean(destroyMethod = "close")
    public ExecutorService heronVirtualExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
```

在需要执行阻塞式任务的地方注入：

```
@Service
@RequiredArgsConstructor
public class TopicSourceExecutor {

    private final ExecutorService heronVirtualExecutor;

    public Future<SourceResult> collect(TopicSource source) {
        return heronVirtualExecutor.submit(() -> collectBlocking(source));
    }

    private SourceResult collectBlocking(TopicSource source) {
        // 同步 HTTP 请求、解析响应、处理结果
        return fetchSource(source);
    }
}
```

这里有一个关键点：**虚拟线程解决线程等待的问题，Semaphore 解决资源并发限制的问题。**

例如 LLM 服务商有并发限制，就单独设置信号量：

```
private final Semaphore llmSemaphore = new Semaphore(12);

public LlmResult invokeLlm(LlmRequest request) throws Exception {
    if (!llmSemaphore.tryAcquire(30, TimeUnit.SECONDS)) {
        throw new RejectedExecutionException("LLM 并发资源繁忙");
    }

    try {
        return llmClient.invoke(request);
    } finally {
        llmSemaphore.release();
    }
}
```

这里的 `12` 只是示例，实际要按模型供应商的限额、账号配额和请求超时情况配置。Oracle 官方也明确建议：不要池化虚拟线程，需要限制资源并发时使用 Semaphore。

[image](https://www.google.com/s2/favicons?domain=https://docs.oracle.com\&sz=32)

docs.oracle.com+1



## **4. 有几个地方一定不能误用**

**第一，不能认为虚拟线程可以让 FFmpeg 变快。**

视频渲染主要受 CPU、内存、磁盘和外部进程资源影响。继续保留独立的 Render Worker 和渲染并发限制。等待 FFmpeg 子进程退出的 Java 线程可以是虚拟线程，但 FFmpeg 本身的并发必须另外控制。

**第二，不能让虚拟线程冲垮数据库连接池。**

比如 MySQL 连接池只有 30 个连接，你同时发起几百个数据库操作，最终还是要排队等待连接。数据库连接池本身已经承担了资源并发限制的作用，不需要再额外用一个虚拟线程池来限制 JDBC 并发。

[image](https://www.google.com/s2/favicons?domain=https://docs.oracle.com\&sz=32)

docs.oracle.com



**第三，注意事务和线程上下文。**

虚拟线程不会自动继承原线程的 Spring 事务上下文。Run 的 Claim、Lease 等操作应该先完成各自的事务，再提交执行任务；不能在一个事务中领取任务、启动虚拟线程，然后期待子线程继续使用父线程的事务。远程 LLM 调用、素材下载也尽量不要一直占着数据库事务。

**第四，检查 JDK 21 的线程固定（Pinning）问题。**

JDK 21 中，虚拟线程在 `synchronized` 代码块或方法内部执行阻塞操作，可能占住底层载体线程。不是所有 `synchronized` 都要改，而是要重点检查长时间 I/O 是否发生在锁内，可以用 JFR 的 `jdk.VirtualThreadPinned` 事件排查。

[image](https://www.google.com/s2/favicons?domain=https://docs.oracle.com\&sz=32)

docs.oracle.com+1



## **5. 我建议的 Heron 改造优先级**

**第一批：优先改**

高收益

- Topic 多数据源采集
- LLM / VLM 同步调用
- 图片、视频素材下载
- 文章图片上传及 MinIO 操作
- 头条发布接口调用

  **第二批：结合执行器改造**

  架构优化
- Run DAG 的 Task 执行
- Task 中的阻塞式阶段调用
- 多项目并行生产
- 外部服务回调与状态查询

  **第三批：保留独立资源调度**

  不做简单替换
- FFmpeg / HyperFrames 渲染
- 大量图像处理
- CPU 密集型评分、计算
- 大型文件合成和转码

## **我的架构建议**

我认为 Heron 可以形成三类执行资源：

| 执行资源                    | 用途                         |
| ----------------------- | -------------------------- |
| Virtual Thread Executor | 大量阻塞式 I/O 任务               |
| Bounded CPU Executor    | 计算、图像处理等 CPU 密集型任务         |
| Render Worker Pool      | FFmpeg、HyperFrames 等视频渲染任务 |

再由现有 Run / Task / Attempt 体系统一负责任务状态、重试、超时、并发配额和执行结果。这样无论是图文线、Vibe 视频线，还是后续新增产线，都不需要各自重复实现一套执行框架。

**我建议不要为虚拟线程单独建设一套新的任务调度系统，而是让它成为 Heron 现有任务执行内核的底层执行方式。** 先改 I/O 最密集的几个模块，再通过吞吐量、P95 耗时、数据库连接池利用率和 JFR 数据验证收益。虚拟线程主要提升吞吐能力，不会让单次 LLM 调用或视频渲染本身更快。

[image](https://www.google.com/s2/favicons?domain=https://docs.oracle.com\&sz=32)

docs.oracle.com+1



另外，正式改造前要确认 Heron 的 Maven 编译版本、CI 和 Docker 运行镜像都统一使用 JDK 21，避免本地能运行、部署环境却不支持。