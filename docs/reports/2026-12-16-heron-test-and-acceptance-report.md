# Heron 2026-12-16 统一验证与产出验收报告

> 范围：`dev` 分支当前工作区（`5518e01c2` 及未提交改动）+ `heron-ui` 工作区。仅在本地开发环境执行，未触碰生产 `8080` / `heron_prod`。  
> 原则：只记录真实执行过的命令和输出；历史真实产物单独标注，不冒充本次重跑。未执行的项明确写「未运行」。

## 1. 本轮改动清单

### 后端（`ruoyi-modules/ruoyi-heron`）

- 同篇修订：`POST /heron/article/projects/{id}/production-runs/{runId}/rework`，校验最新冻结版本、段落数量/长度与必须变化，沿原 Run 冻结证据重跑正文/审核并写 `previousVersionId` 谱系（`ArticleProjectController`、`ArticleLaunchService`、`ArticleStageNodes`、`ArticleStageFreeze`、`ArticleStageSupport`）。
- 冻结包图片内联预览：`GET /heron/article/versions/{versionId}/preview-images`，仅读取当前版本与当前生产任务的 RENDER ZIP 并校验指纹/归属/大小（`ArticleStudioController`、`ArticleVisualService`、`ArticleSandboxPublisher.validatedImages`）。
- 图片审核到组包指纹传递：`ArticleImageSources.VerifiedImage.verificationSha256()`、`ArticleImageSources.retain/loadVerified`、`ArticleBundleService.Selection`、`ArticleVisuals`；`assets.json` 写入 `retrieved_at`，发布前校验 `rights_status` 和 MIME。
- 语义复核 v3 全文覆盖：`ArticleQualityReviewService`（`heron-article-semantic/3`，fullReview 附带来源全文、`editorialSuggestions` 与严格结构校验）、`semantic-review.md`、`ArticleQualityProperties`。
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
