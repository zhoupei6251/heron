# Heron 2026-12-16 统一验证与产出验收报告

> 范围：`dev` 分支当前工作区（`5518e01c2` 及未提交改动）+ `heron-ui` 工作区。仅在本地开发环境执行，未触碰生产 `8080` / `heron_prod`。  
> 原则：只记录真实执行过的命令和输出；历史真实产物单独标注，不冒充本次重跑。未执行的项明确写「未运行」。

## 1. 本轮改动清单

### 后端（`ruoyi-modules/ruoyi-heron`）

- 同篇修订：`POST /heron/article/projects/{id}/production-runs/{runId}/rework`，校验最新冻结版本、段落数量/长度与必须变化，沿原 Run 冻结证据重跑正文/审核并写 `previousVersionId` 谱系（`ArticleProjectController`、`ArticleLaunchService`、`ArticleStageNodes`、`ArticleStageFreeze`、`ArticleStageSupport`）。
- 冻结包图片内联预览：`GET /heron/article/versions/{versionId}/preview-images`，仅读取当前版本与当前生产任务的 RENDER ZIP 并校验指纹/归属/大小（`ArticleStudioController`、`ArticleVisualService`、`ArticleSandboxPublisher.validatedImages`）。
- 图片审核到组包指纹传递：`ArticleImageSources.VerifiedImage.verificationSha256()`、`ArticleImageSources.retain/loadVerified`、`ArticleBundleService.Selection`、`ArticleVisuals`；`assets.json` 写入 `retrieved_at`，发布前校验 `rights_status` 和 MIME。
- 语义复核全文覆盖（`heron-article-semantic/3`）：`ArticleQualityReviewService`（`heron-article-semantic/3`，fullReview 附带来源全文、`editorialSuggestions` 与严格结构校验）、`semantic-review.md`、`ArticleQualityProperties`。
- 局部修复与审核结果：`ArticleAuditor` / `ArticleAutoContent` 的 `reviewedDraft` / `reviewedOffers`、`ArticleDrafter.registerExactQuotes`。
- 视频交付闸契约：`VibeFinalStages` 使用冻结 `plan` 的 `coverBrief`；`VideoDeliveryOrchestrator.coverBrief` 可见性调整；`VideoProductionChecks.validMeasurement` 按字段校验 `video_signal` / `narration_mode` / `cover`（支持旧计数与新 `freezeSpans(startSec/endSec/shotIds)`，非法结构报 `news_checks_invalid`）；`VideoProductionDomain` 配套字段。
- 回归测试：新增 `ArticleReworkRegressionTest`（4）、`ArticleImageHandoffRegressionTest`（5）、`ArticleSemanticCoverageRegressionTest`（4）、`VideoDeliveryChecksRegressionTest`（5）；更新 `ArticleAutoContentTest`、`ArticleBundleServiceTest`、`ArticleVisualsTest`、`ArticleLaunchServiceTest`、`ArticleQualityReviewServiceTest`。
- 测试夹具路径修正：`src/test/resources/prompt/illustration/test-styles` 移至 `src/test/resources/style-fixtures/illustration/test-styles`（并更新 `StyleCardRegistryTest` 3 处引用）。原因：测试资源目录顶层的 `prompt/` 遮蔽了主资源 `prompt/`，使 `PromptGoldenContractTest.productionPromptsAreWellFormedMarkdown` 只扫描到 6 个测试 md 文件而不是 70 个主提示词文件。
- 迁移：`ruoyi-admin/src/main/resources/db/migration/V20261216043000000__article_repair_trace_kind.sql`，扩展 `ck_article_artifact_kind` 放行 `REPAIR_TRACE` 并保留既有全部 kind；未改历史迁移。

### 前端（`heron-ui`）

- `src/api/heron/article/index.ts` 与 `types.ts`：`reworkArticleRun`、`listArticlePreviewImages`、`ArticlePreviewImage`、`ArticleEvidenceSegment` 等；`topic/types.ts` 加 `supplementarySources`。
- 新增 `src/views/heron/article/studio/ArticleFigure.vue`、`ReviewNotes.vue`、`review-notes.ts`、`review-notes.test.ts`；修改 `ArticlePreview.vue`、`studio/index.vue`（同篇修订标签、预览图加载、版本/证据/审稿定位、发布记录、竞态防护）。
- `work/ArticleRunDetail.vue`（阶段尝试历史、重试门控、预览 signal）、`ArticleRunDialog.vue`（策略计划展示、高级选项折叠、补充来源校验）、`work/index.vue`、`work/launch.test.ts`。
- `article/publish/index.vue`（按 query 选择项目/版本）、`intake/radar/index.vue`、`video/production/index.vue`、`task-state.ts` 与 `task-state.test.ts`。

### 文档

- 新增 [双线生产交付架构](../architecture/2026-12-16-article-video-delivery-architecture.md)、[GitHub 参考项目借鉴与落地](../architecture/github-reference-adoption.md)、[Vibe 交付参考对照](../architecture/vibe-reference-evidence.md)、本报告。
- 更新 `docs/plans/README.md` 索引。

## 2. 自动化验证（本次真实执行）

| 项目 | 命令 | 结果 |
| --- | --- | --- |
| 后端编译 | `mvn -q -pl ruoyi-modules/ruoyi-heron -am test-compile -DskipTests` | 通过（EXIT 0，早前执行） |
| 后端全量测试 | `mvn -B -pl ruoyi-modules/ruoyi-heron -am test` | **BUILD SUCCESS**；`ruoyi-heron` 模块 **2040 tests, 0 failures, 0 errors, 9 skipped**；reactor 上游模块合计 178 tests 全过 |
| 护栏/回归子集 | `bash script/bin/guard-tests.sh` | **BUILD SUCCESS**；30 tests, 0 failures, 0 errors, 0 skipped |
| 后端打包 | `mvn -B -pl ruoyi-admin -am -DskipTests package` | **BUILD SUCCESS**；`ruoyi-admin/target/heron.jar` 生成（195.0 MB） |
| 迁移检查 | `bash script/bin/check-migration-versions.sh` | 通过：60 个脚本，与 `origin/main` 无版本号冲突 |
| 前端类型检查 | `pnpm exec vue-tsc --noEmit` | 通过（EXIT 0，早前执行） |
| 前端单元测试 | `pnpm exec vitest run src` | **12 files passed, 59 tests passed**（EXIT 0） |
| 前端 lint | `pnpm lint` | 通过（EXIT 0） |
| 前端构建 | `pnpm build` | 通过（EXIT 0） |
| diff 空白检查 | `git diff --check`（heron 与 heron-ui） | 通过（EXIT 0，早前执行） |

说明：

- 直接运行 `pnpm exec vitest run`（不带 `src`）会额外扫描 `.claude/skills/hallmark/scripts/*.test.mjs`（通过目录链接进入的 skill 脚本，不是项目测试，依赖项目自带的 Node test suite），出现 15 个 “No test suite found” 失败；项目自身测试以 `vitest run src` 为准，全部通过。
- 全量测试首次运行出现过 1 个失败：`PromptGoldenContractTest.productionPromptsAreWellFormedMarkdown`（扫描到的提示词资源 < 50）。定位为测试资源 `src/test/resources/prompt/` 与主资源 `src/main/resources/prompt/` 同名遮蔽，移动测试夹具并删掉 `target/test-classes/prompt` 残留后重跑全量通过（见第 1 节）。
- 后端测试为模块单测与 Spring 上下文测试；其中 9 个 skipped 是仓库既有条件跳过。

## 3. 本轮新增回归覆盖点

| 测试类 | 用例数 | 覆盖内容 |
| --- | --- | --- |
| `ArticleReworkRegressionTest` | 4 | 同篇修订创建新 Run、沿用冻结证据、`previousVersionId` 谱系、过期版本拒绝、未改稿拒绝 |
| `ArticleImageHandoffRegressionTest` | 5 | 审核选图 `verificationSha256` 传递到组包；CDN URL/时间变化不导致指纹抖动；被修改/无授权/坏格式图在冻结前被拒 |
| `ArticleSemanticCoverageRegressionTest` | 4 | 语义复核 fullReview 携带全文与截断标记；`editorialIssues`/`editorialSuggestions` 严格校验；旧 schema 兼容路径 |
| `VideoDeliveryChecksRegressionTest` | 5 | `narration_mode` / `cover` / `video_signal` 字段契约；新 `freezeSpans` 与旧计数兼容；畸形/错位字段报 `news_checks_invalid` |

## 4. 真实产出验收

### 4.1 本次重跑情况

本轮**未重跑**需要真实凭据/长时间执行的端到端产出（20 题图文基线、完整视频真渲染）。原因：统一验证按用户要求集中在自动化测试与打包，且真实跑批涉及外部模型/图片源调用与 dev 库写入，未在本次执行。`.env` 中存在真实模型/图片源/发布相关变量（仅确认变量名存在，不记录、不输出其值）。

因此本节只引用仓库内已记录的历史真实产物，并明确其边界：

### 4.2 历史视频真实产出（2026-12-03，见 `docs/architecture/golden-video-benchmark.md`）

- 运行：`2026-12-03 | math（重跑 28）| mystery | vertical-60-90s`。
- 产物 ID：`a1-e08d8d99-7ef2-4c4a-bcf6-67170acb68f2`。
- 结果：15/15 镜 + 开场 + 整片审片 PASS；整片审片 score 84.25。
- 程序指标：帧间差 1.015；最长静止 0.43s；LUFS −16.2；`measure --gate` 退出码 1，原因仅为响度口径（Java 混音目标 −16±1 vs 平台基准 −14±1），不是画面/时长失败。
- 边界：这是 2026-12-03 的历史记录，不是当前 HEAD 重跑；当前 HEAD 未重新做全题材真渲染。

### 4.3 历史图文产物

- `personal-ai-context/deliverables/article-preview-2026-12-04-v3/` 保存早期图文预览冻结包（`article.json`、`article.zip`、`bundle`、`quality-report.json`）。
- `personal-ai-context/deliverables/article-eval/baseline-20261214{,b,c}/` 仅有 `cases/` 等样本片段，未见完整 `scores.csv`；不能作为完整基线或真实产出验收依据。
- 本次新增的同篇修订、内联预览、语义复核全文覆盖和图片指纹 handoff 目前只有单元/回归测试覆盖，**尚未**在真实模型 + dev 8085 环境做端到端产出验收。

## 5. 未完成项与待办

| 项 | 状态 | 说明 |
| --- | --- | --- |
| P0 20 题图文基线评测 / 人工盲评 | 未运行 | 入口：`mvn -pl ruoyi-modules/ruoyi-heron -Plive -Dtest=ArticleEvalBatchTest -Dheron.article.eval=true test`；历史基线不完整 |
| P4 质量分校准、P5 表现反馈回流格式选择 | 未实现 | `ArticleMetricService` 目前按 `angleHash` 聚合展示，`ArticleFormatSelector` 尚未消费策略统计 |
| P6 信息图 | 未开始 | 等基线数据后再进入 |
| 真实单篇图文端到端（dev 8085 + 真实模型） | 未运行 | 需真实凭据、dev 服务与时间 |
| 视频 5 题材真渲染与最新版复验 | 未运行 | 仅有 2026-12-03 历史 math 真实验收记录 |
| 视频自动/选题池四类证据入口 | 部分 | 视频引擎与手工入口支持四类；`TopicVibeLaunchService` 仍只覆盖 NEWS_EXPLAINER |
| 自动发布真实平台出口 | 未启用 | 发布默认人确认；平台凭据未接入前只走 `sandbox` |

其他说明：

- `codebase-memory-mcp` 在本机 CLI 报告 “pre-coordination or unverified CBM generation is active”，本轮按规则降级为源码 Read/Grep 核实，未绕过该状态。
- 未提交任何 commit（用户未要求）；工作区包含上述代码、测试、迁移和文档改动，需人工审阅后再提交。

## 6. 复现命令

```powershell
# 后端
mvn -B -pl ruoyi-modules/ruoyi-heron -am test
bash script/bin/guard-tests.sh
mvn -B -pl ruoyi-admin -am -DskipTests package
bash script/bin/check-migration-versions.sh

# 前端（在 ../heron-ui）
pnpm exec vue-tsc --noEmit
pnpm exec vitest run src
pnpm lint
pnpm build
```

## 7. 2026-12-17 追加验证（文体闸修复、命名清理与 dev 真实重试）

> 同样只在本地 dev 8085 + `heron_dev` 执行，未触碰生产。

### 7.1 文体闸（`ai_slop`）修复闭环

- 根因：首轮真实 Run 的 `quality.audit` 因 3 处 `ai_slop` 命中（阈值 2）失败；旧 `v2RepairTargets` 只映射无据事实 Claim，3 条 `BLOCK_COVERAGE` 不驱动改写，导致无修复目标直接终止。
- 修复：`ArticleClaimGate` 逐段记录 `SlopHit(paragraph, matched, pattern)` 并写入 audit JSON 的 `slopHits`；`ArticleRepairer.claimRepairTargets` 保留无据事实 Claim 优先（最多 4 个目标），再把 `ai_slop` 命中按段落聚成单段 `ReviewTarget`（如「文体闸命中『这意味着』2 处」），复用既有 `repairReviewTargets → 复审` 循环、预算与同项去重；阈值/词表未改。新增 `ArticleStyleGateRepairRegressionTest`（3 个用例）。

### 7.2 命名清理与数据库迁移

- 代码/配置/前端/脚本：移除 Heron 自有的 `v2/v3` 后缀命名，统一为当前语义名：图版本 `article-dag`/`article-legacy`，缓存 `article-stage-cache`，业务线 `article_line`，图版/审计/评测标识 `article-claim-*`、`baselineVersionId`/`candidateVersionId`、`BASELINE/CANDIDATE`，Topic `article_line:article`/`topic`/`topic-ingest`；`script/dev/topic-launch-v3.mjs` → `script/dev/topic-launch.mjs`；本地产物目录 `data/article-v2` → `data/article-artifacts`。
- 迁移：`V20261217033139736__rename_article_contract_names.sql`，重命名的结构与值见[交付架构 §4](../architecture/2026-12-16-article-video-delivery-architecture.md#4-统一项目--run--task-与产品化)。首次执行因新 CHECK 名 `ck_article_claim_status` 与库内既有同名约束冲突失败；还原该迁移已执行的部分 DDL、删除失败历史行并将约束名改为 `ck_article_claim_audit_status` 后，Flyway 在 dev 重新应用成功（同时应用了并行工作区的 `V20261217033406755__drop_heron_reference_card.sql`）。
- dev 库应用后核对：`heron_article_claim_audit` 9 行 `schema_version=heron-article-claim-report` 且报告 JSON `schema` 同步；评测表列已为 `baseline_version_id`/`candidate_version_id`；任务 `biz_type=article_line` 64 行、`graph_version=article-dag` 60 / `article-legacy` 4；生产线 lane 1 行；决策 `route_key=article_line:article` 52 行；快照 `strategy_version=topic` 38 行；信号 `topic-ingest` 2 行；工件 metadata 与视觉 spec 模板版本已更新。历史冻结 `input_json`、`sys_oper_log`、历史 `heron_task_attempt.error_code=article_auto_v2_gate` 2 行按审计证据保留未改写。
- 文档：更新[双线生产交付架构](../architecture/2026-12-16-article-video-delivery-architecture.md)与[Vibe 交付参考对照](../architecture/vibe-reference-evidence.md)中的当前名；历史计划文档及其文件名保留，作为带日期的历史记录。

### 7.3 验证命令与结果

| 项目 | 命令 | 结果 |
| --- | --- | --- |
| 迁移守卫 | `bash script/bin/check-migration-versions.sh origin/main` | 通过：62 个脚本，无撞号/改写 |
| 后端定向回归 | `mvn -B -q -pl ruoyi-modules/ruoyi-heron -am -Dtest='ArticleStyleGateRepairRegressionTest,ArticleAutoContentTest,ArticleStageServiceTest,ArticleClaimProjectionServiceTest,ProductionBriefTest,NewsScriptContractTest,StoryPlanContractTest,ArticleRunPlanProviderTest,ArticleClaimAuditServiceTest,ArticleVisualServiceTest,TopicDecisionServiceTest,ArticleMetricServiceIdempotencyTest' -Dsurefire.failIfNoSpecifiedTests=false test` | 退出码 0 |
| 护栏/回归子集 | `bash script/bin/guard-tests.sh` | **BUILD SUCCESS**；63 tests, 0 failures, 0 errors |
| 后端全量测试 | `mvn -B -pl ruoyi-modules/ruoyi-heron -am test` | 2069 tests, **1 failure**, 9 skipped；唯一失败为 `PromptGoldenContractTest.productionPromptsAreWellFormedMarkdown:173 reference-cards/video/heron-kit/backdrop.md 应以 Markdown 标题开头`，来自并行工作区未提交的参考卡提示词文件，不是本次清理/修复引入；其余 2068 项通过 |
| 后端打包 | `mvn -B -q -pl ruoyi-admin -am -Pdev -DskipTests clean package` | 退出码 0，生成 `ruoyi-admin/target/heron.jar` |
| 前端类型检查 | `pnpm exec vue-tsc --noEmit` | 退出码 0 |
| 前端 lint | `pnpm lint` | 退出码 0 |
| 前端单测 | `pnpm exec vitest run src` | 12 files passed, 59 tests passed |
| 前端构建 | `pnpm build` | 退出码 0 |

补充：本地 `ruoyi-admin/target` 原先残留已删除的 `ReferenceCardController/ReferenceCardManagementService` class，导致一次启动失败；执行 `clean package` 后重新打包解决（并行工作区已删除这些类）。启动时 `PublisherCapabilityProbe` 的 ERROR 是 dev 环境浏览器 profile 未配置的自检日志，未阻断启动与图文 Run。

### 7.4 dev 真实重试结果（8085 / `heron_dev`）

- 重试入口：`node script/dev/topic-launch.mjs --retry 2133382617486217216`。首次重试因产物目录仍为 `data/article-v2` 而报 `article_artifact_invalid`（策划产物不可读）；将目录更名为 `data/article-artifacts` 后再次重试成功进入 `quality.audit`。前两次失败是路径迁移遗漏，不是闸放宽。
- 日志证据（本次真实运行，2026-12-17）：
  - `图文证据门禁未过 issues=[模板腔/空话命中 3 处，上限 2]`；
  - `图文文体闸修复目标 paragraphs=[1, 3, 13] hits=3 targets=3`；
  - 3 次单段修订调用（12.2s / 8.8s / 6.1s）后 `图文局部修订待复审 round=1 kind=EDITORIAL paragraphs=[1, 3, 13]`；
  - 复审与门禁通过后全量语义复核 `semantic=19/19 complete=true batches=1 failed=0`；
  - `图文冻结完成 versionId=2133419041594007552 bundleArtifactId=2133419044886536192 finalStatus=PUBLISH_READY`；
  - `Run 已成功收口 taskId=2133382617238753280 attempt=3 node=bundle.freeze`，Run `2133382617238753280` 状态 `succeeded`、progress 100。
- 落库核对：节点任务 `research.fetch → editorial.plan → draft.compose → visual.acquire → quality.audit → bundle.freeze` 全部 `succeeded`，`quality.audit` `attempt_count=3`；新版本 `review_status=pending`；`heron_article_claim_audit` `version_id=2133419041594007552`、`status=PASS`、`schema_version=heron-article-claim-report`；最终稿正文中「这意味着」「不是单年促销」「而是」「值得注意的是」均为 0 处。
- 运行结束后出现一条 `ProductionArtifactService.clearStageWorkDirectory` 清理阶段工作目录的告警（Run 已成功收口之后），未影响成功状态；本次未改动该内核清理逻辑。
