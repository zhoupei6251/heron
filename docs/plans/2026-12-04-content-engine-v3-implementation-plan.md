# Heron 内容生产平台 V3 实施计划

> 状态：可实施，按 WP0 → WP5 顺序推进；本文件是计划，不代表功能已经落地或生产已验收。
>
> 后端基线：`d4d0a8c83af28e29797c0050d17de2f189c678`（`dev`，与参考文档后端基线一致）。
>
> 前端基线：`f319961a5a1a73ddac0defbbf3bd6fd442f8314a`（`dev`）。工作区已有未提交文件，不属于本计划基线。
>
> 参考：`docs/reference/root/gpt_7.md`、`2026-12-03-project-run-task-contracts.md`、`2026-12-03-project-run-task-implementation-plan.md`、`2026-12-03-heron-architecture-stabilization-plan.md`。
>
> 调查方式：当前环境未提供 `codebase-memory` 图谱工具，结论均回退到当前提交源码、Flyway 迁移、前端页面/API 和测试进行定向核验。

---

## 1. V3 裁决

**V3 不再新增一套“大而全”平台，而是完成三件事：Topic 成为两条产线的统一选题入口；图文与 Vibe 共用一个可恢复执行内核；Claim、视觉和发布门禁真正闭环。**

采用以下架构裁决：

1. **Project 分域，执行内核共享。** 保留 `heron_article_project` 与 `heron_video_project`，不建立万能内容表；共享 `Run / RunTask / Dependency / Attempt / Event` 的状态机、租约、重试和查询契约。
2. **复用现有执行底座，不再创建第三套 Run。** 扩展现有 `heron_production_task` 为共享 Run，新增 `project_type` 区分 `ARTICLE / VIDEO`；新增明确的 `article_v3` 业务线，不复用含义已经偏向视频的 `news_explainer`。
3. **Topic 先影子接入，再按产品线、账号灰度。** 采集适配期不自动双写生产，不用 Topic 影子结果额外生成一份内容。
4. **图文采用绞杀迁移。** 先用三个真实执行节点替换“完成后补七条成功记录”，再拆成七阶段；不为了一次性对齐目录而重写全部图文逻辑。
5. **证据闭环采用确定性检查 + 独立语义复核。** 不以窗口覆盖率代替事实证明，不用固定阈值直接卡死全部正文；新门禁先影子评估，再禁止自动发布。
6. **发布边界保持独立。** 复用现有冻结包 SHA、PublishAttempt 与 `UNKNOWN` 对账；共享执行内核不改变“Worker 不回传立即视为失败”的保护语义。
7. **Vibe 质量调参与指标学习不阻塞主切流。** V3 只补失败分类、黄金样例和只读观测；降低重试常量、自动修改提示词、自动驱动生产放到后续版本。

V3 完成后的主链：

```text
现有来源/候选
  → TopicSourceAdapter（保留来源身份、时间、原始指标、证据定位）
  → Topic + Signal
  → 完整输入冻结的 TopicSnapshot
  → 按产品线/账号计算 TopicDecision
  → Reservation（绑定 snapshot + decision + angle）
  → ArticleProject 或 VideoProject
  → Shared Run / RunTask / Dependency / Attempt / Event
  → ArticlePipeline 或 VibePipeline
  → ArtifactRef + Version + QualityDecision
  → 独立 Publish / UNKNOWN 对账
```

---

## 2. 当前代码基线与必须纠正的问题

以下均为当前提交事实，而不是未来能力。

| 领域 | 当前证据 | V3 处理 |
|---|---|---|
| Topic 信号 | `TopicIngestService.java:113-129` 写入 HEAT/RANK，但 `TopicFeatureScorer.score()` 没有使用信号；当前分数主要来自时效、证据状态和题材常量。 | 建立带来源、指标、窗口的信号契约，评分解释必须能回指信号。 |
| Topic 截断 | `TopicSnapshotService.java:49-67` 在评分前按 `last_seen_at + LIMIT` 截断。 | 有界扫描、逐项评分，再按产品线排序截取；记录排除原因。 |
| 快照可复现 | `TopicSnapshotService.java:69-100` 只保存摘要，`input_artifact_id` 未赋值，哈希由字符串拼接生成。 | 保存规范化完整输入、算法版本和输入哈希，快照不可变。 |
| 选题认领 | `TopicReservationService.java:30-96` 只按 Topic 查 ACTIVE 决策；项目由 `ArticleProjectController.java:50-56` 先创建、后消费。 | Reservation 绑定 SnapshotDecision，项目创建与 CAS 消费进入同一应用事务。 |
| Topic 尚未接管产线 | `NewsAutoService.java:421-473` 仍从旧候选/机会建池；`ArticleAutoRunner.java:141-185` 仍直接选择 `HeronNewsCandidate`。 | 来源先双写 Topic，两个消费者经独立开关切换。 |
| 图文 Run 是投影 | `ArticleV2ProjectionService.java:65-86` 在生成结束后创建 Run，并循环完成全部阶段。 | 新路径禁止投影式成功；历史记录显式标记为历史投影。 |
| 图文租约 | `ArticleRunService.java:231-259` 先查 running，再无条件更新为 queued。 | 过渡期增加状态/租约 CAS；共享内核切换后停止该写入路径。 |
| 共享内核领取 | `RunTaskServiceImpl.java:254-290` 使用行锁，但更新没有 ready/queued 状态条件，两个已读到同一 ready 节点的 Worker 仍可顺序创建 Attempt。 | 状态 CAS 成功后才允许创建 Attempt。 |
| 共享内核终结 | `RunTaskServiceImpl.succeed()` 写回失败只返回；`RunCompletionService.java:52-64` 先成功 Run，再成功 Task，未检查 Task CAS 结果。 | Task/Run/Artifact 任一租约或写入失败都回滚整个终结事务。 |
| Vibe DAG | `RunTaskServiceImpl.java:72-84` 中 DIRECTOR 与 EVIDENCE 同依赖 BRIEF。 | DIRECTOR 显式依赖 EVIDENCE，新图版本化，旧 Run 不改图。 |
| 阶段输入 | `StageOutputCache.java:13-22` 按优先级挑一个前序状态；`DagRunWorker.java:179-208` 直接执行该节点。 | 输入按显式依赖解析；Vibe 串行适配器保留现有状态形状。 |
| Claim 数字匹配 | `ClaimExtractor.java:61-74` 与 `EvidenceSnapshot.java:36-47` 使用无数字边界的 `contains`。 | 数字/日期采用边界与上下文匹配，补 `3.2/13.2`、`20/120` 反例。 |
| 段落覆盖 | `ClaimVerifier.java:49-88` 以若干窗口的相似词数形成 `BLOCK_COVERAGE=SUPPORTED`。 | 覆盖数据只作风险指标；事实性结论需结构化 Claim 与语义复核。 |
| 视觉 Claim | `ArticleVisualService.java:97-108` 固定写入空 `claimIds`；`ArticleDocument.java:35-42` 提供字段但没有绑定。 | 按 blockId 从 ClaimLedger 绑定；DATA_CARD 等事实视觉必须非空。 |
| 人工换图 | `ArticleVisualService.java:185-193` 只改 asset/caption 与 UNKNOWN。 | 校验资产存在性、规格 Claim 完整性和权利证据，失败关闭。 |
| 审稿独立性 | `ArticleReviewService.java:79-109` 只在结果中报告 `allReviewersIndependent`，不参与 `publishAllowed`。 | 独立 FACT/EDITORIAL 复核成为自动发布硬门。 |
| 前端 | `heron-ui/src/views/heron/topic/radar/index.vue` 以手工输入快照 ID、产品线进行改判/认领；Run API 分散在 `api/heron/article`。 | 改为 SnapshotDecision 驱动，复用共享 Run 控制台。 |

另有两个迁移时必须保留的约束：

- `heron_article_run / heron_article_task` 与 `heron_production_task / heron_run_task` 当前是不同物理模型，不能只统一 Java 接口名称就宣称统一。
- `heron_artifact` 当前要求 `project_id`、`run_id` 非空（`V20261203160000000__artifact_catalog.sql:4-17`），不能直接拿来表示尚未创建项目的 TopicSnapshot。

---

## 3. 目标契约与数据模型

### 3.1 共享执行身份

新增明确枚举/值：

- `project_type`：`ARTICLE | VIDEO`。
- `ProductionBizType.article_v3`：图文共享执行入口；`pipelineBean=articleV3Pipeline`、`domainBean=articleProductionDomain`，权限沿用 `heron:articleProject:generate`。`admissionLane` 不得把它重映射到 `vibe_video`，`videoLanes()` 仍只包含视频线；`kind/sourceType` 必须显式实现，禁止走默认新闻分支。
- `graph_version`：Vibe 新图使用 `vibe-dag/2`；图文过渡图使用 `article-v3/1`，七阶段图使用 `article-v3/2`。已创建 Run 永远沿用原图版本。

增量迁移要求：

1. `heron_production_task` 增加 `project_type`，历史行回填 `VIDEO`。
2. 原 `(project_id, run_no)` 唯一键调整为 `(project_type, project_id, run_no)`，避免两个 Project 表的相同 ID 冲突。
3. `heron_artifact` 增加 `project_type` 和对应查询索引；Run 内 Artifact 逻辑 ID 唯一性保持不变。
4. `heron_article_auto_run` 增加 `execution_run_id`、`topic_reservation_id`，继续负责槽位、冻结发布包和外部回执，不与执行 Run 合并。
5. 两类 Project 均保存 `topic_snapshot_id`、`topic_decision_id`、`topic_reservation_id`；VideoProject 另补 `account_id`、`angle_hash`，现有 `topic` 文本字段继续用于展示。
6. 所有迁移先加列、回填、校验，再切换代码；不在 V3 删除旧表。

### 3.2 RunPlan 与执行器边界

`RunTaskServiceImpl.NODES` 拆成两个真实实现，不为单一实现增加空抽象：

```java
interface RunPlanProvider {
    ProductionBizType bizType();
    RunPlan plan(RunPlanningContext context);
}

record RunNode(
    String nodeKey,
    String executorType,
    String executorKey,
    int priority,
    int maxAttempts,
    List<String> dependsOn
) {}
```

- `VibeRunPlanProvider`：迁移现有节点，修正 DIRECTOR → EVIDENCE 依赖。
- `ArticleRunPlanProvider`：先提供三节点图，再提供七节点图。
- `RunTaskServiceImpl` 只负责计划持久化、调度、租约、状态、重试和事件，不包含文章或镜头业务。
- `DagRunWorker` 通过 `pipelineBean` 选择真实执行器；没有对应 Bean 时拒绝新 Run，而不是生成空任务。
- `RunProjectAccessResolver` 仅有两个实现：`ArticleProjectAccessResolver`、`VideoProjectAccessResolver`。执行内核通过它完成对象归属和权限检查，避免把 VideoProjectMapper 硬编码到共享服务。

新增 `TaskInputResolver`：

- 根据 `heron_task_dependency` 读取**直接上游**的 `output_snapshot` 和 `output_hash`，形成不可变输入 Map。
- Vibe 适配器把唯一直接上游快照转换为现有 `priorStateJson`，不改镜头阶段接口。
- 图文阶段显式选择需要的上游字段，不继承一个隐式全局 State。
- 输入快照保存依赖节点、输出哈希和 Plan 输入哈希；缺少任一必需上游即失败，不猜当前状态。

### 3.3 TopicSnapshot、Decision 与 Reservation

**Snapshot 输入采用 Snapshot 自有不可变 JSON，而不是强行借用 `heron_artifact`。**

原因：TopicSnapshot 产生时还没有 Project/Run；现有 Artifact 表和 ArticleArtifactService 都要求项目归属。V3 在 `heron_topic_snapshot` 增加：

- `input_json`：完整 Topic、Source、Signal、决策参数及排序后的候选项。
- `input_hash`：对规范化 JSON 的 SHA-256。
- `normalizer_version`、`scorer_version`、`signal_window_start/end`。
- `candidate_count`、`excluded_count`。
- `created_at` 由可注入 Clock 生成；相同冻结输入必须得到相同哈希。

`input_artifact_id` 保留为可空历史字段，V3 不伪造其值。后续若 Artifact 支持独立 Owner，可迁移存储而不改变 Snapshot 契约。

新增 `heron_topic_decision`：

- `snapshot_item_id`、`line`、`account_id`、`angle`、`angle_hash`。
- `score`、`decision`、`reader_promise`、`risk_flags`、`reason_json`。
- 唯一键至少覆盖 `(snapshot_item_id, line, account_id, angle_hash)`。
- 一个 Topic 可同时生成 ARTICLE 与 VIDEO 决策；`HOLD / REJECT` 不得进入 Reservation。

`heron_topic_reservation` 增加：

- `snapshot_id`、`snapshot_item_id`、`decision_id`。
- `dedup_key = hash(topicId,line,accountId,angleHash)`。
- 可空 `active_key`、`consumed_key`，分别建立唯一索引；ACTIVE 时只写 `active_key`，CONSUMED 时只写 `consumed_key`，RELEASED 两者均为空，避免当前按 status 唯一导致只能释放一次的问题。

必须维持的不变量：

1. 同一 `dedup_key` 最多一个 ACTIVE、最多一个 CONSUMED。
2. `claim` 只能读取指定快照中 `ELIGIBLE` 且 line/account/angle 一致的 Decision。
3. `consume` 使用 `WHERE id=? AND status='ACTIVE' AND expires_at>?` 的 CAS；重复提交同一 projectId 可幂等返回，换成另一个 projectId 必须冲突。
4. Project 创建与 Reservation consume 由 `TopicProjectApplicationService` 在同一事务完成，Controller 不再串行调用两个事务边界。
5. 项目持久化的 snapshot/decision/angle 必须与 Reservation 完全一致。
6. 选题事务只包含数据库写入；外部模型、发布 Worker、消息发送不得加入该事务。

### 3.4 图文执行阶段

**过渡图 `article-v3/1`：三个真实节点。**

| 节点 | 真实工作 | 输出 |
|---|---|---|
| `research.fetch` | 迁移 `ArticleAutoRunner` 的 fetch/freeze，保留来源、快照、正文 SHA。 | ResearchBundle / EvidenceSourceRef |
| `content.generate` | 暂时封装当前 Plan、Draft、视觉、审核、Compile 主流程，不伪造内部阶段。 | GeneratedContentBundle |
| `bundle.assemble` | 创建 Version、证据、视觉、审核、Artifact 和冻结包，关联真实 runId/taskId。 | VersionRef + BundleRef + QualityDecisionRef |

**目标图 `article-v3/2`：七个真实节点。**

| 节点 | 必需输入 | 可恢复输出与失败语义 |
|---|---|---|
| RESEARCH | TopicDecision、来源地址、来源白名单 | 冻结 EvidenceSnapshot、正文与定位；来源失败按现有 FETCH/EVIDENCE 错误分类。 |
| PLAN | Research 输出、账号 Voice、angle | ArticlePlan、模型/提示词/输入哈希；计划非法只重试 PLAN。 |
| DRAFT | Plan + Research 引用 | ArticleDocument 草稿；不得重新读取实时网页。 |
| VERIFY | Draft + EvidenceSnapshot | ClaimLedger、确定性检查、语义复核结果；失败进入修订或 NEEDS_REVIEW。 |
| VISUAL | 已核验 Draft、ClaimLedger、素材候选 | VisualSpec、素材与权利证据；事实视觉缺 Claim 时失败。 |
| REVIEW | Draft + ClaimLedger + VisualSpec | 独立 FACT/EDITORIAL/PROPAGATION 结论；缺独立结论不能自动发布。 |
| ASSEMBLE | 前述全部哈希 | Version、ArtifactRef、冻结包、最终 QualityDecision；唯一允许推进最新版本指针的节点。 |

每次重试只重跑失败节点及失效下游；已成功上游按哈希恢复。重试不得创建第二个 Project，不得重复推进发布。

### 3.5 Artifact 契约

V3 统一的是 `ArtifactRef` 和 Task 输出引用，不强行合并所有文件存储：

```text
ArtifactRef(projectType, projectId, runId, runTaskId, versionId,
            logicalId, kind, storageKey, sha256, bytes, metadata)
```

- 视频继续由 `ProductionArtifactService + IArtifactCatalogService` 管理文件。
- 图文证据/计划/文档暂时继续使用内容寻址的 `ArticleArtifactService`，但写入真实共享 runId/taskId。
- `heron_artifact` 负责跨产线目录查询；图文存储记录与目录登记在同一数据库事务完成，登记失败不能只记日志后继续成功。文件系统/OSS 不参与数据库事务，允许产生可按 SHA 清理的孤儿字节，但未登记成功前不得成为可发布 Artifact。
- 大对象不写入 `output_snapshot`，只存 ArtifactRef、SHA 和必要摘要。

---

## 4. 分阶段工作包

## WP0：冻结基线与反例测试

**目标：先让已知问题可复现，后续每个修复都有能推翻旧机制的测试。**

实施：

- 新增 `RunTaskServiceLeaseTest`、`RunCompletionServiceTest` 的并发/失效租约场景。
- 扩展 `ArticleV2CompilerTest`，加入数字子串、长段散落词、连续无依据窗口反例。
- 新增 `ArticleVisualServiceTest`，覆盖 Claim 绑定、DATA_CARD 空 Claim、换图权利失败。
- 新增 `TopicFeatureScorerTest`、`TopicSnapshotServiceTest`、`TopicReservationServiceTest`。
- 建立 `src/test/resources/heron/v3/`：新闻、数据、研究、知识各至少一组去标识化来源样本；图文 Claim 与视觉黄金样本；Vibe 审片失败样本。
- 记录当前自动发布、图片降级和模型配置，测试默认关闭真实外部发布。

退出条件：反例在当前实现上能区分旧行为与目标行为；没有依赖真实外网或生产数据的测试。

## WP1：P0 正确性修复，不等待大迁移

### WP1.1 执行内核租约与终结

落点：

- `RunTaskServiceImpl.startAttempt`：只有 `ready/queued → running` 的 CAS 影响一行时才创建 Attempt；冲突返回未领取，事件记录冲突原因。
- `IRunTaskService.succeed` 改为可判定结果；`RunCompletionService.complete` 对 Task、Run、Artifact 任一失败执行事务回滚，DagRunWorker 只按租约丢失处理，不覆盖新状态。
- `ArtifactCatalogServiceImpl.index` 写入失败改为抛出可回滚异常。
- 节点 retry 清理全部下游的 `output_snapshot/output_hash`，包括已经 succeeded 的下游；历史 Attempt/Artifact 保留，当前版本指针只能由新的最终完成推进。
- `ArticleRunService.lease` 增加 `status=RUNNING + lease_owner + lease_until` 条件；`completeStage` 校验租约和阶段状态，retry 同步失效下游。
- 为过渡期和共享内核使用同一组 CAS 测试语义，避免两套行为继续漂移。

### WP1.2 Vibe 显式依赖

落点：

- `RunTaskServiceImpl` 的静态节点迁移到 `VibeRunPlanProvider`。
- 新图中 DIRECTOR 依赖 EVIDENCE；所有下游依赖按真实输入声明。
- `VibeStageOrchestrator` 在缺少必需 EvidenceState 时失败，不允许从工作目录猜测恢复。
- `StageOutputCache` 仅作为旧版本兼容适配，不再决定新图的数据来源。

### WP1.3 Claim 与视觉硬门

落点：

- `EvidenceSnapshot.findToken` 对纯数字、版本号、百分比、日期使用边界匹配；返回精确 offset。
- `ClaimExtractor` 拆分数字与单位/时间范围，禁止 `3.2` 命中 `13.2`。
- `ClaimLedger` 升级 schema，保存 `verificationMethod`、覆盖比例、最长连续未覆盖窗口；`BLOCK_COVERAGE` 不再单独证明事实。
- 语义复核未上线前，新规则以 `SHADOW` 输出风险；数字边界修复可立即阻断，不能作为“兼容旧行为”继续放行。
- `ArticleV2Compiler.Compiled` 暴露 blockId → claimIds；`ArticleVisualService.plan` 从 Ledger 绑定。
- COVER 选择已核验的标题/导语 Claim；DATA_CARD 必须同时有 Claim 与 DataSpec；NONE 可为空。
- `replace` 重新校验素材存在、内容可读、权利证据、slot/spec 完整性，失败则不替换。

### WP1.4 Reservation 与项目事务

落点：

- 新 `TopicProjectApplicationService` 同时承接 ARTICLE、VIDEO 两类项目创建；这是两个真实调用者共享的应用服务。
- `ArticleProjectController.create` 改为调用该服务，移除先创建后消费。
- 新 Reservation CAS、过期、幂等消费和唯一键迁移与回滚限制一起上线。

**WP1 总门禁：** 两个 Worker 不能领取同一 Task；失效 Worker 不能成功 Run/写 Artifact；DIRECTOR 不能在 EVIDENCE 前执行；数字子串不能过闸；事实视觉不能脱离 Claim；过期 Reservation 不能消费。

## WP2：Topic 从 CRUD 变成统一选题入口

### WP2.1 来源适配与影子接入

优先实现一个 `HeronNewsCandidateTopicAdapter`，在现有候选完成持久化后投影来源条目，避免同时重写所有采集器：

- HOT/RSS：保留 sourceId、sourceItemId、URL、标题、发布时间、正文状态、榜序、原始热度、证据 item 定位。
- DATA：保留 sourceKey、数据时间、窗口、原始指标和 EvidenceItem 定位，不把数据可信度换算成新闻热度。
- RESEARCH/KNOWLEDGE：保留来源知识包/研究快照 ID 与内容定位，不虚构 heat/rank。
- `heron_topic_source` 增加 `legacy_candidate_id` 与必要索引，供灰度对账和回滚去重。
- 当前“一个来源条目只归属一个 Topic”的唯一约束在 V3 保留；语义拆分/合并只生成人工建议，不自动合并。

来源专用 Adapter 后续替换通用投影时，TopicSource 的唯一身份和幂等键不得变化。

### WP2.2 信号、时间和评分

- `heron_topic_signal` 增加 `topic_source_id`、`metric_key`、`unit`；缺少可比单位时不计算速度或加速度。
- HEAT 先按来源建立基线，再计算 z-score/分位数；不同来源原始值不直接比较。
- 同源、同指标、连续窗口才计算 velocity/acceleration；样本不足输出原因，不补零。
- 新鲜度优先级为 `eventAt → publishedAt → firstSeenAt`；`lastSeenAt` 只表示最近观察，不证明事件仍新鲜。
- 分数解释逐项记录输入、归一化方法、窗口、缺失原因和版本。
- 候选查询保持有界：按可配置时间窗和 `candidateScanLimit` 扫描，逐项评分后再按 line/account 排序截取；达到扫描上限必须记录 `CANDIDATE_SCAN_TRUNCATED`，不能静默当作全量最优。

### WP2.3 快照、决策、消费者

- 完整 Snapshot 输入与 item/decision 同事务写入；人工改判复制输入并生成派生快照，不修改旧决策。
- `NewsAutoService` 增加 `VibeTopicConsumer`；`ArticleAutoRunner` 增加 `ArticleTopicConsumer`。
- 消费者输入只允许 `snapshotId + decisionId + reservationId`，运行输入快照同时保存这些身份。
- `LEGACY` 模式保持旧生产；`SHADOW` 只比较旧选择与 TopicDecision，不生成第二份内容；`TOPIC` 模式只从冻结 Decision 认领并生产。
- 灰度按产品线与账号 allowlist；自动发布仍由现有发布开关独立控制。

**WP2 总门禁：** 每类来源至少完成一次影子采集；所有入选 Decision 都能回看完整 Snapshot、来源证据和评分解释；同一 angle 并发认领只有一个成功；Topic 与旧选择差异可逐项解释。

## WP3：图文/Vibe 切换共享执行内核

按以下顺序实施，避免一次改两条产线：

1. 抽离 `RunPlanProvider`、访问解析和输入解析，Vibe 使用新图跑通全部现有 DAG/恢复测试。
2. 新增 `article_v3`、ArticleProductionDomain 和 ArticleV3Pipeline，但默认不接收生产槽位。
3. 用 `article-v3/1` 三节点跑真实图文生成；旧 `ArticleAutoRunner` 的发布协调保留，生产部分委托共享执行服务。
4. `ArticleV2ProjectionService` 从新路径移除。`ASSEMBLE` 使用已有 projectId/runId/taskId，不再创建第二个 Run。
5. 旧 `/heron/article/projects/{id}/runs` 查询改为共享 Run 的兼容视图；`completeStage` 不再允许任意 API 调用直接把节点置成功，只保留真实执行器或人工审核动作。
6. 三节点连续通过故障恢复后，再拆 `article-v3/2` 七节点。每个阶段独立冻结输出并通过哈希恢复。
7. `HeronArticleAutoRun` 只根据 `execution_run_id + versionId + bundleSha256` 进入现有发布协调；执行重试与发布重试互不冒充。

**双写限制：** 不为“平滑迁移”同时向 `heron_article_run` 和共享 Run 写新执行状态。旧表在新路径切换后只读，历史记录增加只读说明；如确需短期兼容，使用查询适配器，不写投影成功记录。

**WP3 总门禁：** 在 RESEARCH、GENERATE/各阶段、ASSEMBLE 后分别模拟进程退出；恢复后没有重复 Project、Version、发布任务，Task 输入哈希不变，Run/Task/Attempt/Event 可完整解释当前状态。

## WP4：质量闭环与可观测性

### 图文

- 新增 `ArticleSemanticClaimVerifier`，输出结构化 `SUPPORTED / CONTRADICTED / INSUFFICIENT / NOT_APPLICABLE`、证据定位和原因。
- 审核模型通过独立配置 `heron.article.quality.reviewer-model` 注入，记录模型、提示词版本和输入哈希；不能与作者结果共用同一个未区分的审核结论。
- `ArticleReviewService.decision` 要求独立 FACT 与 EDITORIAL 均为 PASS；PROPAGATION 按账号策略决定必需或仅提示。
- `heron.article.quality.publish-gate-mode` 按 `LEGACY → SHADOW → ENFORCE` 切换。ENFORCE 下缺审核只能 `NEEDS_REVIEW`，不能自动发布。
- 视觉增加语义核验：图片展示主体、规格、DataSpec 与 Claim 一致；失败不得退化为“看起来有图”。

### Vibe

- 增加 `RepairClassification`：`DATA / ASSET / NARRATIVE / PROMPT / VISUAL / MODEL`，每次重试记录类别、目标、成本和结果。
- 黄金样例至少覆盖参考文档列出的载体缺失、字幕不完整、数据不一致、开场不合格及正常通过案例。
- 只有样例证明错误机制后，才能按类别修改 repair 策略或常量；不得为了“提高效率”直接降低现有重试次数。
- 现有 `RunMetrics` 增加 Topic 选择、Task CAS 冲突、恢复、Claim 失败、视觉权利失败、独立审核缺失等计数。

### 指标反馈边界

V3 只保留 `ArticleMetricService` 的分位数、样本量和置信度展示，以及视频指标到作品/版本的归因；**不自动调整生产参数，不把低播放简单归因为选题或叙事问题。** 自动实验进入后续版本。

## WP5：前端切换到真实决策与执行视图

前端改动与对应后端工作包同批交付，不另做一套静态展示：

1. 将 Topic API 从 `src/api/heron/article` 拆到 `src/api/heron/topic/index.ts + types.ts`；共享执行 API 放到 `src/api/heron/execution`。旧导出仅作短期兼容。
2. 选题雷达展示来源、信号、评分解释、Snapshot 版本、按 line/account 的 Decision；认领必须选择具体 SnapshotDecision，不再手填快照 ID。
3. 复用 `views/heron/production/index.vue` 和 `task-state.ts` 的状态语言，增加 `projectType` 过滤、依赖、Attempt、输入/输出哈希、Artifact 和失败原因。
4. 图文项目/稿件页的 Run 面板读取共享执行适配器；历史投影数据明确显示“历史记录”，不伪装成可恢复节点。
5. Claim/视觉面板展示 claimIds、证据定位、语义结论、素材规格和权利失败原因；人工换图失败要给出可操作原因。
6. 所有 ID 使用字符串类型，避免雪花 ID 在 JavaScript 中丢精度；不为页面新造 `Record<string, any>` 决策契约。

---

## 5. 配置、切流与回滚

### 5.1 明确配置键

| 配置 | 初始值 | 切流后 | 说明 |
|---|---|---|---|
| `heron.topic.engine.article-consumer-mode` | `LEGACY` | `TOPIC` | 图文选题入口；中间可用 `SHADOW`。 |
| `heron.topic.engine.vibe-consumer-mode` | `LEGACY` | `TOPIC` | Vibe 选题入口，独立于图文。 |
| `heron.topic.engine.article-account-allowlist` | 空 | 灰度账号 | 空列表不允许 Topic 自动生产。 |
| `heron.topic.engine.vibe-account-allowlist` | 空 | 灰度账号 | 与图文名单分开维护。 |
| `heron.execution.article-mode` | `LEGACY` | `SHARED` | 只影响新图文生产，不改历史 Run。 |
| `heron.execution.vibe-new-run-plan` | `vibe-dag/1` | `vibe-dag/2` | 只影响新 Run；旧 Run 按原图恢复。 |
| `heron.article.quality.publish-gate-mode` | `LEGACY` | `ENFORCE` | 中间必须为 `SHADOW` 校准。 |
| `heron.article.worker.enabled` | 保持部署现状 | 独立控制 | 不因 Topic/Run 切流自动开启发布。 |

禁止使用新的 `auto.enabled`、`news.mode` 等无法判断业务线的配置名。旧配置只保留兼容读取，新增文档以明确业务线键名为准。

### 5.2 上线顺序

1. 备份数据库与 `data/article-v2`、当前 Artifact 目录；确认回滚时不会删除新数据。
2. 执行增量 Flyway，回填 `project_type=VIDEO` 和关联索引；所有新模式保持 LEGACY。
3. 部署 WP1，运行并发、租约、Claim、视觉、Reservation 反例测试。
4. 开启 Topic 影子接入，覆盖每类来源；只评估，不额外生产。
5. Vibe 新 Run 切到 `vibe-dag/2`，先测试账号，再扩大账号；旧 Run 不改图。
6. 图文用固定夹具验证共享执行，再对灰度账号开启 SHARED；初期禁止自动发布，人工确认冻结包。
7. 分产品线、分账号切 Topic 消费者；旧候选已被 Topic 消费的条目录入回滚去重集合。
8. 质量门禁完成影子样本评估后切 ENFORCE；自动发布始终单独放量。
9. 旧表清理、旧接口删除、Artifact 物理合表不在本轮执行，另开迁移并证明无消费者。

### 5.3 回滚路径

| 场景 | 回滚动作 | 在途与数据约束 |
|---|---|---|
| Topic 选择异常 | 对应产品线切回 LEGACY，停止新 Reservation。 | 在途 Run 继续或按现有取消流程结束；legacy_candidate_id + 已消费 Reservation 防止旧产线重做同一选题。 |
| Vibe 新图异常 | `vibe-new-run-plan` 切回旧图。 | 已创建的 v2 Run 仍按 v2 恢复，禁止改依赖图；必要时取消后新建旧图 Run。 |
| 图文共享执行异常 | `article-mode=LEGACY`，只影响新槽位。 | execution_run_id 防止同一 AutoRun 再被旧路径生产/发布；共享在途 Run 不双写旧表。 |
| 语义质量门禁误杀 | 质量模式切 SHADOW，同时将自动发布停在 NEEDS_REVIEW。 | 不通过关闭数字边界、权利检查来“恢复产量”；人工审核后才能发布。 |
| Reservation 新版本异常 | 停止认领写接口并回退消费者，不直接运行旧 ReservationWriter。 | 新唯一键语义与旧 Writer 不完全兼容；该部分采用前向修复，不能宣称无条件下级回滚。 |
| 数据库异常 | 停止切流，保留新增表列，按备份/前向修复处理。 | 不执行 DROP，不用删数据换取代码回滚。 |

---

## 6. 验证矩阵

| 验证项 | 必须覆盖的反例/观察点 |
|---|---|
| Topic 评分 | 跨来源热度不可直接比较；缺窗口不补零；lastSeenAt 不冒充事件时间；候选先评分后截断。 |
| Snapshot | 相同输入/Clock 得到相同哈希；改任一 Signal 会改变哈希；旧快照不随人工改判变化。 |
| Reservation | 两个并发 claim 仅一个 ACTIVE；过期 consume 失败；同 project 幂等、跨 project 冲突；项目事务回滚无半消费。 |
| Task 租约 | 两个 Worker 同时 startAttempt 仅一个成功；心跳失效后旧 Worker succeed/fail 均不能改变新状态。 |
| Run 终结 | Task CAS、Run CAS、Artifact 任一失败均无部分成功；旧 Worker 不能推进版本或发布。 |
| DAG | DIRECTOR 在 EVIDENCE 前不可 ready；上游重试后全部下游旧输出失效；缺直接上游输出即失败。 |
| 图文恢复 | 每个阶段后中断，恢复只执行失效节点；无第二 Project/Version/AutoRun；输入与输出哈希可审计。 |
| Claim | `3.2` 不匹配 `13.2`，`20` 不匹配 `120`；散落同义词不能证明因果；矛盾证据不能标 SUPPORTED。 |
| 视觉 | DATA_CARD 空 Claim 拒绝；主体/规格/Claim 不一致拒绝；失效或 UNKNOWN 权利换图不能进入可发布状态。 |
| 审稿 | 同一非独立结果不能自动发布；独立 FACT/EDITORIAL 缺失只能 NEEDS_REVIEW。 |
| 发布 | Worker 不回传立即视为失败时仍为 UNKNOWN；冻结包 SHA 不一致不发送；重试不重复创建外部作品。 |
| 前端 | Topic 只能从具体 Decision 认领；Run 页面状态与 Attempt/Event 一致；历史投影不会被误当实时执行。 |

后端按影响范围执行：

```bash
mvn -f ruoyi-modules/ruoyi-heron/pom.xml -pl :ruoyi-heron -am -DskipTests compile
mvn -f ruoyi-modules/ruoyi-heron/pom.xml -pl :ruoyi-heron -am "-Dtest=RunTaskServiceNextReadyTest,RunCompletionServiceTest,ArticleV2CompilerTest,ArticleV2ProjectionServiceTest,ArticleVisualServiceTest,TopicFeatureScorerTest,TopicSnapshotServiceTest,TopicReservationServiceTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

前端按影响范围执行：

```bash
pnpm exec vue-tsc --noEmit
pnpm exec vitest run src/views/heron/production/task-state.test.ts
pnpm lint
# 修改共享 hooks、路由、状态组件或构建配置时再执行：
pnpm build
```

真实链路验收使用测试账号和测试发布端点；必须至少完成一次 Topic → Reservation → Project → Shared Run → QualityDecision → PublishAttempt/UNKNOWN 对账。不能只凭单测或页面渲染宣称生产验收。

---

## 7. 建议 PR 切片与依赖

| 顺序 | PR 内容 | 前置依赖 | 合并门槛 |
|---|---|---|---|
| 1 | WP0 反例测试 + 执行租约/终结修复 | 无 | 并发与失效 Worker 测试通过。 |
| 2 | Vibe RunPlanProvider + vibe-dag/2 + 输入解析 | PR1 | Vibe 全部 DAG/恢复回归通过。 |
| 3 | Claim 数字边界、覆盖指标、视觉 Claim/权利 | 无，可与 PR2 并行 | 反例通过，不放宽现有发布约束。 |
| 4 | Topic 信号/完整 Snapshot/Decision/Reservation | 无，可与 PR2 并行 | 并发认领、快照复现、事务测试通过。 |
| 5 | 来源 Adapter + Topic SHADOW 对账 | PR4 | 各来源影子证据完整，不双写生产。 |
| 6 | 共享 project_type、article_v3 三真实节点 | PR1、PR3 | 三节点恢复与冻结包验收通过。 |
| 7 | 图文七阶段拆分 + 独立语义审核 | PR6 | 每阶段恢复、独立审核和 NEEDS_REVIEW 通过。 |
| 8 | 两条 Topic 消费者灰度 + 回滚去重 | PR2、PR5、PR6 | 单账号完整链路、无重复生产。 |
| 9 | 前端 Topic/Run/Claim/Visual 真实视图 | 对应后端 PR | 类型、组件测试、真实浏览器主路径通过。 |
| 10 | Vibe 失败分类、黄金样例与只读指标 | PR2 | 不用降低常量替代修复；观测能定位失败类别。 |

每个 PR 只扩大一个可验证边界；不要把 PR4～PR8 合并成一次不可回退的大切换。

---

## 8. V3 最终完成判据

- [ ] 在 TOPIC 模式下，图文与 Vibe 新生产均能回溯到不可变 SnapshotDecision，没有绕过 Topic 的自动选题入口。
- [ ] 一个 Topic 的不同产品线、账号、angle 能分别决策；同一 angle 不会重复认领或重复消费。
- [ ] 新图文执行不再调用 `ArticleV2ProjectionService` 补写七个成功阶段；旧表没有新增生产投影记录。
- [ ] 图文和 Vibe 的 Run/Task/Attempt/Event 使用同一状态与租约语义，Project 权限仍按各自领域校验。
- [ ] DIRECTOR 显式依赖 EVIDENCE；节点重试会失效全部下游旧输出。
- [ ] 数字边界、ClaimLedger、视觉 Claim 和素材权利硬门均有反例测试。
- [ ] 自动发布要求独立 FACT/EDITORIAL 结论；缺证据只能修订或 NEEDS_REVIEW。
- [ ] 中断恢复不会重复 Project、Version、Artifact 当前指针或外部发布；UNKNOWN 对账保持有效。
- [ ] 前端展示的是实际 Decision、DAG、Attempt、Artifact 和审核状态，而非静态投影。
- [ ] Vibe 失败分类和黄金样例可支撑后续调参；指标反馈未自动修改生产。
- [ ] 所有切流均可按产品线独立回退，数据库未做破坏性回滚。

---

## 9. 必须在实施中校准、不能预设为事实的参数

以下不阻塞 WP0/WP1，但会阻塞相应 ENFORCE 或全量切流：

- 各来源热度基线窗口、z-score/分位数算法及最小样本量。
- `candidateScanLimit`、时间窗和快照大小上限，应按真实候选量与 DB 压力测量。
- 段落覆盖风险阈值、最长连续未覆盖窗口及不同 block 类型的要求，应由黄金样例标注结果校准。
- 独立审核模型、提示词版本和人工复核账号策略，应先验证与作者结论确实分离。
- Topic 灰度观察周期与放量节奏，应由实际槽位量、失败率和人工处理能力决定。
- Vibe 各类 repair 预算，只能根据失败分类与黄金样例调整，不能先拍一个新常量。

这些参数未校准时，系统应保持 LEGACY、SHADOW 或 NEEDS_REVIEW，不得以“计划已完成”替代证据。

---

## 10. 实施记录（2026-12-04）

### 10.1 已落地

- **执行内核**：新增 `kernel.run` 的 `RunPlan`/`RunNodeSpec`/`RunPlanProvider`/`RunPlanRegistry`；Vibe 新图为 `vibe-dag/2`，`DIRECTOR` 显式依赖 `EVIDENCE`；图文过渡图为 `article-v3/1`（三个真实节点）。旧 Run 保留 `graphVersion`，已有节点不会按新图改写。
- **共享 Run**：`RunTaskServiceImpl` 使用 `status + attemptNo + lease_token is null` CAS 启动 Attempt，按直接上游冻结 `inputSnapshot/inputHash`；成功/失败/取消按租约回写；重试只失效目标及全部下游旧输出；`RunCompletionService`/`RunFailureService` 的 Task、Run、Artifact 写回失败统一回滚。
- **图文 V3**：`ArticleV3StageService` 真实执行 `research.fetch → content.generate → bundle.assemble`；组装阶段用 `TransactionTemplate` 显式事务写入 Work、Version、EvidenceSnapshot、Claim、视觉、DETERMINISTIC 审计、独立 FACT/EDITORIAL 审稿、ZIP 冻结包，并用项目行锁保证 `latestVersionId` 单调；生产任务 `versionId` 在组装事务内推进，避免 Run 成功收口时版本归属冲突。
- **固定业务接缝**：新增 `ArticleProductionDomain` 作为 `article_v3` 的 domain bean；`lockObject` 锁图文项目，`complete` 校验项目当前版本，`release` 在失败/取消时把项目置 `FAILED`。图文 V3 不允许从通用 `ProductionService.submit` 绕过专用入口。
- **Topic**：新增 `heron_topic_decision`、Topic 身份字段、Reservation 生成列唯一键、`heron_production_task.project_type`、`heron_artifact.project_type`；Snapshot 先评分后截断并持久化 `input_json`；评分升级 `topic-score-v3`；提供按 Decision 冻结/认领/启动图文 V3 的接口；认领消费与项目创建同事务。
- **证据与视觉**：数字 token 统一边界；证据覆盖改为 risk metric；`ClaimVerifier` 支持 snapshot 与 `requireCoverage`；视觉绑定 `claimIds`，换图校验资产存在与权利状态；独立语义复核模型与作者模型相同时拒绝伪造 PASS。
- **前端**：Topic 雷达改为“快照项 → Decision → 认领 → 启动图文 V3”；共享 Run 图/任务/事件/重试 API；生产详情优先显示 DAG 节点、Attempt、输入/输出哈希；图文用户按 `heron:articleProject:*` 权限访问共享执行视图。

### 10.2 本轮验证

```text
mvn -q -pl ruoyi-modules/ruoyi-heron -am -DskipTests compile          -> exit 0
mvn -q -pl ruoyi-modules/ruoyi-heron -DskipTests=false \
  -Dsurefire.failIfNoSpecifiedTests=false test                        -> exit 0
pnpm --dir D:\zhoupei\heron-ui exec vue-tsc --noEmit                   -> exit 0
pnpm --dir D:\zhoupei\heron-ui lint                                    -> exit 0
java -jar ruoyi-admin/target/heron.jar --spring.profiles.active=dev \
  --server.port=18085 --spring.flyway.enabled=true                    -> Started DromaraApplication
```

启动验证：本机 `heron_dev` 已应用三份 V3 迁移和新补的 `V20261207100000000__add_article_v3_lane.sql`；`article_v3` 生产线行存在，DAG Worker 能正常轮询该 lane，不再出现“生产线未初始化”。首次启动曾因缺少 lane 行暴露该缺口，修复后二次启动干净。

新增反例测试：`NumericTokensTest`、`TopicFeatureScorerTest`、`ArticleVisualServiceTest`、`TopicConsumerPropertiesTest`、`ArticleAutoRunnerTest#topicModeDispatchesFrozenDecisionAndBindsExecutionIds`；既有 Run 租约、完成/失败回滚、V2 编译与投影测试继续通过。

### 10.3 尚未完成的生产验证（不得宣称已验收）

- ~~三个新增 Flyway 迁移尚未在目标数据库执行~~：已在本机 `heron_dev` 按序执行 `V20261205100000000`、`V20261205103000000`、`V20261205110000000`，并启动后端验证；首次启动发现 `article_v3` 缺少生产线行，已新增 `V20261207100000000__add_article_v3_lane.sql` 并成功应用。生产库仍需部署时按同样顺序执行。
- 真实 Topic → Reservation → Project → Shared Run → QualityDecision → PublishAttempt/UNKNOWN 对账尚未用测试账号完成；单测不等同生产验收。
- ~~`ArticleAutoRunner` 仍保留旧图文自动槽位路径；`heron.topic.engine.article-consumer-mode`/`vibe-consumer-mode` 的 TOPIC 自动消费者尚未开启~~：图文已接 `TopicArticleConsumer`（`TOPIC` + 账号 allowlist 才启用，共享 Run 成功后回填冻结版本并复用沙箱/发布闸）；Vibe 消费者仍未接入。
- 图文七节点拆分（`article-v3/2`）按计划应在三节点恢复验收通过后再做，本轮未提前改写图。
- `heron.article.quality.reviewer-model` 默认已固化为 `z-ai/glm-5.3-flash`；生产部署仍需确认 Command Code Key 已写入 `sys_config`（参数管理优先于 yml），否则 V3 只能停在 `NEEDS_REVIEW`，这是预期安全行为。
- ~~`ArtifactCatalogServiceImpl.listByProject` 仍按视频项目做对象判定~~：已补 ARTICLE/VIDEO 双产线解析和可选 `projectType` 参数；图文仍以 `heron_article_artifact` 为主入口。

### 10.4 模型组合（Command Code）

本轮把默认独立审稿模型固化为 **`z-ai/glm-5.3-flash`**，作者继续使用 **`deepseek/deepseek-v4.1-flash`**，默认质量门为 `SHADOW`：

```properties
heron.model.base-url=https://api.commandcode.ai/provider/v1
heron.model.name=deepseek/deepseek-v4.1-flash
heron.article.quality.reviewer-model=z-ai/glm-5.3-flash
heron.article.quality.publish-gate-mode=SHADOW
```

选择依据：GLM-5.3-Flash 与作者模型不同厂商，输出单价低于 DeepSeek V4 Flash，且 Intelligence Index 更高；作者链路保持现有批准的 DeepSeek 模型，避免在未重跑图文写作回归前更换作者。`SHADOW` 只记录独立审稿差异，不阻断发布；完成 30–50 篇对照后再切 `ENFORCE`。
