# Heron 项目化生产（Project / Run / Task）实施计划

**日期：** 2026-12-03  
**前置设计：** [heron_project_task_architecture.md](../reference/root/heron_project_task_architecture.md)  
**状态：** M0–M5 分批落地中（2026-12-03 更新）

---

## 实施状态（2026-12-03）

- **M0 契约**：完成。6 个状态枚举 + 节点/执行器/API 契约附录。
- **M1 Project + Run**：完成。项目表/CRUD/API、Run 关联字段、项目库与 Studio 前端；旧 NewsWork 入口不自动补项目（数据清空后无历史作品）。
- **M2 DAG 内核**：完成 11 阶段节点。`heron_run_task / heron_task_dependency / heron_task_attempt / heron_run_event` 表、`DagRunWorker`、claim/lease/heartbeat/retry/recovery；`VibeStageOrchestrator` 把一条 Run 拆成 `brief.main → evidence.check → director.main → visual.bible → storyboard.main → opening.render → opening.review → scene.render → final.render → final.review → finalize.main`，阶段状态写入稳定工作目录的 `stage-state.json`，失败只重跑当前节点及其下游。旧 `run.pipeline` 单节点保留给历史 Run；新 `vibe_video` Run 才规划 11 节点。
- **M3 可观测**：完成后端 graph/tasks/detail/retry/events API 与 Studio“生产流程”“版本历史”页签；生产监控页的全量跨项目改造尚未做。
- **M4 产物与资产**：完成 `heron_artifact` 目录、`heron_asset / heron_asset_version / heron_run_asset` 表与服务/API、资产库页面、Studio“资产使用”“产物文件”页签；**资产选择已接入导演链路（2026-12-03）**：`RunAssetResolver` 读 `heron_run_asset` 拼不可变 `BoundAsset` 快照，`brief.main` 把绑定资产冻结进 `stage-state.json`；`director.main` 的 BGM 由 `chooseBgm` 接管（PINNED 文件不可用直接 409 `asset_pinned_missing`，PREFERRED 不可用回落曲库留痕）；`prepareAudio` 的音色走 `boundVoiceKey`（PINNED 缺 voiceKey 拒绝）；`visual.bible` 把 CHARACTER/SCENE/PROP/STYLE 注入视觉导演输入并在提示词里声明 PINNED 不可另起炉灶；新增 `asset_binding` 闸（measured 只记数字/布尔）。
- **M5 统一入口**：完成 Studio 六页签与旧工作室/审片/发布入口链接；旧入口的物理退场（删菜单/bean）未做。

**已验证（2026-12-03）**：开发环境项目 Run 经 `admissionLane` 进入 `vibe_video`，库里生成 11 个节点 / 10 条依赖；DAG Worker 能领取并执行 `brief.main`，空证据占位项目按 `news_script_source` 正确失败，下游全部 `blocked`、Run `failed`。未跑真实四题材完整 11 阶段成片（会触发模型与渲染调用）。

**资产链路验证（2026-12-03）**：单元级已覆盖——`RunAssetCatalogServiceTest`（拼快照、缺档即拒、版本归属校验、空绑定）、`VibeStageAssetsTest`（PINNED 优先/AUTO 不接管、manifest/source 可用文件判定、PINNED 缺 voiceKey 抛错、BoundAsset JSON 往返）、`VibeStageStateTest` 扩展 `boundAssets` 往返。接口级已验证：创建资产→版本（manifest 指向 `data/audio/bgm` 真实 mp3）→项目→Run→`POST /heron/runs/{id}/assets` 绑定 PINNED 成功，`heron_run_asset` 落行。绑定资产冻结进 `stage-state.json` 与 `asset_binding` 闸需真实证据跑到 `director.main` 才能端到端观察到（手工证据注入后 brief.main 在真实模型写稿中）。



## 0. 已确认的决策与前提

1. **架构全量落地**：Project / Run / Task / Attempt / Artifact / Asset 六层，按 M0–M5 分里程碑推进。
2. **数据策略：清空重来**。现有 `heron_dev`（29 作品 / 31 任务）与 `heron_prod`（22 作品 / 35 任务）的业务数据视为开发数据：
   - 不做历史回填；
   - 不写 legacy 双读、不写双写兼容层；
   - 清空动作是一次性显式操作（执行前先 `mysqldump` 备份，且再次确认 `heron_prod` 是否为 `heronaigc.top` 背后的库）。
3. **不重写创意生产链**：`CreativeDirector`、`CreativeContracts`、各闸门、渲染与审片逻辑原样保留，只改变调度边界与记录方式。
4. **单应用单库**：Orchestrator 与 Worker 仍在 `ruoyi-admin` 同一进程，MySQL 作持久化队列；不引入 Temporal / MQ / 微服务。
5. **Flyway 规则**：新迁移一律 `V{17位UTC时间戳}__{描述}.sql`；不修改已应用迁移。

### Phase 0 对账结论（已完成，无需再做）

| 检查项 | 结论 |
|---|---|
| 主键列名 | 六张核心表主键均为 `id`（文档担心的 `task_id` 不一致不存在） |
| Flyway | 最新 `20261202015700382`，17 位时间戳规则已生效 |
| 已有资产表 | `heron_media_asset` 已存在（平铺媒体资产，含前端页面）；`heron_production_artifact` 是证据抓取表，不是文件产物目录 |
| 缺口 | 无 `heron_video_project` / `heron_run_task` / `heron_task_dependency` / `heron_task_attempt` / `heron_artifact` / `heron_run_asset` |

---

## 1. 目标与非目标

### 目标

- 以视频项目为根对象：一个项目多条 Run，每条 Run 冻结自己的输入上下文。
- Run 内任务 DAG：可并行、可独立重试、可观测、可恢复；任一步失败能回答“哪条闸、哪段输入、为什么拒”。
- 交付版本（VideoVersion）与运行状态（Run）分离；审片与发布指纹保持不变。
- 前端提供项目库、项目 Studio、跨项目执行监控三个主入口。

### 非目标（本期明确不做）

- 可视化 DAG 编辑器。
- 微服务拆分、Temporal / Kafka / RabbitMQ。
- 多租户、计费、配额。
- 每个模型 Token 一条 Task 的微任务化。

---

## 2. 迁移策略：干净切换

因为数据可清空，采用“干净切换”，不采用文档默认的双轨兼容：

- 新表直接建；不写回填脚本。
- 现有表只加 nullable 关联列；旧数据由一次性脚本清空（不写成 Flyway 删除语句）。
- M1–M2 期间旧新闻入口继续可用，但必须经过 `ensureProjectForWork()` 自动建 Project，保证每条新 Run 都有 `project_id`。
- M2 完成后停止旧 `ProductionRunner` 对 vibe 队列的轮询：所有新 Run 走 DAG；开发库中历史 queued/running 任务直接清空。
- 不写长期兼容层；M5 删除旧入口、旧 pipeline bean 与菜单。

---

## 3. 里程碑

### M0 契约冻结（1–2 天）

- 状态枚举：`ProjectStatus` / `RunStatus` / `RunTaskStatus` / `AttemptStatus`。
- 节点注册表：`nodeKey`、`taskType`、`executorType`、`executorKey` 白名单与命名规则。
- 每个节点的输入/输出 JSON schema 最小约定（只定结构，不写实现）。
- 交付：枚举类 + 契约附录；**不建表、不改业务代码**。

**Exit：** 后续 M1/M2 的实体、API、前端类型可以直接按契约写，不再临时改字段。

### M1 Project + Run（约 1 周）

**Migration（一条或多条 17 位时间戳迁移）：**

- `CREATE TABLE heron_video_project`（`id` 主键、审计列与 `BaseEntity` 一致；不加 `tenant_id`）。
- `ALTER TABLE heron_production_task` 增加：`project_id`、`run_no`、`run_kind`、`parent_run_id`、`context_id`、`graph_version`、`plan_hash`。
- `ALTER TABLE heron_video_version` 增加：`project_id`、`context_id`。
- `ALTER TABLE heron_production_context` 增加：`project_id`。
- 回填完成前不建非空唯一键（本计划无回填，可在清空后直接加 `UNIQUE(project_id, run_no)`）。

**后端：**

- `domain/HeronVideoProject` + BO/VO/Mapper/Service/Controller；扩展 `HeronProductionTask`。
- API：`GET/POST /heron/projects`、`GET/PATCH /heron/projects/{id}`、`POST /heron/projects/{id}/runs`、`GET .../runs`、`GET /heron/runs/{runId}`、`POST /heron/projects/{id}/runs/{runId}/rerun`。
- Run 创建复用 `ProductionServiceImpl.submit()` 的事务、lane 锁、requestKey 幂等与输入冻结；新增 project/run 字段写入。
- 提交时按文稿证据 `news_explainer`（`kind=article`）进入现有准入；`creativeEngine` 开启时由 `admissionLane` 自动转入 `vibe_video` 执行队列。
- 项目原生主题没有作品时，内部补一条占位候选 + 承载作品供现有 pipeline 使用（`shortcut`，M2 引入 Project 原生 Domain 后删除）。
- **旧 NewsWork 入口不自动补项目**：数据按“清空重来”处理，M1 只保证新项目发起的 Run 有 `project_id`；旧入口在 M5 退场。
- Run 终结后的项目状态由读取时对账回写（M2 改为子任务 DAG 聚合器推送）。

**前端（heron-ui）：**

- `src/api/heron/project/`、`src/api/heron/run/`（index.ts + types.ts）。
- `src/views/heron/project/index.vue`（项目库）+ `create.vue`（三步向导：选题与证据 / 创意与 AI 职能 / 输出规格）。
- `src/views/heron/project/studio.vue`（首版容器，嵌入现有工作室组件与 `CreativeVersionPanel`）。
- 菜单与路由。

**测试：**

- Project CRUD、对象级权限 scope。
- Run 创建幂等（requestKey 重复提交）。
- legacy 路径自动建 Project 且 `project_id` 正确写入。

**Exit：** 新建项目 → 发起 Run → 旧 pipeline 执行 → 项目页能看到 Run、版本与成片；旧新闻入口仍可用。

### M2 DAG 内核（约 3–4 周，最大块）

**Migration：**

- `CREATE TABLE heron_run_task` / `heron_task_dependency` / `heron_task_attempt`。
- `ALTER TABLE heron_usage_record` 增加 `run_task_id`、`task_attempt_id`。

**后端：**

- `PlanService`：节点白名单、输入输出 schema 校验、依赖完整性、无环、预算。
- `TaskRepository` / `Scheduler`：`FOR UPDATE SKIP LOCKED` 领取、attempt 递增、lease token、heartbeat、`retry_wait`、恢复扫描、取消级联。
- `ExecutorRegistry`：`java` / `agentscope` / `process` 三类执行器适配；模型不能直接指定类名或 Shell。
- 首批节点：`production_brief`、`creative_director`、`evidence_check`、`visual_bible`、`storyboard`、`opening_render`、`opening_review`、`scene_render`、`final_render`、`final_review`、`finalize`。
- **执行体复用现有 stage 内部实现**（`NewsDirectorExecutionStage`、`NewsRenderStage`、`ProductionGates` 等），只换调度边界；不同时改闸逻辑。
- 新 Run 走 DAG；旧 `ProductionRunner` 停止接收新 vibe 任务。

**测试（必须覆盖）：**

- 双 Worker 抢同一 Task，只有一个成功。
- 租约过期回收；旧 lease 提交被拒（fencing）。
- 依赖满足才 ready；取消级联；`unknown` 外部结果不盲重试。
- 服务重启后 queued / retry_wait / 过期租约可恢复。

**Exit：** 四题材验收集至少一条完整跑通 DAG，含开场试片门禁与单镜返工。

### M3 可观测 + 单节点重试（约 1 周）

- API：`GET /heron/runs/{id}/graph`、`GET /heron/runs/{id}/tasks`、`GET /heron/tasks/{id}`（含 Attempt 历史）、`POST /heron/tasks/{id}/retry`、`GET /heron/runs/{id}/events`（复用现有 push/SSE 能力）。
- 前端：`production/index.vue` 改为跨项目执行监控；`RunGraph.vue`、`TaskDetailDrawer.vue`；Studio 增加“生产流程”页签。
- 重试按钮只在后端返回 `retryable=true` 且 inputHash 未变时显示。
- 测试：retry 资格校验；事件断线补发。

**Exit：** 失败节点可在 UI 定位，看到输入/输出/模型/Attempt，符合条件可单点重试。

### M4 Artifact 目录 + 资产库（约 1–2 周）

- Migration：`CREATE TABLE heron_artifact`；扩展 `heron_media_asset` 为资产主档并新增 `heron_media_asset_version`；`CREATE TABLE heron_run_asset`。
- 后端：`ArtifactCatalogService` 包现有 `ProductionArtifactService`（保留原子定稿、SHA、OSS/磁盘访问）；资产版本不可变，Run 冻结引用具体 `asset_version_id`。
- `selection_mode`：`AUTO / PREFERRED / PINNED`；PINNED 是硬约束，不可用时任务 `BLOCKED` 并说明原因。
- 前端：资产库列表/详情（角色、场景、道具、风格、BGM、配音）；Studio 增加“资产使用”“产物文件”页签。
- 测试：新写入的 artifact 与 storage 的 SHA 一致性；PINNED 不可被静默替换。

**Exit：** 项目产物可按 Run/Task 检索；Run 使用的资产版本可追溯；锁定资产不会被 Agent 替换。

### M5 统一入口与旧链路退场（约 1 周）

- Studio 六个页签齐全：生产流程 / 版本历史 / 创意档案 / 资产使用 / 产物文件 / 审片与发布。
- 项目库成为默认入口；`editorial` 定位为决策日志；旧 NewsWork 入口重定向或移除。
- 删除旧 pipeline bean、旧队列轮询与旧菜单；保留历史表结构（不物理删表）。
- 全量验收（见 §4）。

**Exit：** 用户从“视频项目”进入完成全流程；旧入口不再写新数据；文档 §9 验收项全部通过。

---

## 4. 验收标准（对应文档 §9）

### 数据与状态

- 一条 Project 多条 Run；每次 Run 与 Version 的关联唯一且可回溯。
- 项目改标题/偏好不改变已运行 Run 的冻结输入。
- 所有 Task 有稳定 `nodeKey`、`inputHash`、Attempt 历史与可追溯产物。
- DAG 无环；success 依赖全部满足才解锁下游。
- retry 只在后端证明输入未变、错误可重试、租约安全时允许。
- 服务重启后 queued / retry_wait / 过期租约可恢复。
- 外部调用结果未知时不自动重复收费或重复发布。
- VideoVersion 审核/发布状态不与 Run 状态混用；审批指纹绑定成片与 contact sheet。

### 前端

- 从“视频项目”进入能看到项目状态、历史 Run、最终成片。
- 失败节点可查看错误、输入、输出、模型/执行器、Attempt 和重试资格。
- 手工选题、候选导入、研究导入都能创建 Project；新项目不要求先有 NewsWork。
- 角色/场景/道具默认自动；锁定资产不可被静默替换。
- 旧 NewsWork / VideoVersion / PublishAttempt 历史数据无丢失（表保留，数据按“清空重来”决策处理）。

### 工程验证

- 后端：单元测试 + MySQL 集成测试（`HeronMysqlTestSupport`，临时 `heron_it_` 库，跑完 drop）+ 并发 claim/lease/recovery 测试。
- 前端：`pnpm exec vue-tsc --noEmit`、`pnpm lint`、`pnpm build`。
- 渲染：保留现有 render tests；每个 Executor 校验产物 schema 与 SHA；同一冻结输入可复现关键产物。
- 迁移：隔离库从当前 baseline 升级到新版本；`heron_dev` 重建后可完整跑通验收题材。

---

## 5. 风险与对策

| 风险 | 对策 |
|---|---|
| R1 stage 抽取破坏创意链 | 每个节点先“包旧实现”，冻结输入做前后产物对比；不同时改闸逻辑 |
| R2 lease/恢复语义回归 | 复用 `ProductionExecutionServiceImpl` 的 fencing 规则与现有测试；新增并发测试 |
| R3 Flyway 冲突 | 每分支独立 17 位时间戳；不改已应用迁移；先在隔离库演练 |
| R4 前端成为状态真相 | 前端只缓存选中详情与事件流；服务端数据库是唯一真相 |
| R5 范围蔓延 | M0–M5 之外的新功能不进本次分支；闸门优化单独提交 |
| R6 误清 `heron_prod` | 清空前先 `mysqldump`；再次确认该库是否为 `heronaigc.top` 背后的库 |

---

## 6. 开工顺序

```
M0 契约（1–2d）
  → M1 Project + Run（5–7d）
  → 验收：新建项目到成片走通旧 pipeline
  → M2 DAG 主链（15–20d）
  → M3 可观测 + 重试（5–7d）
  → M4 Artifact + 资产库（7–10d）
  → M5 统一入口与退场（5–7d）
```

M4 的表结构可在 M2 期间并行起草，但代码在 M2 稳定后合入。

**粗估总量：** 38–53 个工作日（约 8–11 周，单人 + Claude 协作，含验收与返工）。

---

## 7. 第一批具体任务（M0 + M1 可直接开工）

1. 新建分支（按 git-xywh：`feature/project-run-foundation` 或当前 `dev` 直开，遵循仓库习惯）。
2. M0：写四个状态枚举、节点注册表、输入输出 schema 契约附录。
3. M0：在 `docs/plans/` 记录契约，评审通过后冻结。
4. M1：写 Flyway 迁移（17 位时间戳）。
5. M1：`HeronVideoProject` 全链路（domain/bo/vo/mapper/service/controller）。
6. M1：扩展 `HeronProductionTask` / `HeronVideoVersion` / `HeronProductionContext`。
7. M1：Run 创建入口 + `ensureProjectForWork`。
8. M1：前端项目库、创建向导、Studio 容器。
9. M1：测试 + `mvn -pl ruoyi-admin -am package` + 前端 `vue-tsc/lint/build`。
10. 验收 M1 Exit 后进入 M2。

---

**文档结束**
