# Heron 双生产线架构（图文 + Vibe 视频）

> 更新：2026-12-17。本文按当前 `dev` 源码重写，覆盖统一选题、两条独立生产线、题材策略、质量门禁与终态、发布准入。
> 关联：[2026-12-16 交付架构](2026-12-16-article-video-delivery-architecture.md)、[GitHub 参考项目借鉴](github-reference-adoption.md)、[首次生产手册](../operations/first-production-runbook.md)。

## 1. 三个维度必须分开

| 维度 | 取值 | 谁决定 | 冻结在哪 |
| --- | --- | --- | --- |
| 产品线 | `ARTICLE` / `VIDEO` | 选题决策 / 人工创建入口 | `heron_topic_decision.line`、Run `input_snapshot` |
| 内容题材（策略） | 图文 12 种（`HOT_NEWS`…`EXPLAINER`）；视频 4 种（`NEWS_EXPLAINER`/`DATA_BOARD`/`TREND_INSIGHT`/`KNOWLEDGE_EXPLAINER`） | 人工指定优先；否则按关键词、来源类型确定性分类并记录置信度与理由 | 图文 `input_snapshot.topic` + `topicConfidence` + `topicReason`；视频 `selection.line` |
| 表现形式 | 图文：格式档案（`standard`/`data-story`/…）、图源链、插画/程序化绘图；视频：模板/Profile、镜头、动画、音轨模式 | 题材策略推荐 + 人工覆盖 + 导演/策划 | `formatProfile` / `selection.templateId` / `assets` Profile |

规则：来源类型只决定**证据形态与取证闸**；不再让来源类型或模板名隐式决定所有表达。策略 ID 必须来自登记表，模型不能自造不可验证的策略 ID。

## 2. 统一选题流（自动 + 人工）

```
来源采集/人工接入 ─▶ heron_topic / heron_topic_source / heron_topic_signal
        │
        ├─ 自动：TopicFeatureScorer 打两线分 + 账号画像适配 ─▶ SnapshotItem（ELIGIBLE/HOLD/REJECT）
        │        elapsed ─▶ TopicDecisionService.decide（冻结 line/angle/sourceType/routeKey/reasonJson）
        │        elapsed ─▶ TopicArticleConsumer / TopicVibeConsumer（按 consumer-mode + allowlist 灰度）
        └─ 人工：TopicController.decideItem ─▶ Decision ─▶ /decisions/{id}/article-runs 或 /vibe-runs

Decision ─▶ TopicArticleLaunchService ─▶ ArticleLaunchService（图文 Run）
         └▶ TopicVibeLaunchService    ─▶ VideoWorkServiceImpl ▶ ProductionService（视频 Run）
```

- 自动与人工最终进入**同一个**启动应用服务与正式生产服务；人工指定的产品线（Decision.line）与题材（命令的 `topic`/`genre`）优先并冻结；自动分类记录 `topicSource=auto`、`topicConfidence`、`topicReason`。
- 图文题材分类（`ArticleTopicStrategy.classify`）：
  - 关键词命中每个 +2；来源类型吻合且有关键词命中时 +1（避免任意新闻都撞到第一个 `HOT_NEWS`）。
  - 同分依次按来源类型吻合、命中数、定义顺序打破，并把候选列表写进 `reason`。
  - **无关键词命中**按来源回退：`dataset/trend → DATA_STORY`、`knowledge_pack → KNOWLEDGE`、其余 → `EXPLAINER`，置信度 0.35，不再默认 `HOT_NEWS`。
  - 置信度范围 0.30–0.95；人工指定恒为 1.0、`topicSource=explicit`。
- 图文格式绑定：未显式指定 `formatProfile` 时，优先取题材策略 `applicableFormats` 中第一个已登记档案（`ArticleTopicStrategy.preferredFormat`），否则退回 `ArticleFormatSelector`。显式格式始终优先。
- 视频路由（`TopicVibeLaunchService.Route`）：

| 冻结 `sourceType` | 视频题材/路径 | 选择（`EditorialSelection`）关键字段 | 启动前置证据 |
| --- | --- | --- | --- |
| `NEWS`/`HOT`/`RSS` | `NEWS_EXPLAINER` | `candidateId` + `sourceEvidenceIds`（证据条目 ID） | 冻结 HTTPS 正文且 `bodyStatus=FETCHED` |
| `TREND` | `TREND_INSIGHT` | `dataSourceKey = sourceItemId`（数据集键）、`LineStyle.TREND` | 冻结 `trend` 来源条目；**不要求新闻 URL/HTML** |
| `KNOWLEDGE_PACK` | `KNOWLEDGE_EXPLAINER` | `dataSourceKey = sourceItemId`（知识包 id）、`sourceEvidenceIds = entryIds` | 冻结条目不空（拒绝整包当证据） |
| `DATASET` | `DATA_BOARD` | `dataSourceKey` + `story`（story/1 策划结论） | 冻结 `dataset` 来源 + Decision `reasonJson.videoSelection.story` |
| 任意 | 人工 `genre` 与来源不一致 | — | 409 `topic_vibe_genre_mismatch`，不能换用另一类证据 |

> 当前限制：`DATASET → DATA_BOARD` 的 story 需要上游在决策 `reasonJson.videoSelection` 冻结；缺失时返回具名闸 `topic_vibe_story_missing`，不会退回 NEWS_EXPLAINER。数据看板故事规划（LLM）不应放在启动事务里，已在下一步计划中拆到预策划步骤。

## 3. 图文生产线

### 3.1 六阶段 DAG（`article-dag`）

`research.fetch → editorial.plan → draft.compose → visual.acquire → quality.audit → bundle.freeze`

- **Run 创建冻结**：`title/url/selector/sourceType/evidenceKey/entryIds/version/intent/topic/topicSource/topicStrategyVersion/topicConfidence/topicReason/formatProfile*/accountId/provider 链/supplementarySources`。
- **阶段缓存**：`ArticleStageCacheService` 按任务血缘 + 输入哈希 + 配置指纹复用；指纹包含格式哈希、画像哈希、题材策略、质量闸/语义复核版本。
- **题材策略**：`prompt/article/topic-strategies.json`（`article-topic-strategies/1`，12 题）包含编辑目标、读者、角度、叙事、证据要求、配图、质量维度、适用格式、禁止项、关键词、来源类型；策划阶段按冻结 `topic` 注入 Prompt。
- **格式档案**：`prompt/article/article-formats.json`（`article-format/9`，8 档）决定段数/字数/配图区间、卡片数、叙事与 `GatePolicy`（阈值、AI 腔上限、编辑分权重、`earlyStake`、`minNumbers`）。

### 3.2 质量审核：结构、硬软门与终态

- `ArticleQualityGate` 输出结构化 `Issue`：`issueId / severity(BLOCKER|MAJOR|MINOR) / type(FACT_EVIDENCE|STRUCTURE|PLATFORM_FORMAT|VISUAL|EDITORIAL|READABILITY) / location(title|paragraph:N|paragraphs|visual|article) / detail / repairGoal / needsResearch / blocksPublish`。
  - 硬门（无据/矛盾/引文缺失/平台格式/配图契约/事实未过）→ `BLOCKER`、`blocksPublish=true`。
  - 软门（开头、句长、表达、重复、视觉节奏、编辑建议）→ `MAJOR/MINOR`、`blocksPublish=false`，进入修复提示或带警告通过。
  - 通过语义保持原口径：硬门为空、阻断 must_fix 为空、结构与编辑分达到该格式阈值、AI 腔不超限、事实审核通过。**不降低门槛伪造 READY。**
- `ArticleGateVerdict` 终态（写入 `quality.audit` 输出 `verdict` 与 `qualityVerdict`，并在前端阶段详情展示）：

| 终态 | 条件 | 下一步 |
| --- | --- | --- |
| `READY` | 质量与证据闸全过、独立复核完整且编辑通过、无警告 | 进入发布准入 |
| `READY_WITH_WARNINGS` | 硬门全过，仅剩非阻断建议 | 可进入准入；建议局部润色 |
| `NEEDS_REVIEW` | 独立复核不可用/未覆盖全部主张/证据不足/独立编辑要求修改 | 补独立复核或人工复核，不能自动发布 |
| `BLOCKED` | 存在阻断问题、事实矛盾、作者侧事实闸未过 | 按结构化问题定位做段落级修复后只复审改动部分；必要时补研究 |

- **证据与修复闭环**：`ArticleFactRepairLoop`（≤3 轮，规划→修订→程序校验，同段复发 L1→L3）、`ArticleRepairer`（数字/编辑/文体闸单段修订，整稿修复有篇幅守卫）、预算 `ModelBudget`（调用数、时长）。事实判负规则外审稿结论与 `fact_findings` 不一致时直接拒，不反复重试。
- **增量独立复核**（`ArticleQualityReviewService`，schema `heron-article-semantic/4`）：
  - 主张稳定键 `sha256(审稿模型 | 提示词版本 | 来源摘要 | 类型 | 规范化正文 | 排序引文)`。
  - 同篇修订（rework）时读取上一版本 `SEMANTIC` 产物：键相同的未改动主张复用既有结论，只把新增/改动主张送审；全部主张与标题未变且上版完整时零模型调用复用编辑结论。
  - 模型/提示词/来源摘要任一变化不复用，退回全量复核；覆盖计数仍要求 `reviewed == expected`。
  - 批次失败重试上限 `semanticBatchAttempts`（≤3），失败不写正式审核缓存，`quality.audit` 可重试且保留内容检查点。
- **冻结**（`bundle.freeze`）：FACT/EDITORIAL 独立审稿账本 → `QualityDecision`（`PUBLISH_READY` / `NEEDS_REVIEW` / `NEEDS_REVISION` / `NO_PUBLISH`）→ RENDER ZIP → 版本与任务回写。发布准入 `ArticlePublishAdmissionService` 统一人审/自动真实出口（内容 SHA、最新版本、视觉授权、质量决策；AUTOMATIC 还需 `ENFORCE` 且独立审稿）。

## 4. Vibe 视频生产线

- **统一执行队列**：`creative-engine-enabled=true` 时新任务入 `vibe_video`；冻结快照 `kind` 仍是四类证据来源，执行时由 `VideoLanePipelines` 按 `news_explainer/data_board/trend_insight/knowledge_explainer` 适配取证、写稿与引用/趋势闸，再进入同一 `VideoProductionPipeline` 创意交付。
- **11 阶段 DAG（`vibe-dag/2`）**：`brief.main → evidence.check → director.main → visual.bible → storyboard.main → opening.render → opening.review → scene.render → final.render → final.review → finalize.main`；开场先试片，通过后才烧整片；逐镜审片与定点返工预算；成片混音 −16±1 LUFS、字幕/AIGC/黑场/静止/响度闸。
- **题材差异**：
  - `DATA_BOARD`：story/1 策划结论驱动，数值只走 `facts.*` 占位符，看板模板与数据引用闸。
  - `TREND_INSIGHT`：`TrendAnalysis` 机器判定 + `trendGate`。
  - `NEWS_EXPLAINER`：冻结正文/手工摘要证据 + 逐句引文闸。
  - `KNOWLEDGE_EXPLAINER`：固定版本知识包、选定条目引用闸与许可署名。
- **默认基线**：audio `no_voice`（可切 `voiceover`）、ratio `vertical`、autonomous、visual style `adaptive`；制作单显式选择优先。
- **人工/自动/选题池入口**：`VideoProjectServiceImpl.createRun`、`VideoAutoService`、`TopicVibeLaunchService`（见 §2 表：四类来源正确映射；缺失证据/故事给具名闸）。

## 5. 工程与运行

- **Project → Run（冻结输入）→ Task（阶段/模型/调用账本、attempts、租约、快照）→ Artifact → Version**；DAG Worker 由 `heron.production.worker-enabled` / `dag-enabled` 控制，`ProductionExecutorStatusReporter` 在关闭时显式告警。
- **前端（heron-ui）**：
  - 选题雷达：Decision 列按产品线给「配置图文生产」（题材策略可自动/人工选，展示读者、角度、行文、证据、配图、适用格式、避坑）或「启动 Vibe」（视频题材可自动/人工选，说明来源自洽规则）。
  - 图文运行详情：阶段尝试弹窗展示 `verdict`（READY / READY_WITH_WARNINGS / NEEDS_REVIEW / BLOCKED、原因、阻断/警告计数、下一步动作）。
  - 制作台：预览冻结图与署名许可、审核定位、同篇修订。
- **配置生效口径**（详见 [首次生产手册](../operations/first-production-runbook.md)）：
  - `heron-production.yml` 是基线默认（worker/vibe/自动全关），`application-dev.yml` 覆盖为本机可用（worker/dag/creative/vibe.pipeline 开，`news.auto.enabled=false`，`publish.adapter=sandbox`，题材消费模式 `LEGACY`），`application-prod.yml` 导入 `application-dev.yml` 后叠加生产差异（`article.quality.publish-gate-mode=ENFORCE`、头条自动线按环境变量开、真实发布默认 `live-enabled=false` 且需账号审批）。
- **迁移**：本轮无 schema 变更，未新增/改写 Flyway 迁移。

## 6. 已知限制与下一步

1. `DATASET → DATA_BOARD` 需要上游冻结 `reasonJson.videoSelection.story`；尚未自动生成故事。
2. 真实模型、图源、浏览器登录态与视频渲染环境未在本次会话执行；真实单篇图文与单条成片验收需在配齐凭据的环境跑（见手册）。
3. 图文基线评测（20 题人工盲评）与质量分校准、P6 信息图条件仍未进入。
4. 软门中的聚合编辑分/结构分低于阈值仍按阻断处理（未降低发布门槛）；只对非阻断建议提供 `READY_WITH_WARNINGS`。
