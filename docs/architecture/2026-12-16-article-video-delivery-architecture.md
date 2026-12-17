# Heron 双线生产交付架构（2026-12-16）

> 实现交付说明，对照 `docs/reference/root/gpt_9.md` 的口径与当前 `dev` 源码（含 2026-12-16 未提交修复）。
> 业务规则仍以[业务规格](../plans/2026-10-29-heron-business-spec.md)与[两条业务线目标架构](2026-12-11-two-line-architecture.md)为准。本文说明当前代码怎么产出、哪道闸拦什么、产物落在哪里。

## 1. 顶层边界

Heron 是单租户、自部署内容生产工作台。后端 `ruoyi-modules/ruoyi-heron`（包 `org.dromara.heron`）顶层分包：

| 域 | 职责 | 边界 |
| --- | --- | --- |
| `article` | 热点图文线：六阶段 DAG、题材策略、编辑/事实/格式闸、局部修复、冻结包、发布准入 | 不依赖 `video` |
| `video` | Vibe 知识视频线：11 阶段 DAG、四类证据来源适配、导演/分镜/镜头、渲染与审片 | 不依赖 `article` |
| `intake` | 两线共用取材：来源、主题、快照/决策、研究、账号画像、策略统计 | 不产成片 |
| `kernel` | 共享执行内核：Project/Run/Task、租约与恢复、产物、资产、模型调用与用量、公共插画域 | 按 `bizType` 调 `IProductionPipeline` |
| `distribution` | 发布账号、租约、库存、对账与平台适配 | 不调模型、不改稿 |
| `api` / `domain` / `persistence` / `config` / `app` | 跨线契约、实体与 Mapper、配置、入站控制器 | `domain` 不依赖业务包；controller 不碰 Mapper |

两条线互不依赖由 [PackageBoundaryTest](../../ruoyi-modules/ruoyi-heron/src/test/java/org/dromara/heron/architecture/PackageBoundaryTest.java) 约束。插画/风格卡/模型注册表在 `kernel.illustration`，文章线经 `article.image.IllustrationSource` 使用；视频线用自有场景渲染资产。

## 2. 图文线

### 2.1 入口与题材策略

- **三种入口**：自主选题（Topic 快照 → 决策 → `TopicArticleLaunchService`）、人工指定（`ArticleProjectController /production-runs` → `ArticleLaunchService`）、选题池选择（`TopicController.launchArticle`，走同一启动服务）。人工可传 `intent` 与 `topic`（题材 id），启动时冻结进 Run 输入，人工指定优先。
- **12 种图文题材**：资源位于 `ruoyi-modules/ruoyi-heron/src/main/resources/prompt/article/topic-strategies.json`（`article-topic-strategies/1`）：HOT_NEWS、BREAKING_NEWS、KNOWLEDGE、SCIENCE、DATA_STORY、TREND_ANALYSIS、INDUSTRY_ANALYSIS、PRACTICAL_GUIDE、HISTORY_STORY、COMPARISON、HUMAN_STORY、EXPLAINER。由 `ArticleTopicStrategy` 加载，按「人工指定 > 关键词/来源类型自动打分」路由，随策划输入下发。每题定义编辑目标、读者、角度、叙事、证据、配图、质量维度、适用格式、禁止项、触发关键词与来源类型。UI 经 `/heron/article/topic-strategies` 展示并允许人工指定。
- **格式档案**：8 个档案位于同目录 `article-formats.json`（正文长度区间、卡片、数字、图片数量与选择规则）；`ArticleFormatSelector` 先看来源类型再按关键词/分类选择，显式选择优先。格式、画像版本与哈希进入阶段指纹。

### 2.2 六阶段 DAG

`ArticleRunPlanProvider` 使用图版本 `article-dag`（旧 `article-legacy` 仅用于在途任务恢复）：

`research.fetch → editorial.plan → draft.compose → visual.acquire → quality.audit → bundle.freeze`

| 节点 | 实现 | 产物与关键闸 |
| --- | --- | --- |
| research.fetch | `ArticleStageNodes.research` | 新闻抓 HTML 并冻结 RAW_SOURCE；dataset/trend/knowledge_pack 读冻结证据渲染 RESEARCH_CORPUS/RESEARCH_BRIEF；生成 ArticleSourceCorpus（最多 2 条补充来源，失败不阻断）；写 RESEARCH_PACKAGE / RESEARCH_CORPUS / RESEARCH_BRIEF |
| editorial.plan | `ArticleStageNodes.plan` + `ArticlePlanner` | 冻结账号画像与格式；研究简报 + 语料 + 意图 + 题材策略；产出 PLAN（读者问题、角度、stakes、delta、骨架、证据卡、image_intents、标题候选）；`ArticlePlan` 校验 + `plan-repair`；缓存键含 prompt/画像/格式/题材/策略指纹 |
| draft.compose | `ArticleStageNodes.draft` + `ArticleDrafter` | 按计划写结构化正文（`card` / `image_query` / `image_role` / `illustration_brief`）；结构闸 + 定向结构修复；产出 DRAFT |
| visual.acquire | `ArticleStageNodes.visual` + `ArticleVisuals` | 按 `image_role` 分流：`concept` 走 `IllustrationSource` 生成链（失败降级检索），history/science 走知识图源链，其余走通用链；按 query + 回退词 + 图源链检索候选并冻结 VISUAL；不逐张下载（留审核按需） |
| quality.audit | `ArticleStageNodes.audit` + `ArticleAuditor` + `ArticleFactRepairLoop` + `ArticleQualityReviewService` | 事实审计（结构化 `fact_findings`、证据定位、修复规划/修订/程序校验循环，最多 3 轮、同段复发升级 L1→L3）；编辑评分与 `ArticleQualityGate`；Claim 编译与账本；全量语义复核（`heron-article-semantic/3`，首批带全文与来源做 fullReview，批次失败不影响其他 claim；失败批次不写缓存、可重试）；全部复审通过才写审核缓存 |
| bundle.freeze | `ArticleStageFreeze` | 建/复用 Work、Version（版本号行锁递增）、证据记录、Claim 审计、审稿记录（FACT/EDITORIAL 独立决策）、视觉槽位；按审核指纹重新校验/组包 `ArticleBundleService`；写 RENDER ZIP；回写任务 versionId。有缺口且可重试的阶段不会把半成品写成正式版本 |

**状态与恢复**：阶段是共享 Run 的 `heron_run_task` 行；阶段输入只传上游产物 ID 与摘要；重跑按 `inputHash + configHash` 命中 `ArticleStageCacheService` 复用已产出的内容产物与应用状态；外部调用结果未知时失败关闭，不盲重。失败消息包含「哪道闸 + 哪段输入 + 为什么拒」，`REPAIR_TRACE` 产物记录每轮状态。版本冻结幂等；重试不重复建版本。

### 2.3 审核职责与局部修复

| 闸 | 问题域 | 不重复检查 |
| --- | --- | --- |
| 事实与证据 | Claim 编译、证据定位、数字/日期 token 支持、强度（比较级/确定性/夸大）、语义 Claim 复核、标题引文 | 不看文风喜好 |
| 内容质量 | 格式 rubric、`ArticleQualityGate` 确定性分 + 编辑分、`information_gain` / delta、可读性与节奏 | 不重做事实证据判断 |
| 视觉/格式/发布契约 | 图位数量与授权、`ToutiaoArticleContract`、`ArticlePublishAdmissionService`、沙箱整包校验 | 不逐句编辑判断 |

- **问题分类与局部修复**：事实问题按 `ArticleAuditFinding.ViolationType` 分类（UNSUPPORTED_CLAIM、UNSUPPORTED_COMPARISON、EVIDENCE_CONTRADICTION、FACT_STRENGTH_EXAGGERATION、FACT_STRENGTH_WEAKENING、FALSE_UNCERTAINTY、LOGICAL_INCONSISTENCY、MISSING_EVIDENCE、SOURCE_ATTRIBUTION_ERROR、DUPLICATE_CONTENT、OTHER）；修复只改目标段、单段检查、无变化不继续调用、预算上限 3 轮；编辑问题可走单段修订/整稿优化（带篇幅守卫），审稿指出删并段时按区间确定性合并（不调模型、不新增事实），审稿图注不合规由策划图注兜底；修复后必须重新走完整审核，不由主笔决定通过。
- **文体闸修复闭环**：`ArticleClaimGate` 逐段记录 `SlopHit`（段落、命中短语、规则）；`ArticleRepairer.claimRepairTargets` 先把无据 Claim 按段落聚成修复目标（最多 4 个），再把 `ai_slop` 命中按段落聚成单段 `ReviewTarget`（如「文体闸命中『这意味着』2 处」），复用既有 `repairReviewTargets → 复审` 循环与预算/同项去重；不改变阈值和词表。回归：`ArticleStyleGateRepairRegressionTest`。
- **阶段缓存与版本**：缓存按任务血缘 + 输入/配置指纹；独立复核失败保留同 Run 内容检查点但不写正式审核缓存；提示词/模型参数变化随指纹失效。相关测试：`ArticleFactRepairLoopTest`、`ArticleStageServiceTest`、`ArticleQualityReviewServiceTest`、`ArticleAutoContentTest`、`ArticleBundleServiceTest`、`ArticleVisualsTest`、`ArticleLaunchServiceTest`。
- **同篇修订（本轮新增）**：`POST /heron/article/projects/{id}/production-runs/{runId}/rework` 只接受段落文本（1–64 段、段数与顺序不变、每段长度按 `ArticleQualityGate`）；只能修订本项目最新成功冻结版本；来源/证据卡/候选图从原 Run 审核输出恢复，新 Run 从 `research.fetch` 起沿用原冻结产物，在最终卡位上重写正文并重新审核；旧版本行不改，`previousVersionId` 记录谱系，冻结时校验 `article_rework_stale`；未改稿拒绝（`article_rework_unchanged`）。UI 位于 `heron-ui` 的 `article/studio`「同篇修订」标签页。
- **审核报告与预览（本轮新增）**：`GET /heron/article/versions/{versionId}/preview-images` 仅从当前版本、当前生产任务的 RENDER ZIP 校验后返回内联位图（data URL），不引用外链图库，返回署名/许可/作者链接/AI 标识；制作台稿件预览展示拆图并定位段落；`ReviewNotes` 汇总当前版本最新事实/编辑/建议审核记录并可定位段落、跳转证据；线索按 `contentSha256` 绑定，旧审核不冒充当前稿。
- **发布准入**：`ArticlePublishAdmissionService` 统一沙箱外真实出口（人工与自动模式共用）：内容 SHA、项目最新版本、视觉授权、质量决策与自动模式所需的独立审稿全部满足；沙箱 `ArticleSandboxPublisher` 校验 ZIP 指纹、文件集合、图位、图片字节与清单一致性；本轮 `validatedImages` 返回同一批已校验字节供预览等复用，修复「清单和字节不是同一次解包」的一致性问题。

### 2.4 证据与图片

- **研究证据**：`ArticleResearchPackage`、`ArticleEvidenceText`（dataset/trend/knowledge_pack 确定性渲染成整句证据 + 简报，变化量/排名/均值由代码算，模型只能引用）、`ArticleSourceCorpus`（补充来源失败只记状态不阻断）、`ArticleClaimCompiler` / `ArticleClaimGate` / `ArticleClaimAuditService`（每条 Claim 关联来源段、引文、状态、支持/冲突）；引文必须能逐字定位到冻结语料；数字边界由 `NumericTokens` 处理。
- **图片来源**：`ImageSourceProvider` 插件化（Pixabay、Commons、Openverse、Pexels；`CommonsSource` 直连 MediaWiki，`OpenverseSource` 只收 Wikimedia 子集回查 Commons），链式回退按 query；`ArticleImageSources` 负责检索、回查、许可验证、下载解码与 429 退避；`IllustrationSource` 负责 AI 插画（模型注册表 + 风格卡 + 机检闸 + 画布叠加标注 + 每日/每篇预算）。
- **授权边界**：许可白名单 CC0 / CC BY / CC BY-SA / PIXABAY / PEXELS license / 公有领域 / GENERATED（AI）；`commercial_allowed` 由许可推出；`rights_status` 未知一律 `UNKNOWN`，发布准入拒绝；图片、来源页、作者、许可、证据在 `assets.json` 冻结；AI 插画标注「AI 生成」，不宣称未经验证可商用。本轮强化 `verificationSha256()` 审核→组包指纹一致（`article_image_changed`）。
- **视觉降级**：concept 生成失败降级检索链；图源单 query 失败按 fallback query / 回退链路继续；citation 候选可在审核时按需回退；图文契约要求图数区间，不足由质量闸拒绝，不减配过关。

### 2.5 自动与人工发布

- 发布默认人确认；只有满足业务规格 §3.10 的自动模式（逐源准入 + 灰度 + 可下架 + 槽位幂等）才可关人工闸，且发布源在获得平台凭据前只走 `sandbox`。平台出口适配器在 `distribution.publish`（`DouyinCliPublishAdapter`、`SandboxPublishAdapter`、`YouTubePublishAdapter`）与 `article.publish.toutiao.ToutiaoPublisher`；`PublishLeaseService` 用 Redis 租约与平台并发控制；发布库存/对账与幂等由发布服务与 reconciler 管理；不虚构不存在的平台 API。

## 3. Vibe 视频线

### 3.1 入口与证据来源

- 三个入口：自主选题（`VideoAutoService`）、人工题目（`VideoProjectServiceImpl.createRun` 按当前版本冻结 `kind` 选择证据来源；启动器与执行器同闸）、选题池决策（`TopicVibeLaunchService`，校验 VIDEO 决策、冻结 HTTPS 来源与已抓正文，按决策幂等创建项目/工作单/任务）。
- **四类 evidence kind（不是四条产品线）**：`article`（冻结网页/摘要，NEWS_EXPLAINER）、`data_board`（dataset/1、story/1 数据快照与窗口，DATA_BOARD）、`trend`（dataset + TrendAnalysis，TREND_INSIGHT）、`knowledge_explainer`（固定版本知识包条目，KNOWLEDGE_EXPLAINER）。`VideoLanePipelines` 统一按 source 适配，`VideoProductionChecks` 按版本必需闸校验。
- 默认方向可保留但不硬编码：默认 music + vertical + adaptive 风格；制作单显式 `narrationMode=music|voiceover` 优先，否则配置，再否则模型按题材选；`EditorialSelection` 与 `ProfileRegistry` 决定模板/画幅/风格。

### 3.2 11 阶段 DAG（`vibe-dag/2`）

`brief.main → evidence.check → director.main → visual.bible → storyboard.main → opening.render → opening.review → scene.render → final.render → final.review → finalize.main`

- `brief.main` / `evidence.check`：写稿与证据核对（四类来源各自脚本契约、引用/趋势/知识引用闸）。
- `director.main → visual.bible → storyboard.main`：叙事方向/视觉方案/分镜，统一《镜头验收单》A1–A6，导演与审片同一口径。
- `opening.render → opening.review`：先做 12s 开场试片，版式闸/开场审片不过先修开场，不烧整片。
- `scene.render`：通过后生产其余镜头（2 槽并行、媒体工具串行），逐镜审片与定点返工预算；`final.render → final.review` 成片混音（−16±1 LUFS）、字幕/元数据/AIGC/黑场/静止/响度、整片审片与镜头组返工 ≤2 轮；`finalize.main` 冻结交付产物。
- **本轮修复（未提交）**：`finalRender` 写入的 `video_signal` 闸携带冻结段的 `startSec/endSec/shotIds`；`VideoProductionChecks.validMeasurement` 按闸/字段校验（旧版计数兼容），拒绝畸形或放错位置的诊断字段（`news_checks_invalid`）；`VibeFinalStages.finalize` 与 `VideoDeliveryOrchestrator` 都从本轮冻结 `plan` 调 `coverBrief(plan)` 再生成封面硬门，断掉「首镜文案来自空/旧报告」；`VideoDeliveryChecksRegressionTest` 覆盖；对照记录在 `docs/architecture/vibe-reference-evidence.md`。

### 3.3 视觉与音频质量

- 质量不只看渲染成功：程序闸（时长 ±1 帧、黑场、冻结、版式、画面信号、响度、AIGC 元数据）+ 视觉审片（首镜主体/事件/结束状态/停留/世界色板/连续性、开场与整片叙事）+ 单元测试；导演/镜头/审片共用[镜头验收单](../../ruoyi-modules/ruoyi-heron/src/main/resources/prompt/video/contracts/shot-acceptance.md) 与 [creative-review.md](../../ruoyi-modules/ruoyi-heron/src/main/resources/prompt/video/review/creative-review.md)。
- 音轨：`NarrationMode` 选择 music/voiceover；无旁白仍从脚本估字幕窗；BGM 受目录授权约束，混音链目标 −16±1 LUFS、真峰值限制。
- 渲染：HyperFrames 本地确定性 CLI（`data/tools`，`render --no-best-effort`，`check --json`），不引入 Studio/云渲染；依赖固定在 `data/tools/package.json`（`hyperframes@^0.10.4`）。
- 验收现状：2026-12-03 数学片真实验收 15/15 镜 + 开场 + 整片审片 PASS，产出 23.9MB/75s 成片（见 `docs/architecture/golden-video-benchmark.md`；measure 仅响度 −16.2 与 −14 基准存在口径差）；其余题材与最新版未做完整重新验收。

## 4. 统一项目 / Run / Task 与产品化

- Project → Run（一次生产，冻结输入）→ Task（阶段/模型/工具执行，含 attempts、耗时、模型、prompt 版本、输入输出快照、错误码、可重试标志）；`heron_run_task` 与 `heron_task_attempt` 落库；Run 可取消、失败可重试单节点、租约过期由 worker 重新认领；事件/通知/用量账本在 kernel。禁止把任务进度伪造成前端本地计时。
- 前端 `heron-ui` 已接主要页面：`heron/article/{work,studio,publish,analytics,eval}`、`heron/video/{project,production,review,decision,editorial,referenceCard}`、`heron/intake/{radar,source,topic,research}`、`heron/publish`、`heron/analytics` 与资产库；本轮修正图文运行详情/阶段尝试与重试门控、制作台预览/审核定位/同篇修订、发布页按 query 选择项目/版本、视频生产任务状态/取消/重试权限与下一步提示、选题雷达决策详情等。
- 数据迁移：本轮新增 `ruoyi-admin/src/main/resources/db/migration/V20261216043000000__article_repair_trace_kind.sql`：扩展 `ck_article_artifact_kind` 放行 `REPAIR_TRACE`，并保留此前迁移已放行的全部 kind（EVIDENCE_SNAPSHOT、PLAN、DOCUMENT、QUALITY、REVIEW、SEMANTIC、VISUAL_SPEC、VISUAL、DRAFT、RENDER、PUBLISH_RECEIPT、RAW_SOURCE、RESEARCH_PACKAGE、RESEARCH_CORPUS、RESEARCH_BRIEF）。未改历史迁移；回滚需手工还原旧 CHECK（不含 REPAIR_TRACE），由 Flyway 按版本顺序执行。
- 命名清理迁移：`ruoyi-admin/src/main/resources/db/migration/V20261217033139736__rename_article_contract_names.sql`：`heron_article_v2_audit` → `heron_article_claim_audit`（索引/CHECK/表注释同步改名并更新 `schema_version` 与报告 JSON schema），评测表 `v1_version_id/v2_version_id` → `baseline_version_id/candidate_version_id`、盲评标签 `V1/V2` → `BASELINE/CANDIDATE`，路由与主题版本/元数据等持久化判别值同步改为 `article_line`、`article-dag`、`article-legacy`、`article-claim-audit`、`article-line`、`article-visual`、`article_line:article`、`topic`、`topic-ingest`；历史冻结 `input_json`、审计日志与历史工件正文保留原样，避免改写快照哈希。本地产物目录 `data/article-v2` 同步更名为 `data/article-artifacts`（部署时需先移动旧目录，库内 `object_key` 不变）。
- 命名约定：读写路径、图版本、缓存版本、表/列、前端字段与脚本文案不再使用 `v2/v3` 后缀式版本命名，当前实现直接使用语义名；仅保留真正的数据格式版本（如 `heron-article-document/2`）与第三方 API 版本串。

## 5. 本轮实现范围与刻意不做

- **实现**：图文 P0 单篇闭环/策略/重试终态/局部修复（`5518e01c2` 及前序）+ 本轮未提交部分：同篇修订、冻结包内联预览、审核报告定位、语义复核全文覆盖（schema/3、fullReview）、审核到组包图片指纹 handoff、沙箱整包字节复用、多图校验、`VibeFinalStages` 封面冻结计划与信号闸字段校验、图文/视频前端交互与竞态防御；新增 4 个回归测试文件。
- **不做**：不加第二个事实审核器或编辑审核器；不新增 Agent；不新增表；不降低事实/编辑/授权/发布闸；不引入上游 Python/Swift/React/Studio 运行时；不重构已稳定的发布与版本链；不虚构平台 API。

## 6. 未完成与依赖（详见验收报告）

- 图文 P0 20 题基线评测与人工盲评未在当前 HEAD 重跑（已有命令 `mvn -pl ruoyi-modules/ruoyi-heron -Plive -Dtest=ArticleEvalBatchTest -Dheron.article.eval=true test` 与 `script/article-eval-*`，历史基线样本停在旧 worktree）；P4 质量分校准、P5 表现反馈回流格式选择尚未实现（等基线数据建成）；P6 信息图待基线就绪后再进入。
- 真实模型/图片源/发布凭据与 dev 8085 环境的真实单题、视频真渲染本轮未重跑；验收报告区分「单测通过」「历史真实记录」「未运行」。
- 视频选题池 `TopicVibeLaunchService` 当前只覆盖 NEWS_EXPLAINER 的证据路径；DATA_BOARD / TREND / KNOWLEDGE 证据路径在视频引擎与手工项目/自动入口支持，选题池入口扩展列为待办，不宣称四类任选。
- running 状态卡死/重试与租约：由内核与 `*RegressionTest` 覆盖；真实长跑监控在验收报告说明。

## 7. 关联文档与验证

- [GitHub 参考项目借鉴与落地](github-reference-adoption.md)
- [Vibe 交付与上游源码对照](vibe-reference-evidence.md)
- [图文 P0 单篇交付记录](../plans/2026-12-16-article-p0-delivery.md)
- [图文读者价值改造计划](../plans/2026-12-14-article-line-reader-value-plan.md)
- [测试与验收报告](../reports/2026-12-16-heron-test-and-acceptance-report.md)
