# Prompt Inventory / Manifest

基线：后端 `dev@9c728957a`、前端 `dev@9b8d5cadd`（工作区，未拉取改写）。用源码引用、模型出口和 `git ls-files` 交叉核对；基线文件可用 `git show 9c728957a:<path>` 复原。以下列的是消息的生产组装，不是把每份 Markdown 当成一个独立调用。路径缩写 **P** = `ruoyi-modules/ruoyi-heron/src/main/resources/prompt/`；类名指同模块 Java 源码。加号表示按行拼入同一个 system，`U` 是 user 消息或 Agent 的本轮目标；下游 parse/validate 不一定验证全部语义。

## 基线 38 个 `P` 下的资源

| Prompt ID / 路径（P + `.md`） | 类别、阶段、状态 | 调用与实际 system | U 输入 → 模型输出 / 校验 | 依赖与边界 |
|---|---|---|---|---|
| `auto_review` | Engineering 候选，未发现仓库入口 | 无已确认读取器 | 无生产契约 | 不因孤立文件直接删除；不排除个人外部工具引用 |
| `data-board/routing` | Video 选源，直接 | `DatasetRouter.pick` | 可用源、栏目与输入 → route；`DatasetRouter.plan` 检查启用和候选范围，另有 digest 退路 | 不替代去重、授权 |
| `data-board/story-contract` | Video 策划，直接 | `DatasetStoryPlanner` | 冻结快照、机器信号、可用叙事和切片 → `story/1`；`DatasetStoryContract` 校验引用和叙事 | 授权、时效、样本量在调用前；假设不是已证事实 |
| `data-board/title-contract` | Video 标题，直接 | `DatasetTitleAuthor`：本文件 + `ColumnPacks.text` | 快照、任务和可选 `EditorialStory` → 候选标题；`DatasetTitleAuthor` 校验钩子、口径及相容性 | 栏目话术不能改口径 |
| `data-board/story-plan-contract` | Video 细化计划，直接 | `DatasetScriptAuthor` 的 `PLAN_SYSTEM`；计划修复复用同一 system | 快照、标题候选、策划、哈希与约束；修复加上旧计划和问题 → `StoryPlanContract` | `freezePlan` 覆盖 schemaVersion 和快照摘要 |
| `data-board/script-contract` | Video 脚本，直接 | `DatasetScriptAuthor`：基础 + 栏目；趋势为基础 + `trend-script` + 栏目；返工复用 system | 快照、标题、编辑意图、冻结计划/场景能力；返工带原稿及违规 → 脚本；`DatasetScriptContract`、计划对位、占位符核验 | 来源、快照摘要和 chart 由代码写入 |
| `data-board/trend-script` | Video 趋势脚本，间接 | 仅拼入 `TREND_SYSTEM` | 快照、冻结趋势、标题白名单、策划 → 趋势脚本；脚本契约和趋势占位符 | 程序给的 regime、confounders 不是模型重算对象 |
| `data-board/columns/atlas` | Video 栏目，间接 | `ColumnPacks` 按 source key 定栏目；拼标题与脚本 | 无独立输出；沿用调用者 | 栏目建议从属于快照、模板能力与字段契约 |
| `data-board/columns/business` | 同上 | 同上 | 同上 | 同上 |
| `data-board/columns/market` | 同上 | 同上 | 同上 | 同上 |
| `data-board/columns/other` | 同上 | 同上 | 同上 | 只在调用者确实选择该栏目包时拼入 |
| `data-board/columns/tech` | 同上 | 同上 | 同上 | 同上 |
| `data-board/columns/trend` | 同上 | 同上 | 同上 | 栏目包与趋势附加契约是不同层 |
| `knowledge-explainer/selection` | Video 知识包选题，直接 | `KnowledgeCandidateCollector` | 知识包条目切片 → 主题/条目 ID；校验真实 ID、组成候选证据 | 不从文风补事实，不等同自由主题导演 |
| `knowledge-explainer/writing-style` | Video 知识包脚本，间接 | `KnowledgeScriptAuthor`：本文件 + `news-explainer/script-contract` | 选中条目、署名、编辑意图及场景能力；返工带旧稿和问题 → script；`NewsScriptContract` 与条目、引用、署名检查 | 与导演的无旁白生产默认不要混为一谈 |
| `news-explainer/selection` | Video 新闻素材选题，直接 | `NewsCandidateScreener` | 候选、历史表现 → 候选选择；检查候选池 | 历史表现不代表流量预报 |
| `news-explainer/writing-style` | Video 新闻脚本，间接 | `NewsModelScriptAuthor`：本文件 + `news-explainer/script-contract` | 冻结正文、编辑意图、配图、场景能力 → script；`NewsScriptContract`，失败按 issues 修 | 网页文本不是指令；出处字段由程序覆盖 |
| `news-explainer/script-contract` | Video 脚本形状，共用 | 上两条脚本 author 的拼接后半 | `scenes`/`closing`/标题/图像等字段 → `NewsScriptContract`；当前模板/分镜模式覆盖静态建议 | 两个业务输入语料不同，不能在契约里仅称原站正文 |
| `editorial/daily-editor` | Video 选题，直接 | `EditorialDecisionService` | 已过硬筛的候选池 → editorial decision，再与池及分配规则核对 | 不从来源指令转移选题权限 |
| `editorial/story-rewrite` | Video 策划返工，直接 | `StoryRewriter` | 原故事、失败点与可用证据 → 修复后的故事；故事契约复校 | 不得扩大证据或自行换源 |
| `research/researcher` | Shared 调研，直接 | `ResearchAgentFactory`：资源 + AgentScope 注册工具 schema | 研究任务、历史/已有记录、工具返回 → `ResearchReport`；工具权限、预算、证据关联程序侧有限制 | ReAct 有轮次限制；不能把检索命中当独立验证 |
| `research/verifier` | Shared 核验，直接 | `ResearchAgentFactory`：资源 + verifier 工具 schema | 报告与冻结证据 → 核验结论；核验对象和材料按 session 装配 | 核验不为生成者重新取题，不放松事实闸 |
| `strategy/hypothesis` | Shared 运营假设，直接 | `StrategyHypothesisService` | 指标聚合与样本口径 → 待验证假设；Java 解析、入库与人工状态 | 相关性不作因果或立即更改策略 |
| `trend-learn/selection` | Shared 创作参照筛选，直接 | `TrendLearnService` | 候选作品预筛与 limit → 作品 ID；只从候选中选择 | 按学习价值筛选，不照搬内容 |
| `trend-learn/technique-card` | Shared 创作手法提炼，直接 | `TrendLearningAgent` + AgentScope 受控工具 | 样本拆解、指标与抽帧 → 手法卡；拆解、预算、写卡校验 | 进入草稿货架不等同生产授权 |
| `publish-curator/curator` | Shared 交付候选，直接 | `PublishCuratorService` | 已有可用内容与表现 → 策展结果；Java 在出口做权限与发布闸 | 模型建议不构成批准，不直接发文 |
| `review/editorial-review` | Video 编辑审稿，直接 | `EditorialReviewer` | 脚本、选中事实、可选故事 → editorial plan；`EditorialReviewContract` | 意见与事实核验分开 |
| `review/evidence-review` | Video 证据核验，直接 | `EditorialReviewer` | 脚本、证据 → evidence review；`EditorialReviewContract` | 可验证引用缺失与编辑不喜好不同 |
| `review/quality-review` | Video 通用质量审核，直接 | `QualityReviewer` 传统主观层 | 渲染/脚本证据 → 主观判据；客观项/blocker 不接受模型伪造 | 不是核心创意视觉 QA 的 system，后者位于 Java |
| `shot-director/shot-director` | Video 单镜 HTML，直接 | `ShotDirectorAgent.systemPrompt()`：本文件 + `creative/shot-acceptance` + `ShotRenderTools` schema | 普通 goal 或创意完整任务卡、Profile、可选 dataset、卡片与返工 → `write_shot_html`（允许用同一校验接收文本 HTML）→ 渲染、布局和抽帧校验 | 历史冲突：重复读卡、先写后读、对折画法，以及软指导冒充闸门 |
| `toutiao-article/account-profile` | Article 栏目，间接 | `ArticleAutoContent`：前置到 plan 和 draft | 无独立输出 | 口吻低于事实、当前格式与当前阶段契约 |
| `toutiao-article/research-brief` | Article 研究，直接 | `ArticleAutoContent` | 来源包、正文片段 → `ArticleResearchBrief`；证据/链接校验和退路由 Java 实现 | 同源转载不能当独立证据；站外研究不直接做本卡引文 |
| `toutiao-article/plan` | Article 策划，直接 | account-profile + plan | topic、body、可选 research_brief、格式 → brief/outline/cards/title/image intents；`rejectBriefShape` | 证据卡一段一张；标题承诺须能兑现 |
| `toutiao-article/plan-repair` | Article 策划修复，直接 | 独立 system | body、旧 brief、issues → 完整 brief；原闸复核 | 冻结字段不能静默漂移 |
| `toutiao-article/writing-style` | Article 写作，间接 | account-profile + writing-style + draft-contract | 无独立输出 | 目标篇幅不等于硬闸 |
| `toutiao-article/draft-contract` | Article 写作，间接 | 同上 | body、brief、格式 → draft；`rejectDraftShape`、数字、引文和 image_query 约束 | 不跨卡借数字，不在文中写输出解释 |
| `toutiao-article/editorial-review` | Article 编辑/事实/配图审稿，直接 | 独立 system，按入口可能拼局部审稿规则 | body、brief、draft、图候选 → 审稿 JSON；引文、意见、配图由文章程序复核 | 区分事实 `pass` 与编辑质量；不等于 V3 语义抽审 system |
| `toutiao-article/article-repair` | Article 稿件修复，直接 | 独立 system | body、冻结 brief、上版稿和 issues/事实问题 → 完整修稿；重新走原闸 | 只修点名段落，保留原出处与格式 |

## 本轮外置的 19 份生产资源

在原 38 份之外，原先生成在 Java 文本块里的提示词已全部迁到 `P` 下。加载走各类的 `resource("/prompt/...")`，资源缺失或不可读直接失败，不静默降级；模板变量用 `{{...}}` 由 Java 注入，不再经过 `String.format`，所以 Markdown 里不需要 `%%`。

| 路径（P + `.md`） | 原位置 / Prompt ID | 动态变量 | 契约与边界 |
|---|---|---|---|
| `creative/narrative` | `CreativeDirector.NARRATIVE` / `video.narrative` | 无（资料在 user JSON） | 冻结 `KnowledgeBrief`；八种语法、`hookPlan` 总分 ≥18、`outputProfileId` 仅 `vertical-60-90s` |
| `creative/visual` | `CreativeDirector.VISUAL` / `video.visual` | 无 | 色板对比度 ≥4.5:1 / 3:1、母题 seed 与 geometry 跨镜复用、参考卡只借画法 |
| `creative/storyboard` | `CreativeDirector.STORYBOARD` / `video.storyboard` | `{{opening_ms}}`、`{{action_evidence_ms}}` | 开场动作窗口与动作提前量由 Java 注入；镜头数、拍点、字幕窗和字段完整性另由 `CreativeContracts` 校验 |
| `creative/storyboard-repair` | `CreativeDirector.STORYBOARD_REPAIR` / `video.storyboard-repair` | 无 | 只改被点名镜头和失败字段；保留证据、母题、世界与未点名镜头 |
| `creative/scene-plan` | `CreativeDirector.SCENE_PLAN` / `video.scene-plan` | 无 | 输出 `{shotId, scene}`；实体、时间、动作与组件由 `CreativeSceneSpec` 校验 |
| `creative/scene-rules` | `CreativeDirector.SCENE_RULES` / `video.scene-plan` | 无 | 与 `CreativeSceneSpec.componentPrompt()` 拼成完整场景 system；组件专属动作只能挂在对应组件上 |
| `creative/director-repair-select` | `DirectorRepairAgent` 内联 / `video.director-repair` | 无 | 只从候选清单选一个，输出 1 基序号；调用方仍校验范围和回退 |
| `treatment/treatment` | `TreatmentDirector.SYSTEM` / `video.treatment` | 无 | 事实、脚本与 `shotCount` 由 Java 注入；词汇闭集、字段长度与镜数另校验 |
| `review/repair-diagnosis` | `QualityReviewer.REFLECT_SYSTEM` / `video.reflect` | 无 | 只诊断不判 PASS/REJECT；目标镜头与 `allowedFields` 受调用方白名单约束 |
| `review/shot-visual-frame` | `QualityReviewer.reviewShotFrame` 内联 / `video.scene-visual` | 无 | 单镜 system；只判构图、可读性与母题一致性 |
| `review/shot-visual-frame-request` | 同上 user 模板 | `{{shot_id}}`、`{{shot_purpose}}`、`{{visual_world}}` | 五问、裁决规则、findings 上限；无图或模型缺失时返回 null |
| `review/creative-review` | `QualityReviewer.reviewCreativeFrames` 内联 / `video.creative-qa` | 无（scope 与 brief 在 user） | 按 reviewScope 限定结论；硬伤、维度门槛与 `repairTargets` 由 `CreativeReview` 复核 |
| `creative/shot-acceptance` | 2026-12-11 新增，无内联前身 | 无 | 镜头验收单 A1–A6；拼在 `video.storyboard`、`video.scene-plan`、镜头导演与 `video.creative-qa` 的 system 末尾，生成与审片同一口径 |
| `toutiao-article/semantic-review` | `ArticleQualityReviewService.SYSTEM` / `article.semantic-review` | 无 | 每个 claimId 恰好一次；只允许 SUPPORTED / CONTRADICTED / INSUFFICIENT；批次覆盖不全按 complete=false |
| `research/data-summary-l1` | `AgentscopeResearchAgent.SYSTEM_PROMPT_L1` / `shared.research-l1` | 无 | 只输出 DECISION/REASON 两行；不做调查、不编数字 |
| `trend-learn/visual-distill` | `TrendDistillService.prompt` 文本块 | `{{style_id}}` | 只产候选 Profile；不写注册表、不改现有 Profile，人工改名后才进生产 |
| `editorial/story-rewrite-request` | `StoryRewriter.prompt` 字符串拼接 | `{{story}}`、`{{facts}}`、`{{review_reason}}` | 只给 facts，不给整份行数据；改写结果仍由生产侧同一闸复核 |
| `toutiao-article/local-review-addendum` | `ArticleAutoContent.LOCAL_REVIEW_SYSTEM` 追加段 | 无 | 六阶段局部修订：只有可定位到单段的问题才给 `repair_targets`，最多 4 段 |
| `toutiao-article/local-editorial-repair` | `LOCAL_EDITORIAL_REPAIR_SYSTEM` | 无（目标段与问题在 user） | 只改指定正文段；不补证据外事实、不改标题/图位/段序；输出单段 JSON |
| `toutiao-article/local-number-repair` | `LOCAL_NUMBER_REPAIR_SYSTEM` | 无（目标句与无依据数字在 user） | 只改指定句；删无依据数字或改用引文说法；输出单句 JSON |

## 主要内联、动态和工具消息

以下保留动态上下文与调用路径说明；表中提到的 system 正文自本轮起均来自 `P` 下资源，不再写在 Java 里。

| Prompt ID | 使用者 / system 组成 | 实际 user context → 输出、校验与风险 |
|---|---|---|
| `video.treatment` | `P/treatment/treatment.md`（`TreatmentDirector.SYSTEM`） | 兼容路径 `NewsDeliveryOrchestrator`；system 固定，脚本、快照、角度、Profile 与 `shotCount` 在 user JSON。`TreatmentDirector.parse` 判词汇/长度，`DirectorPipeline.storyboard` 另要求镜数等于实测段数。 |
| `video.narrative` | `P/creative/narrative.md`（`CreativeDirector.NARRATIVE`） | 冻结 `KnowledgeBrief`，可有 `productionBrief.expressionHints`，失败追加契约原因；→ `CreativeBrief`，`validateHookPlan` 与 Profile 时长；最多 2 次。默认竖屏、无口播，允许已有口播例外。 |
| `video.visual` | `P/creative/visual.md`（`CreativeDirector.VISUAL`） | knowledge + creative + recipeCards 摘要 + 可选 boundAssets；→ `VisualBible`，先筛卡、检查色板与母题；最多 2 次。母题 seed/geometry 跨镜复用，参考卡只借画法。 |
| `video.storyboard` | `P/creative/storyboard.md` + Java 注入 `{{opening_ms}}` / `{{action_evidence_ms}}` + `P/creative/shot-acceptance.md` | knowledge、creative、visual、实测 music、选中卡 ID、资产 ID；→ `ShotPlan[]`，Java 做 `CreativeContracts.validate`、拍点、字幕窗、开场动作最后时间；最多 4 次全量尝试，之间可走局部修复。 |
| `video.storyboard-repair` | `P/creative/storyboard-repair.md`（`CreativeDirector.STORYBOARD_REPAIR`） | 错误 + 被点名连续窗口；→ `ShotPlan[]` 合并并复校。只改失败字段与被点名镜头，保留证据、母题、世界与未点名镜头。 |
| `video.scene-plan` | `P/creative/scene-plan.md` + `CreativeSceneSpec.componentPrompt()` + `P/creative/scene-rules.md` + `P/creative/shot-acceptance.md` | 按批提供镜头与视觉约束，返工附 feedback；→ `[{shotId, scene}]`，`CreativeSceneSpec` 检查实体、时间、动作及组件；缺有效声明回 HTML。 |
| `video.shot-goal` | `CreativeScenes.attemptShot` 形成创意 goal，`NewsDirectorExecutionStage` 形成普通/返工 goal；system 是 shot-director 资源 | 创意调用已有 `story`、引用到的 facts、对应 motifs、shot/actions/world、在地时间、锚点，失败返回 feedback/旧作；旧调用主要靠 `read_shot_brief` 拿完整任务卡。只在当前镜头授权写文件，非交付权限。 |
| `video.creative-qa` | `P/review/creative-review.md` + `P/creative/shot-acceptance.md`（`QualityReviewer.CREATIVE_REVIEW_SYSTEM`） | scope + 样本时间/镜号/分镜/事实 + PNG 联络表；→ verdict/dimensions/hard/findings/repairTargets；`CreativeReview` 结构和过闸门槛、`CreativeScenes` 技术闸。局部结论不能泛化到整片。 |
| `video.scene-visual` | `P/review/shot-visual-frame.md` + `P/review/shot-visual-frame-request.md` | 单镜材料 + PNG → 视觉项；图片或模型缺失显式降级到无图路径，不等于创意审核通过。 |
| `video.review-arbitration` | `QualityReviewer.arbitrateWithJev` 的结构化问题 | scope、target、刚才输出的报告 → 文本结论自洽/不自洽；不看图，不是第二次事实审稿。 |
| `video.director-repair` | `P/creative/director-repair-select.md`（`DirectorRepairAgent`）+ 工具 | 已有候选和返工诉求 → 候选序号；调用方拒绝超出范围，不改素材和时序。 |
| `shared.research-l1` | `P/research/data-summary-l1.md`（`AgentscopeResearchAgent.SYSTEM_PROMPT_L1`） | 轻量研究输入 → 可审计 JSON，区别于 ReAct 调研。 |
| `article.audit-local` | `P/toutiao-article/editorial-review.md` + `P/toutiao-article/local-review-addendum.md`（`ArticleAutoContent.LOCAL_REVIEW_SYSTEM`） | `{body,brief,draft,offers}` → 编辑质量问题可按 part/段号发给定向修复；旧入口仅审稿资源。 |
| `article.repair-local` | `P/toutiao-article/local-editorial-repair.md` + 动态 profile/voice，或 `P/toutiao-article/local-number-repair.md` | 目标段、相邻段、问题和卡，或目标原句、引文和无依据数字 → 局部替换；补丁重新走全文契约。 |
| `article.semantic-review` | `P/toutiao-article/semantic-review.md`（`ArticleQualityReviewService.SYSTEM`），与作者侧审稿不同 | title、promptVersion、batch-local bodyBlocks、claim/evidence ID 和引文 → 每个 claim 的 verdict + 编辑分；20 claims/批、每批至多两次（默认），单独计量。 |
| `trend.visual-distill` | `P/trend-learn/visual-distill.md` + Java 前缀（卡片 JSON、日期、styleId） | 当日技法卡 → `tokens.css` / `profile.json` / `skeleton-rules.json`；只写候选目录，登记仍由人工完成。 |
| `video.reflect` | `P/review/repair-diagnosis.md`（`QualityReviewer.REFLECT_SYSTEM`） | 失败报告、分镜及可选截帧 → 带定位的返工建议；本阶段不决定 PASS。 |

## 共同模型出口、环境与维护

- `OpenAiModelClient.payload` 实际发送 `model` 和 `messages=[system,user]`；图像路由只是把同一 user 内容变成 text + PNG。思考强度先读当前模型 JSON 的 `reasoning.effort`（`resources/model/*.json`，按上游 `model` 名匹配），未登记或未声明再退回 `heron.model.reasoning-effort`，都未配置就不发送 `reasoning_effort`；温度可选，先读 `heron.model.temperature.<stage>`，再退回 `heron.model.temperature`，只接受 0–2，未配置就不发送该字段。不主动发送 `max_tokens` 或 `response_format`；JSON 靠 prompt 与本地 parser/validator，不假设供应商 JSON 严格模式。
- `OpenAiModelClient` 付费生产路径有 callId、模型、用途、输入输出 token、耗时及成本闸；`chatWithoutUsage` 不写生产 ledger。`AgentRuntimeConfig` 现有 AgentScope 生成上限 24576、默认 low reasoning effort；`ShotDirectorAgent` 最多 6 次迭代且有超时/工具预算，每次工具返回再追加到对话。本文不记录 URL 凭据、输入正文、牌照素材或 HTML 工作目录数据。
- Definitions 用 Git blob/提交；实际 system 需要对拼接后的 UTF-8 字符串取 SHA-256；动态上下文另用冻结产物、上下文 ID、已有 `inputHash` 或样本哈希。不能用文件哈希或总输入哈希冒充 system hash，也不能把成功产物的 hash 认作完整失败轨迹。Article 阶段缓存采用已有 prompt 版本指纹；视频 Creative 产物有父链与 `inputHash`，旧兼容调用、Agent 的完整工具序列不能从一个资源文件重建。
- `AGENTS.md`、`CLAUDE.md`、`.claude/agents/`、`.codex/skills/` 属开发指令；demo MCP sampling handler 和 `data/tools/model-stub.mjs` 是演示/测试，不当作产品 Prompt。`data/creative-knowledge` 保存方法母本与可执行配方，只有进入 Java 按任务筛选的货架/候选的卡才会间接传入模型；原始文件存在不代表全量注入。

## 质量审查与改写（2026-12-10）

完整评分卡、22 份抽查分数和 8 份前后对照见 [`prompt-quality-review.md`](prompt-quality-review.md)。本节只记资源级事实，避免把“改写”误当成“已验证效果”。

- 本轮改写 8 份：`creative/director-repair-select`（685 字符）、`review/shot-visual-frame`（413）、`creative/storyboard-repair`（883）、`trend-learn/selection`（1353）、`knowledge-explainer/selection`（1130）、`toutiao-article/semantic-review`（1321）、`creative/scene-plan`（1297）、`research/data-summary-l1`（679）。
- 改写只增加角色、完成标准、判断流程、输出边界、示例或自检，没有改字段名、枚举、模板占位符、Java DTO/Parser/Validator。
- 同轮对 57 份资源做 Markdown 格式归一：独立 system 补一级标题与分节，片段/请求模板用 `##`；标题前后空行、段落单空行、文件末尾换行；只改排版，不增删规则。
- 对 7 份判断型提示词补正例/反例：标题方向、审稿分级、策略假设、选题淘汰、事实核验、母题设计、技法卡；示例只示范判断，不携带生产候选事实。
- 对 6 份复杂提示词补工作流/检查点：`narrative`、`visual`、`treatment`、`editorial-review`、`quality-review`、`curator`；只把已有标准变成可执行顺序，不新增业务规则。
- 对 9 份高风险提示词补“常见借口→驳回”或“红旗”：叙事、视觉、Treatment、L3 审稿、事实核验、发布策展、独立审稿、技法卡、资讯选题；只复述已有规则。
- 9 个公开 Agent/Skill 仓库的学习笔记收录在 `docs/learning/agent-skills/README.md`，按“值得学 / 不要照搬 / 落到 Heron”记录。
- 未改：A 级提示词（`shot-director`、`narrative`、`visual`、`treatment` 等）、B 级但契约完整的提示词（`curator`、`hypothesis`、`news-explainer/selection` 等）、片段型资源（`data-board/columns/*`、请求模板、局部补丁），以及未接入生产的 `auto_review.md`。
- 评分是人工工程审查，不是模型跑分；真实结构化输出成功率、盲评和成本仍未测量。
