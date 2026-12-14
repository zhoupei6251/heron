# Heron 架构收敛与稳定化计划

> 状态：待评审
> 日期：2026-12-03
> 基线：`1484b5685`（2026-12-03 14:32 +0800）；工作树 163 项未提交改动，执行前先确认归属
> 范围：`heron/` 后端、`heron-ui/` 前端、`data/tools/` 验收工具
> 依据：[Agent 架构审查](../../architecture/heron-agent-architecture-review.md)、[创意引擎基线](../../architecture/creative-engine-baseline.md)、[Golden 成片基准](../../architecture/golden-video-benchmark.md)、[Project / Run / Task 实施计划](../2026-12-03-project-run-task-implementation-plan.md) 及当前源码
> 包结构：2026-12-03 已完成按域迁移，当前目录规则见 [Heron 包结构与依赖规则](../../architecture/2026-12-03-package-structure.md)；本文附录中的 `service/impl/...` 路径是迁移前基线，阅读代码时按新包名换算。

---

## 0. 一句话

先把「两套执行引擎、两个状态真相、两套任务账」收敛成一个执行内核、一个真相、一个任务账；再把质量从「审片意见」变成「可测量」；最后才谈模块拆分和第二条业务线。顺序不能反。

---

## 1. 目标与非目标

### 1.1 目标

| # | 目标 | 判断标准 |
|---|---|---|
| G1 | 单一执行引擎 | 一个进程只有一个恢复扫描；同一队列只有一个 worker 角色 |
| G2 | DB 唯一真相 | 阶段输入/输出可从 DB 或对象存储恢复；工作目录只是缓存 |
| G3 | 终态一致 | Run / Task / Version 的终结在同一事务或可对账的 outbox 内 |
| G4 | 质量可测 | 至少 8 条确定性视觉检查；`pass@1`、`pass@k`、单条成本可见 |
| G5 | 发布安全 | dev 永不真发；prod 默认 sandbox；真实出口有熔断 |
| G6 | 模块边界 | Spring Modulith / ArchUnit 能验证依赖方向；`shared/production` 不再单包 1.7 万行 |
| G7 | 业务收敛 | 头条图文保持沙箱；Vibe 先跑出 20 条已发布 |

### 1.2 非目标

- 不引入 Temporal / Kafka / RabbitMQ / 微服务。
- 不重写 `CreativeDirector`、`CreativeScenes`、HyperFrames、FFmpeg、AgentScope。
- 不做全量 DDD / COLA 四层。
- 不做多租户、计费、配额、自助注册。
- 不在本期做第二条业务线的真实发布。
- 不物理删除历史表；不自动清空 `heron_prod`。

---

## 2. 现状证据（最新代码）

| # | 问题 | 代码证据 | 影响 |
|---|---|---|---|
| A1 | 两套执行引擎同时在跑 | `HeronProductionConfiguration.java:130` 注册 `ProductionRunner`；`:145` 注册 `DagRunWorker`；`application-dev.yml:348/353` 两者都开。两个 `tick()` 都每 5 秒调 `recoverExpired()` + `recoverCancelling()` | 重复恢复扫描；同一 Run 两套归属语义；日志无法判断谁在推进 |
| A2 | 阶段状态在文件里 | `VibeStageOrchestrator.java:65` `STATE_FILE = "stage-state.json"`；`:565-578` 读写工作目录；`DagRunWorker.java:210` 终结后 `clearStageWorkDirectory(run)`；`ProductionArtifactService.java:103` 删除整个阶段目录 | DB 说任务成功，真实阶段载荷已丢；换机器、清目录、并发写都会让恢复/审计断链 |
| A3 | Run / Task 终态分裂 | `DagRunWorker.java:205` `execution.succeed(run)` 与 `:207` `runTasks.succeed(task)` 是两次独立服务调用；`:218` 中间节点同样分两次 | 前者成功、后者失败时出现 Run=succeeded / Task=running 或 failed 的分叉 |
| A4 | 两套任务账 | 旧：`HeronProductionTask` + `HeronTaskStep`；新：`HeronRunTask` + `HeronTaskAttempt` + `HeronRunEvent`。`ProductionExecutionServiceImpl` 写 `HeronTaskStep`，`RunTaskServiceImpl` 写 `HeronRunTask` | 两套进度、两套证据查询；UI 和 API 必须二选一；历史迁移债 |
| A5 | DAG 实际是线性链 | `VibeStageOrchestrator.java:52-62` 11 个节点常量；`DagRunWorker.java:198-229` 每轮只 `nextReady` 一个节点顺序执行；`heron_task_dependency` 只承担 readiness | 付出 4 张表和第二个 worker 的复杂度，没有换来并行；图 API 的「DAG」名不副实 |
| A6 | 单模块、大类 | 505 个 Java 文件 / 64,147 行；`shared/production` 53 个类 / 16,881 行；`CreativeScenes` 1,323 行、`CreativeContracts` 1,306 行、`NewsAutoService` 1,226 行、`NewsWorkServiceImpl` 1,203 行；`NewsProductionPipeline` 21 个字段依赖 | 评审、合并、冲突成本高；任何改动都可能牵动半个模块 |
| A7 | 错误码不进响应 | `HeronExceptionHandler.java:43-44` 只把 `code` 写日志，响应是 `R.fail(status, message)` | 前端无法区分 `model_not_configured` / `model_failed` / `run_cost_limit`，只能解析中文 |
| A8 | 配置与密钥 | `application-dev.yml:107`、`application-prod.yml:110` 仍有明文数据库口令；`application-dev.yml:416` `publish-adapter: douyin-cli` | 改密要改两处；dev 点「确认」会走真实 `sau` 发布 |
| A9 | 没有业务可观测性 | `ruoyi-heron` 内无 `MeterRegistry` / `Timer` / `Counter` / `@Timed`；`ruoyi-heron/pom.xml` 与 `ruoyi-admin/pom.xml` 未显式引入 micrometer / actuator / prometheus（可能有传递依赖） | 跑了 28 轮，说不清每轮的钱和时间花在哪个 stage |
| A10 | 质量闭环靠散文 | `golden-video-benchmark.md`：数学线第 28 跑才第一次登记验收通过；心理线第 15 跑仍失败，之后又做 10 轮组件验收。`QualityCriteria.java:33-42` 10 条判据里 8 条机器定论、2 条模型定论，但「主体过小/层缝不可数/母题漂移」仍在 VLM 审片里用自然语言判 | 每轮改提示词、加契约、放宽阈值；验收标准不稳定，无法比较「这次比上次好」 |
| A11 | 前端工作室是单页巨石 | `heron-ui/src/views/heron/news/work/studio.vue` 75,447 字节；`api/heron/*/types.ts` 手写 | 页面级耦合；后端 VO 改名靠人肉同步 |

> 说明：`application-dev.yml` 的绝对路径已在 11/27 之后收敛为 `${HERON_*}` 默认值；本次不再把「绝对路径」列为问题，但明文口令仍在。

---

## 3. 目标架构与关键决策

### 3.1 运行时拓扑

```text
Browser (heron-ui)
   │ REST + SSE
   ▼
ruoyi-admin (single Spring Boot process)
   ├─ HeronController / Project / Run / Task API
   ├─ RunApplicationService
   │    ├─ ProductionService (submit + lane lock + idempotency)
   │    ├─ RunTaskService (plan / claim / attempt / event)
   │    └─ RunCompletionService (single transaction: Run + Task + Version + Artifact)
   ├─ RunRecoveryScheduler (only one recovery scanner)
   ├─ DagRunWorker (only vibe_video)   ──┐
   ├─ LegacyDrainWorker (only legacy)  ──┤ 二选一，按队列类型分工
   ├─ Stage Executors (VibeStageOrchestrator)
   │    └─ RunStateStore (DB output_snapshot + Artifact for large files)
   ├─ ArtifactCatalogService / AssetService
   └─ PublishAdapter + PublishReconciler + MetricsIngest
   │
   ├─ MySQL (truth)   Redis (session/cache)   OSS/local (artifacts)
   └─ external: model / sources / ffmpeg / hyperframes / publish CLI
```

### 3.2 十条决策

| # | 决策 | 选择 | 理由 |
|---|---|---|---|
| D1 | 执行引擎 | 只保留 `DagRunWorker` 处理 `vibe_video`；`ProductionRunner` 降级为 legacy 排空器，排空后删除 | 一个队列一个 owner；避免双恢复扫描 |
| D2 | 恢复扫描 | 新增 `RunRecoveryScheduler`，唯一调用 `recoverExpired` / `recoverCancelling` | 恢复是横切能力，不属于某个 worker |
| D3 | 阶段状态 | 复用 `heron_run_task.output_snapshot` + `output_hash`；大文件只存 Artifact 引用；`stage-state.json` 降级为本地缓存 | 表已存在，不新增列；DB/对象存储是真相 |
| D4 | 终态 | 新增 `RunCompletionService`，单事务写 Run + Task + Version + Artifact；失败走 outbox 对账 | 消灭 Run/Task 分叉 |
| D5 | DAG | 承认当前是「带依赖的状态机」；P0/P1 保留 `heron_task_dependency` 做 readiness；P2-3 用 12 镜实测决定 fan-out 还是简化成 `step_no` | 不为架构图付复杂度 |
| D6 | 内容模型 | 新增 `ContentBrief`（source / format / mode / riskTier）；`ProductionBizType` 降为 legacy adapter；不再加枚举值 | `sourceType()` 已经是正确方向，把它提升为一等模型 |
| D7 | 质量 | `ObjectiveVisualChecks` 先于 VLM；VLM 只回答语义，不接受散文式几何判定；每条检查带 measured value 和 code | 让「这次比上次好」可比较 |
| D8 | 错误契约 | 响应返回 `{code, message, details}`；`details` 含 gate / inputRef / stage | 前端能分支，日志与 UI 同源 |
| D9 | 发布安全 | dev 强制 `sandbox`；`douyin-cli` / `toutiao` 在 dev 启动即拒绝，除非显式 `heron.publish.allow-real-in-dev=true` | 防止开发环境误发 |
| D10 | 模块边界 | 先 ArchUnit 画依赖，再 Spring Modulith `ApplicationModules.verify()`；Maven 拆分后置 | 先有边界，再谈拆模块 |

---

## 4. 工作包

> 规则：一个工作包一个分支、一笔提交；不混重构与行为变更；每个包先写失败测试，再改实现。

### P0（第 1-2 周）：把执行内核收敛成一个

#### P0-0 冻结与基线（1 天）

- 逐项确认 163 个未提交改动的归属；能提交的按主题提交，不能提交的 stash 并记录 owner。
- 建分支 `feature/arch-stabilization`；打一个 `arch-baseline` tag。
- 记录基线：`mvn -pl ruoyi-modules/ruoyi-heron -am test` 的通过数、耗时；`mysqldump --no-data heron` 的 schema 哈希；`golden-video-benchmark.md` 当前跑次。
- 验收：工作树干净或 stash 有清单；基线数据写进本文档「执行记录」。

#### P0-1 单一执行引擎与恢复扫描（2 天）

**改动点**

- 新增 `service/impl/shared/production/RunRecoveryScheduler.java`：
  - `@Scheduled(fixedDelayString = "${heron.production.recovery-interval-ms:5000}")`
  - 只调用 `execution.recoverExpired()` 和 `recovery.recoverCancelling()`。
- `ProductionRunner.tick()` 和 `DagRunWorker.tick()` 删除这两次调用，只保留 `poll()`。
- `ProductionRunner` 只轮询 legacy 类型（`news_explainer` / `data_board` / `trend_insight` / `knowledge_explainer`），不再接受 `vibe_video`；`DagRunWorker` 只负责 `vibe_video`。
- `HeronProductionConfiguration` 增加注释与启动日志：当前哪个 worker 负责哪个队列。
- 当 `SELECT count(*) FROM heron_production_task WHERE biz_type IN ('news_explainer','data_board','trend_insight','knowledge_explainer') AND status IN ('queued','running','cancelling')` 为 0 后，删除 `ProductionRunner` Bean 与 `dagEnabled` 构造参数；保留 `runOnce` 给测试。

**验收**

- `grep -R "recoverExpired" ruoyi-modules/ruoyi-heron/src/main/java` 只命中 `RunRecoveryScheduler`。
- 集成测试：两个 worker 同时 poll 同一 `vibe_video` 队列，只有一个 claim 成功；另一个返回空。
- 启动日志能明确打印 `worker=vibe_video` / `worker=legacy`。

**回滚**

- 保留 `DagRunWorker` 与 `ProductionRunner` 两个 Bean 的旧配置开关；回滚只需恢复 `tick()` 中的两次调用。

#### P0-2 阶段状态入库（3 天）

**改动点**

- `ProductionResultVo` 增加 `stateJson` 字段（或 `Map<String,Object> state`）。
- `VibeStageOrchestrator` 每个阶段返回 `ProductionResultVo` 时，把完整 `State` 序列化进 `stateJson`；不再依赖 `stage-state.json` 作为跨阶段真相。
- `RunTaskServiceImpl.succeed` 优先写 `result.stateJson()` 到 `heron_run_task.output_snapshot`，否则退回 `result.resultJson()`；`output_hash` 对最终写入内容取 SHA-256。
- 新增 `RunStateStore` 接口：
  - `DbRunStateStore`：读 `heron_run_task.output_snapshot`。
  - `ArtifactRunStateStore`：当 JSON > 256 KB 时，把大字段（storyboard、scenes、reviews）写 Artifact，`output_snapshot` 只存引用清单。
- `DagRunWorker` 在 `startAttempt` 后从上一节点 `output_snapshot` 加载 `State`，传给 `VibeStageOrchestrator`。
- `ProductionArtifactService.clearStageWorkDirectory` 保留，但只清缓存；注释写明「DB/Artifact 已有真相，删目录不影响恢复」。

**验收**

- 新增 `RunStateStoreTest`：小状态走 DB、大状态走 Artifact、往返 JSON 等价。
- 新增 `RunRecoveryIT`（`@Tag("mysql")`）：在 `director.main` 成功后杀进程、删除工作目录、重启，能从 `visual.bible` 继续；`heron_usage_record` 不重复计费。
- `stage-state.json` 删除后，`GET /heron/runs/{id}/graph` 仍能展示每个节点的输入/输出摘要。

**回滚**

- 配置 `heron.run.state-store=db|file`，默认 `db`；回滚切 `file`，保留一个版本的读写兼容。

#### P0-3 终态一致性（2 天）

**改动点**

- 新增 `RunCompletionService`：
  - `@Transactional(rollbackFor = Exception.class)`
  - `complete(ProductionRunVo run, ProductionResultVo result)`：依次调用 `execution.succeed`、`runTasks.succeed`、`catalog.index`、`versions.finalize`（按现有调用顺序）。
  - 确认 `execution.succeed` / `runTasks.succeed` 的传播行为是 `REQUIRED`；如有 `REQUIRES_NEW`，改为 `REQUIRED` 或拆出纯 DB 方法。
- 新增 `RunFailureService`：同样单事务写 Run failed + Task failed + Attempt failed。
- `DagRunWorker` 只调用这两个服务，不再自己拼多次写。
- 终结成功后清缓存目录；清目录失败只记 warn，不回滚 DB。

**验收**

- 故障注入测试：在 `execution.succeed` 之后、`runTasks.succeed` 之前抛异常，事务回滚后 Run 和 Task 都保持 running/原状态，不出现 succeeded/running 分叉。
- `HeronMysqlTestSupport` 集成测试覆盖成功、失败、取消三条路径。

**回滚**

- 保留旧调用路径的 feature flag `heron.run.completion-single-tx=false`；回滚切回旧路径。

#### P0-4 发布安全（1 天）

**改动点**

- 新增 `HeronPublishGuard`（`@PostConstruct` 或 `ApplicationRunner`）：
  - 读取 `spring.profiles.active`、`heron.news.publish-adapter`、`heron.article.publish-adapter`。
  - 如果 profile 含 `dev` 且 adapter 不是 `sandbox`，且 `heron.publish.allow-real-in-dev` 不为 `true`，启动失败并打印明确原因。
- `application-dev.yml` 显式改 `publish-adapter: sandbox`，把 `douyin-cli` 配置移到注释示例或 `application-publish-local.yml`。
- 发布适配器增加 `health()`：`sau` 可执行文件不存在、cookie 过期、平台返回 `NEED_REAUTH` 时返回不可用；`PublishScheduler` 遇不可用直接停槽位并记事件。

**验收**

- `HeronPublishGuardTest`：dev + douyin-cli 启动失败；dev + sandbox 启动成功；prod + douyin-cli 启动成功。
- dev 点「确认」只产生 `sandbox://` 回执，不调用 `sau`。

**回滚**

- 删除 Guard 或设 `heron.publish.allow-real-in-dev=true` 临时放行；不修改生产默认。

#### P0-5 配置与密钥（1 天）

**改动点**

- `application-dev.yml:107`、`application-prod.yml:110` 的明文数据库口令改为 `${HERON_DB_PASSWORD}`；`script/docker` 与 `.env.example` 同步。
- `HeronProductionProperties` 加 `@Validated`：
  - `data-root` 必须存在且可写；
  - `worker-enabled` / `dag-enabled` 不能同时为 false 又期待生产；
  - 启用 `creative-engine-enabled` 时 `pipeline-enabled` 必须为 true。
- `HeronHealthController` 增加 `GET /heron/health/capabilities`，返回 `node/ffmpeg/ffprobe/hyperframes/model/redis/mysql/publish` 的可用性与版本；复用 `ProductionCapabilityService`。

**验收**

- `git grep "<旧口令>"` 为空。
- 缺少 `HERON_DB_PASSWORD` 时启动失败，错误信息指出变量名。
- `capabilities` 返回每项 `{ready, version, detail}`。

---

### P1（第 3-6 周）：把质量和成本变成数字

#### P1-1 可测量视觉检查（5 天）

**新增 `service/impl/shared/quality/ObjectiveVisualChecks.java`**，至少 8 条：

| check code | 输入 | 判据 | 失败码 |
|---|---|---|---|
| `subject_area` | 渲染帧 + 主体 bbox | 主体面积占画面 ≥ 阈值（按题材配置） | `subject_too_small` |
| `layer_seam` | 层叠区域帧 | 边缘数 / 对比度剖面 ≥ 阈值 | `layer_seam_unreadable` |
| `palette_match` | 四角像素 + world palette | ΔE ≤ 阈值 | `world_palette_drift` |
| `motif_hash` | 组件树 | 同 componentId + 拓扑的结构哈希一致 | `motif_drift` |
| `caption_action` | caption 动词 + shot action plan | 动作动词能在 plan 中找到对应动作 | `caption_action_mismatch` |
| `text_safe` | 字幕/标题 bbox + 安全区 | 不超出 90% 安全区，字号 ≥ 最小可读 | `text_overflow` |
| `motion_delta` | 相邻帧差分 | 冻帧/黑帧时长 ≤ 阈值 | `freeze_or_black` |
| `scene_cut` | ffmpeg scene score | 硬切点数量 / 位置符合分镜 | `scene_cut_missing` |

**接入点**

- `CreativeReview` / `QualityReviewer` 先跑 `ObjectiveVisualChecks`；失败直接 `REPAIR`，不调 VLM。
- 通过后再调 VLM，VLM prompt 只问「这个画面有没有传达意思」，要求返回 `frameId + bbox + reason`，不接受「主体太小」这类没有测量的结论。
- 每条检查把 `measured`、`threshold`、`frameId` 写进 `QualityReport` 和 `shot-decisions.json`。

**校准**

- 用 `data/it-render/work/vibe_video/8000/a1-*` 最近 20 个验收目录回放，统计每条检查的 false positive / false negative。
- 阈值进 `heron.production.quality.*`，不写死在 Java。
- 先保证 5 个已知好镜头不误杀、5 个已知坏镜头能命中正确 code，再上线。

**验收**

- `ObjectiveVisualChecksTest` 覆盖 16 个 fixture（8 好 / 8 坏）。
- `collect-decisions.mjs` 输出新增 `checks[]`，Golden 登记表能直接抄。
- 报告里能看到 `pass@1`、`pass@k`、每条检查的命中率。

#### P1-2 成本闸与阶段缓存（4 天）

**改动点**

- 配置：
  - `heron.run.max-cost`（已有 `ModelPriceConfig.RUN_MAX_COST_KEY`）。
  - `heron.run.max-cost-per-shot`。
  - `heron.production.max-wall-clock`。
- 把 `RunCostGuard.breach` 从 `ProductionExecutionServiceImpl` 的阶段边界下沉到：
  - `CreativeDirector` 每个 shot 开始前；
  - `NewsDirectorExecutionStage` 每次 attempt 前。
- 超限抛 `HeronBusinessException(409, "run_cost_limit", "shot=s3 累计 X 元，超过单镜上限 Y 元")`。
- 新增 `StageOutputCache`：
  - key = `sha256(nodeKey + inputHash + model + promptVersion)`。
  - 缓存脚本、导演计划、视觉 bible、storyboard；渲染产物按 `sceneSpecHash` 缓存（确定性场景可复用，HTML 自由创作不缓存）。
  - 存储用 `heron_stage_cache` 表或 OSS；TTL 7 天。

**验收**

- 开场连续 3 轮失败直接停，不再烧到 12 轮；错误信息带 shot id 和累计金额。
- 同一输入重跑，脚本/导演/视觉阶段 cache hit；`heron_usage_record` 不重复计费。
- 单条 Run 的成本报表可按 stage 汇总。

#### P1-3 可观测性（4 天）

**改动点**

- `ruoyi-admin/pom.xml` 增加 `spring-boot-starter-actuator` + `micrometer-registry-prometheus`（不塞进 `ruoyi-heron`，保持业务模块干净）。
- 新增 `RunMetrics`：
  - `heron_run_total{status,biz_type}`
  - `heron_stage_seconds{stage,status}`（Timer）
  - `heron_queue_depth{type}`（Gauge）
  - `heron_run_cost_yuan{stage}`（Counter）
  - `heron_publish_total{adapter,status}`
- `DagRunWorker` / `ProductionRunner` / `VibeStageOrchestrator` 的日志加 MDC：`runId`、`taskId`、`attemptNo`、`nodeKey`。
- 新增 `heron_run_summary` 表或视图：runId、projectId、status、stageCount、attemptCount、inputTokens、outputTokens、costYuan、wallClockMs、createdAt、finishedAt；在 `finalize` 时写入。
- `docs/ops/grafana/heron-run.json` 提供 6 个面板：队列深度、阶段耗时 P50/P95、失败率、单条成本、审片轮次、发布成功率。

**验收**

- `/actuator/prometheus` 能抓到上述指标。
- 一条真实 Run 的日志能用 `runId` 串起所有阶段。
- Grafana 面板能回答「这条片的时间/钱花在哪个 stage」。

#### P1-4 错误契约（2 天）

**改动点**

- 新增 `domain/vo/HeronErrorVo.java`：`{code, message, details}`；`details` 是 `{gate, stage, inputRef, measured, threshold}`。
- `HeronExceptionHandler` 返回 `ResponseEntity<HeronErrorVo>`，保留 HTTP status；`HeronAccessException` 仍统一 404。
- `R` 的成功响应不变，避免影响基座页面。
- `heron-ui/src/utils/request.ts` 读取 `error.response.data.code`，映射到 i18n；不再解析中文。
- 为 `model_not_configured`、`model_failed`、`run_cost_limit`、`gate_failed`、`publish_need_reauth` 写契约测试。

**验收**

- 前端能按 `code` 显示不同操作（重配模型 / 重跑 / 扫码 / 联系管理员）。
- 日志与响应使用同一个 code；不出现「日志有 code、界面只有一句话」。

#### P1-5 任务账合并（3 天）

**改动点**

- `ProductionExecutionServiceImpl` 的 `beginStage` / `checkpoint` 停止写 `HeronTaskStep`，改为写 `HeronRunTask` + `HeronTaskAttempt`。
- 对历史 `heron_task_step` 建只读视图 `v_heron_task_step_legacy`；旧任务详情页读视图。
- `ProductionController.evidence` 改为优先读 `HeronRunTask`，回退旧表。
- 一个版本后删除 `HeronTaskStep` 写入路径；表保留。

**验收**

- 新 Run 只产生 `heron_run_task` / `heron_task_attempt` 行；`heron_task_step` 不再新增。
- 旧 Run 的 evidence 仍可读。
- 进度查询只有一个 service 方法。

#### P1-6 发布反馈与单位经济（3 天）

**改动点**

- `PublishReconciler`：定时查询 `submitted` / `unknown` 状态的平台回执；拿到明确结果后写 `heron_publish_record`，拿不到就保持 `unknown` 并告警，不盲目重发。
- `NewsMetricServiceImpl` 增加平台指标入库：播放、完播率、3 秒留存、点赞、评论、涨粉；先支持手工 CSV 导入，再接官方 API。
- 新增 `heron_publish_metric` 表（或扩展现有表）：`publish_id`、`platform`、`captured_at`、`views`、`completion_rate`、`retention_3s`、`follows`、`raw_json`。
- 周报任务：按周汇总每条已发布视频的 `cost / views / completion / follows`，输出 `docs/reports/YYYY-Www.md`。
- 单位经济公式写进 `heron_run_summary` 视图：`cost_per_video`、`cost_per_1k_views`、`follows_per_1k_views`。

**验收**

- 至少 1 条已发布视频有完整的播放/完播/涨粉数据。
- 周报能回答「这条片花了多少、换来多少播放和涨粉」。
- `submitted` 超过 24 小时未回执时产生一条告警，不自动重发。

**回滚**

- 指标表只增不改；周报任务可关；CSV 导入保留为兜底。

---

### P2（第 6-11 周）：边界、模型与业务收敛

#### P2-1 模块边界（5 天）

- 目标包：`heron.kernel`（Run/Task/Attempt/Event/Artifact 契约）、`heron.content`（script/editorial/research/dataset）、`heron.studio`（director/scenes/render/quality）、`heron.distribution`（publish/metrics/assets）、`heron.app`（controller/config/wiring）。
- 第一步只做依赖图：ArchUnit 规则禁止 `studio -> distribution`、`content -> studio` 等反向依赖。
- 第二步用 Spring Modulith `ApplicationModules.of(...).verify()`；不在同一次提交里移动类。如果 Spring Modulith 版本与 Boot 4.1 不兼容，先只上 ArchUnit，不阻塞主线。
- 第三步按包迁移，一个包一笔提交，`mvn -pl ruoyi-modules/ruoyi-heron -am test` 每步绿。
- 验收：依赖图无环；`verify()` 通过；`shared/production` 至少拆成 `orchestration` / `render` / `review` / `artifact` 四个子包。

#### P2-2 内容模型收敛（4 天）

- 新增 `domain/ContentBrief.java`：
  - `source`: `news | dataset | trend | knowledge_pack`
  - `format`: `video | article`
  - `mode`: `template | creative`
  - `riskTier`: `low | medium | high`
- `ProductionServiceImpl.submit` 接受 `ContentBrief`；内部用 `LegacyBizTypeAdapter` 映射到现有 `ProductionBizType`，不影响历史任务。
- 新 API 不再暴露 `biz_type` 字符串；旧 API 保留一个版本。
- 删除 `music_video` 空枚举（确认无菜单、无任务、无测试引用后）。
- 新文档统一用 `ContentBrief` 术语；`kind=article` 只出现在 legacy 映射注释里。

#### P2-3 DAG 决策（3 天 spike + 5 天实施）

- Spike：用 12 镜成片测「串行 scene.render」与「按 4 个并发槽 fan-out」的墙钟差。
- 如果下降 >30%：增加 `parallel_group` + join 节点，`heron_task_dependency` 保留；`DagRunWorker` 支持一次领取多个 ready 节点。
- 如果下降 ≤30%：删除 `heron_task_dependency` 的「DAG」叙事，改为 `step_no` 线性状态机；图 API 继续用 `run_task` 列表。
- 验收：只有一种执行模型；不出现「图上是 DAG、实际是串行」的双语义。

> 执行状态（2026-12-03）：未做 12 镜墙钟 spike，因此**不引入 fan-out**；`DagRunWorker` 仍一次只领取一个 ready 节点，`heron_task_dependency` 只承担 readiness。对外文档与接口不再把当前实现描述成并行 DAG，图 API 以 `run_task` 列表为准。只有实测墙钟下降 >30% 才开 `parallel_group`。

#### P2-4 前端工作室拆分（4 天）

- `studio.vue` 拆成：
  - `StudioShell.vue`（布局、路由、权限）
  - `tabs/Overview.vue`、`Timeline.vue`、`Creative.vue`、`Assets.vue`、`Artifacts.vue`、`ReviewPublish.vue`
- 用 `springdoc` 导出的 OpenAPI + `openapi-typescript` 生成 `api/heron/generated.ts`；新代码不再手写 `types.ts`。
- 验收：`studio.vue` < 300 行；`vue-tsc --noEmit`、`oxlint`、`vite build` 全绿；新增一个后端字段不需要手改前端类型。

#### P2-5 业务线冻结（1 天）

- `application.yml` 增加 `heron.article.enabled=false` 默认；菜单种子不挂头条图文入口。
- `ArticleSandboxController` 保留，但不接真实发布；`ToutiaoPublishAdapter` 只在 `heron.article.publish-enabled=true` 时注册。
- 在 `docs/plans` 写清准入条件：Vibe 连续 20 条已发布、单条成本/收益可算、发布熔断验证通过，才评估头条真实发布。
- 验收：prod 默认无头条发布路径；前端无头条菜单；文档写明 gate。

> 执行状态（2026-12-03）：`application-prod.yml` 已加 `heron.production.article-enabled: false`，prod 默认冻结头条图文；dev/local/test 保持可开发。菜单种子未动，真实发布入口仍不在本期范围。重新打开的条件：Vibe 连续 20 条已发布、单条成本/收益可算、发布熔断验证通过。

---

## 5. 里程碑

> 单人 + AI 协作估算。最小闭环（P0 + P1-1 ~ P1-4）约 5 周；P1-5/P1-6 与 P2 是第二个月起的收敛项，总计约 11 周。半天投入按 20-22 周排。

| 周 | 工作包 | 出口 |
|---|---|---|
| 第 1-2 周 | P0-1 ~ P0-5 | 一个恢复扫描、一个队列 owner、阶段状态入库、终态一致、dev 不真发、无明文口令 |
| 第 3-4 周 | P1-1、P1-2 | 8 条确定性视觉检查上线；单镜成本闸与缓存可用 |
| 第 5 周 | P1-3、P1-4 | 6 个指标面板；错误码进响应 |
| 第 6 周 | P1-5、P1-6、P2-5 | 旧任务账停止写入；发布反馈可取数；头条线冻结 |
| 第 7-8 周 | P2-1 | 依赖图与 ArchUnit 规则落地；目标模块包成型 |
| 第 9-10 周 | P2-2、P2-3 | ContentBrief 接入新 Run；DAG 决策落地 |
| 第 11 周 | P2-4、收尾 | Studio 拆分；全量验收；文档同步 |

---

## 6. 验收标准

| 验收项 | 判据 | 验证方式 |
|---|---|---|
| 单一恢复扫描 | 只有一个类调用 `recoverExpired` / `recoverCancelling` | `grep` + 启动日志 + 代码评审 |
| 单一队列 owner | `vibe_video` 只由 `DagRunWorker` 领取；legacy 类型只由 `ProductionRunner` 领取 | 双 worker 并发集成测试 |
| 阶段可恢复 | 杀进程 + 删工作目录 + 重启，从下一节点继续；不重复计费 | `RunRecoveryIT`（mysql tag） |
| 终态一致 | 故障注入后 Run 与 Task 状态不矛盾 | `RunCompletionServiceTest` |
| 质量可测 | 8 条 objective checks；8 好 8 坏 fixture 判定正确；报告含 measured | `ObjectiveVisualChecksTest` + 历史目录回放 |
| 成本可控 | 开场 3 轮失败即停；单条成本 ≤ `heron.run.max-cost` | 日志 + `heron_run_summary` |
| 发布安全 | dev + `douyin-cli` 启动失败；prod 默认 sandbox | `HeronPublishGuardTest` |
| 发布反馈 | 至少 1 条已发布视频有播放/完播/涨粉数据；周报能算单条成本与收益 | `PublishMetricTest` + 周报样本 |
| 可观测 | `/actuator/prometheus` 有 5 类指标；Grafana 6 面板 | 本地起 Prometheus + 抓取 |
| 错误契约 | `code` / `details` 进响应；前端按 code 分支 | 契约测试 + 前端单测 |
| 任务账唯一 | 新 Run 只写 `heron_run_task` / `heron_task_attempt` | SQL 统计 + 代码评审 |
| 模块边界 | ArchUnit 规则通过；`ApplicationModules.verify()` 通过 | `mvn test` |
| 业务收敛 | `heron.article.enabled=false`；无头条生产发布路径 | 配置检查 + 菜单检查 |

---

## 7. 风险与回滚

| 风险 | 触发 | 对策 | 回滚 |
|---|---|---|---|
| R1 工作树 163 项未提交改动被覆盖 | 直接改文件/格式化 | 先按 owner 分组提交或 stash；不跑全量 formatter | `git stash` / 从 commit 恢复 |
| R2 Flyway 冲突 | 多人并行加迁移 | 17 位时间戳；先在 `heron_it_` 演练；不改已应用迁移 | 删新增迁移，重建测试库 |
| R3 阶段状态迁移丢数据 | `output_snapshot` 写失败 | 双写一个版本：DB + file；`RunStateStore` 可切换 | `heron.run.state-store=file` |
| R4 质量阈值误杀 | 阈值过严 | 阈值配置化；先回放 20 个历史目录；保留 VLM 兜底 | 关闭单条 check，回到旧审片 |
| R5 单事务锁范围过大 | `RunCompletionService` 持锁太久 | 只包 DB 写，不包文件/网络；事务内不调外部 | 切 `completion-single-tx=false` |
| R6 模块迁移引入行为变化 | 移动类时改逻辑 | 只改 package/import；一类一提交；每步编译 | 回滚该包提交 |
| R7 头条线范围蔓延 | 业务方催上线 | `heron.article.enabled=false`；沙箱 only；20 条 Vibe gate | 关开关，隐藏菜单 |

---

## 8. 不做清单

- 不引入 Temporal / Kafka / RabbitMQ / 微服务。
- 不做全量 DDD / COLA 四层 / 每个实体一个 Repository。
- 不在本期做第二条业务线的真实发布。
- 不重写创意链、渲染栈、AgentScope。
- 不做多租户、计费、配额、自助注册。
- 不自动清空 `heron_prod`；不物理删除历史表。
- 不加「一个全局开关就全线直发」的实现。
- 不为 DAG 而 DAG；不为模块化而模块化。

---

## 9. 第一天开工清单

1. `git status --porcelain` 逐项确认 163 个改动归属；由 owner 提交或 stash，不覆盖。
2. 建分支：`feature/arch-stabilization`。
3. 加 `RunRecoveryScheduler`；从 `ProductionRunner.tick()` / `DagRunWorker.tick()` 删除恢复调用。
4. 加 `RunCompletionService` 与失败注入测试。
5. 加 `ProductionResultVo.stateJson`；`RunTaskServiceImpl.succeed` 写 `output_snapshot`；`VibeStageOrchestrator` 从 DB 读状态。
6. 改 `application-dev.yml`：`publish-adapter: sandbox`；明文口令改 `${HERON_DB_PASSWORD}`。
7. 跑：
   ```powershell
   mvn -pl ruoyi-modules/ruoyi-heron -am test
   mvn -pl ruoyi-admin -am package
   node --test data/tools/benchmark/*.test.mjs
   ```
8. 更新 `CODE_WIKI.md` 第 5、8、10 节；在本文档「执行记录」追加第一条。

---

## 附录 A：关键文件

| 文件 | 作用 |
|---|---|
| `config/HeronProductionConfiguration.java` | worker / pipeline Bean 装配；P0-1 主战场 |
| `service/impl/shared/production/ProductionRunner.java` | legacy 排空器；P0-1 降级 |
| `service/impl/shared/production/DagRunWorker.java` | Vibe DAG 执行器；P0-1/P0-2/P0-3 主战场 |
| `service/impl/shared/production/VibeStageOrchestrator.java` | 11 阶段编排与 `stage-state.json`；P0-2 主战场 |
| `service/impl/shared/production/RunTaskServiceImpl.java` | RunTask / Attempt / Event 写入；P0-3/P1-5 主战场 |
| `service/impl/shared/production/ProductionExecutionServiceImpl.java` | 旧任务状态机与 `HeronTaskStep`；P1-5/P1-2 主战场 |
| `service/impl/shared/support/ProductionArtifactService.java` | 产物与工作目录清理；P0-2 需改注释与行为 |
| `controller/HeronExceptionHandler.java` | 错误契约；P1-4 主战场 |
| `service/impl/shared/quality/QualityCriteria.java` | 10 条判据；P1-1 扩展 |
| `service/impl/shared/quality/QualityReviewer.java` | VLM 审片；P1-1 接入 objective checks |
| `service/impl/shared/support/ModelPriceConfig.java` | `heron.run.max-cost`；P1-2 |
| `ruoyi-admin/src/main/resources/application-dev.yml` | dev 开关与发布出口；P0-4/P0-5 |
| `ruoyi-admin/src/main/resources/db/migration/V20261203150000000__run_task_dag.sql` | RunTask / Dependency / Attempt / Event 表结构；P0-2/P1-5 参考 |
| `heron-ui/src/views/heron/news/work/studio.vue` | 75 KB 单页；P2-4 |

---

## 附录 B：代码证据索引

| 证据 | 位置 |
|---|---|
| 双 worker 装配 | `HeronProductionConfiguration.java:130-156` |
| 双恢复调用 | `ProductionRunner.java:100-103`；`DagRunWorker.java:97-100` |
| 阶段状态文件 | `VibeStageOrchestrator.java:65, 565-578` |
| 终结后删目录 | `DagRunWorker.java:205-210`；`ProductionArtifactService.java:103` |
| Run/Task 分两次写 | `DagRunWorker.java:205-218` |
| 旧任务账写入 | `ProductionExecutionServiceImpl.java`（`HeronTaskStep`） |
| 新任务账写入 | `RunTaskServiceImpl.java:104-623` |
| 错误码只进日志 | `HeronExceptionHandler.java:43-44` |
| 明文口令 | `application-dev.yml:107`；`application-prod.yml:110` |
| dev 真实发布出口 | `application-dev.yml:416` |
| 质量判据分层 | `QualityCriteria.java:33-42` |
| Golden 跑次 | `golden-video-benchmark.md` 记录区 |

---

## 执行记录

| 日期 | 动作 | 提交 |
|---|---|---|
| 2026-12-03 | 计划创建，待评审 | — |
| 2026-12-03 | P0-1~P0-5 落地：唯一恢复扫描、阶段状态入库、Run/Task 终态同事务、dev 发布出口守卫、明文库口令改环境变量；P1-4 后端错误契约同步落地。全量 `mvn -pl ruoyi-modules/ruoyi-heron test`：1268 通过、0 失败、8 跳过。 | 已提交 `471da94df`（`dev`）；提交包含 M2 DAG、热点图文线与 P0，未推送 |
| 2026-12-03 | P0-0 部分执行：未单独建 `feature/arch-stabilization` 分支、未打 `arch-baseline` tag；已在 `dev` 上创建 checkpoint 提交 `471da94df`，未推送。 | `471da94df` |
| 2026-12-03 | 按域包结构第一轮迁移：`controller -> app.controller`、`config -> app.config`、`service -> api`、`mapper -> persistence.mapper`、`shared.production -> studio.production`、`shared.quality -> studio.quality`、`shared.media -> studio.media`、`shared.support -> kernel.support`、`shared.publish -> distribution.publish`、研究/来源/图文/数据/知识/趋势 -> `content.*`；新增 `PackageBoundaryTest`（6 条）与 `PackageDeclarationTest`（目录/包名一致）。全量测试 1289 通过、0 失败、8 跳过。 | 未提交（工作树） |
