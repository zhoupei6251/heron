# Heron 项目化视频生产架构与前端重构方案

> 基于当前 dev 源码与业务契约的架构设计提案

**设计基线：** `heron/dev` 与 `heron-ui/dev` 当前可见源码、仓库内 2026-12-02 Vibe 单线业务设计及术语对齐文档  
**文档版本：** 1.0  
**日期：** 2026-12-02  
**目标：** 将一次视频生产提升为可管理、可观察、可恢复、可复用的项目化生产系统，同时保留现有 Vibe 创作引擎与生产安全机制。

---

# 目录

- [0. 结论先行](#0-结论先行)
- [1. 代码与现有表结构审查](#1-代码与现有表结构审查)
- [2. 目标领域模型](#2-目标领域模型)
- [3. 数据库目标设计](#3-数据库目标设计)
- [4. 动态任务 DAG 与执行机制](#4-动态任务-dag-与执行机制)
- [5. API 合同建议](#5-api-合同建议)
- [6. 前端业务重构设计](#6-前端业务重构设计)
- [7. 后端代码结构重构](#7-后端代码结构重构)
- [8. 迁移实施计划](#8-迁移实施计划)
- [9. 验收标准](#9-验收标准)
- [10. 需要明确的架构决策](#10-需要明确的架构决策)
- [附录 A：新旧对象映射](#附录-a新旧对象映射)
- [附录 B：需要改动的主要源码位置](#附录-b需要改动的主要源码位置)
- [附录 C：审查参考文件](#附录-c审查参考文件)
- [附录 D：核心表 DDL 草案](#附录-d核心表-ddl-草案)

---

# 0. 结论先行

**建议现在就建设 Project / Run / Task / Attempt / Artifact 五层生产模型，但不重写现有生产底座，也不先做复杂流程编辑器。**

Heron 现有实现已经具备生产请求账本、数据库容量锁、幂等提交、输入快照、租约心跳、进程身份、失败恢复、阶段轨迹、模型用量、产物校验和版本审片。缺失的不是“再做一套任务系统”，而是三个产品与工程层次：

1. **Project（视频项目）**：一条视频从选题、证据、创意配置到最终成片的长期业务对象。
2. **Run（生产运行）**：项目的一次生产/重制/修复过程。现有 `heron_production_task` 已经承担了大部分 Run 职责，应保留物理表并在领域语义上升级。
3. **Task（可调度节点）**：Run 内可以独立领取、记录输入输出、失败、重试和并行执行的业务任务。现有 `heron_task_step` 是阶段轨迹，不是可调度任务，不能直接改名复用。

建议的演进路线：

- 新增 `heron_video_project`，作为 Vibe 视频项目根实体。
- 将现有 `heron_production_task` 继续作为 Run 账本，补充 `project_id / run_no / run_kind / context_id` 等关联字段。
- 新增 `heron_run_task`、`heron_task_dependency`、`heron_task_attempt`，建立可动态生成的任务 DAG。
- 保留 `heron_task_step` 作为旧流水线阶段和兼容观测记录；新流程不再把它当调度依据。
- 复用 `heron_production_context` 冻结输入、`heron_video_version` 保存不可变交付版本、`ProductionArtifactService` 处理文件定稿与 OSS；后续再把产物清单关系化。
- 前端业务页面以“视频项目”为主入口，保留现有 `CreativeVersionPanel`、工作室播放器、分镜定位、开头试片、审片与发布回执能力，重构项目、运行和执行监控之间的关系。

**不建议：** 立即引入 Temporal、Kafka/RabbitMQ 或微服务拆分；不建议先做可视化 DAG 编辑器；不建议为了“每个 Token 调用一条 Task”而把系统拆成海量任务节点。

# 1. 代码与现有表结构审查

## 1.1 审查范围与基线说明

本方案针对以下两个仓库的 `dev` 业务源码，以及仓库内 2026-12-02 业务对齐文档进行交叉核对：

- 后端：[`zhoupei6251/heron`](https://github.com/zhoupei6251/heron/tree/dev)
- 前端：[`zhoupei6251/heron-ui`](https://github.com/zhoupei6251/heron-ui/tree/dev)
- 后端产品约束：`docs/plans/2026-12-02-vibe-single-line-business-design.md`
- 术语与迁移约束：`docs/plans/2026-12-02-vibe-terminology-and-model-alignment.md`
- 当前代码组织：后端 `README.md`、前端 `README.md`、`CODE_WIKI.md`

说明：GitHub `dev` 分支的文件内容可以读取，但本次未连接用户生产数据库，也未读取生产库 `flyway_schema_history` 和 `SHOW CREATE TABLE`。因此本文是**基于仓库源码与迁移脚本的架构设计**，不是生产库现状证明，也不是可直接执行的最终迁移 SQL。正式迁移前必须做一次线上只读 schema 对账。

## 1.2 当前后端已经具备的能力

| 当前对象 / 类 | 现有职责 | 本方案处理方式 |
|---|---|---|
| `heron_production_lane` | 按 `biz_type` 管理队列容量与执行槽 | 保留。逻辑名称统一为执行队列 / scheduling lane |
| `heron_production_task` / `HeronProductionTask` | 一次提交请求的账本；有 request key/hash、input hash/snapshot、状态、attempt、run token、lease、heartbeat、cancel、错误信息 | 保留物理表，领域语义升级为 Run |
| `heron_task_step` / `HeronTaskStep` | 按 attempt 与 stage 记录阶段状态、错误、证据与运行身份 | 保留为阶段轨迹，不作为新调度单元 |
| `heron_usage_record` / `HeronUsageRecord` | 外部模型调用账本，未知 Token 保持 `null` | 保留，增加子任务/尝试关联字段 |
| `heron_production_context` / `HeronProductionContext` | 一次生产的不可变上下文，带 schemaVersion、contentHash、contentJson、父上下文与 revisionReason | 复用为 Run 输入快照的规范来源，不再另造第二套上下文表 |
| `heron_news_work` / `HeronNewsWork` | 绑定新闻候选的可编辑作品草稿、修订号、当前版本、活动任务 | 作为 legacy 新闻作品适配层，不作为所有 Vibe 项目的根实体 |
| `heron_video_version` / `HeronVideoVersion` | 不可变版本输入、脚本、产物清单、检查、AI 审稿、人工审核、发布事实与指纹 | 保留作为交付版本；新增 Project 关联 |
| `ProductionArtifactService` | 工作目录、产物原子定稿、SHA-256、存储键、可选 OSS 上传、受保护读取 | 复用，不重写文件存储层 |
| `ProductionRunner` | 轮询队列、领取 Run、线程池执行整条 pipeline、心跳与取消 | 保留其可靠性语义，逐步把调度粒度下沉到 child Task |
| `ProductionRecoveryService` | 租约过期恢复；先确认旧进程停止；外部结果未知时不盲目重试 | 保留并扩展到子任务层 |

现有 `ProductionServiceImpl.submit()` 已有事务准入、lane 锁、requestKey 幂等、业务对象锁、版本预留、冻结输入落库。`ProductionExecutionServiceImpl` 已有 claim、attemptNo、runToken、租约和心跳保护。`ProductionRunner` 当前仍是“领一条生产任务，然后调用一个完整 `IProductionPipeline.execute()`”的运行模型；线程池和容量控制已经存在，但尚未下沉到每个业务节点。

## 1.3 当前前端已经有的能力

| 页面 / 组件 | 已实现内容 | 新架构中的定位 |
|---|---|---|
| `src/views/heron/news/work/studio.vue` | 版本历史、播放器、成片与开头试片预览、下载、分镜时间定位、质量检查、稿件与审片信息、发布回执 | 升级为 Project Studio，尽量抽取复用，不推倒重做 |
| `CreativeVersionPanel.vue` | 创作概要、分镜时间轴、视觉与技法、审片与返工记录 | 保留为项目详情中的“创意档案”面板 |
| `src/views/heron/production/index.vue` | 任务筛选、状态/阶段/进度/尝试次数、详情抽屉、阶段记录、模型用量、产物证据、取消 | 改造成跨项目执行监控，显示 Run 与子任务树 |
| `src/api/heron/production/types.ts` | `ProductionTask`、`ProductionStep`、`ProductionUsage`、`ProductionFile` 等类型 | 演进为 Project / Run / RunTask / Attempt / Artifact 类型 |
| `src/views/heron/editorial/index.vue` | 总编辑决策记录、候选池、选择、审稿等过程信息 | 保留为“自动选题与决策记录”，不再充当项目主页 |
| `news/work` 列表与详情 | 认领作品、草稿、逐版审片、生成入口 | 逐步迁移到统一项目入口，旧路由作为兼容入口 |

前端不是需要从零设计。主要问题是：当前“作品工作室”和“生产任务中心”围绕 `news_work` 与单次 task 展开；用户无法先从一个视频项目看到所有 Run、每个 Run 的 DAG、失败 Task 的单独重试、角色/场景/道具选用以及完整产物档案。

## 1.4 当前最重要的结构缺口

1. **缺少通用视频项目根对象。** `heron_news_work.candidate_id` 唯一且与候选绑定，适合新闻候选转作品，不适合作为手工选题、研究选题和未来多种 Vibe 主题的统一根对象。
2. **Run 与 Project 混在业务对象关系里。** `heron_production_task` 记录一次生成请求，但没有通用 `project_id / run_no`，历史版本只能从 work/version/task 之间绕查。
3. **Stage 不是 Task。** `heron_task_step` 的 JavaDoc 明确其“任务阶段轨迹，不单独作为可调度作业”。它没有独立队列、依赖、输入/输出 hash、租约或自己的重试策略。
4. **用量记录无法定位到新 DAG 节点。** `heron_usage_record` 当前关联 Run task + attempt + stage；引入并行子任务后，需要 `run_task_id / task_attempt_id` 维度。
5. **产物可追溯，但不是统一可检索实体。** 当前产物通过 manifest、artifactId、storageKey、hash 与文件服务追踪；对单个 Task 的输入/输出、封面、试片、镜头、音频、QA 报告做统一查询和筛选还不够方便。
6. **没有通用角色/场景/道具资产目录。** 当前存在 `data/creative-knowledge`、视觉技法卡、HyperFrames blocks/components、BGM catalog、模板与本地产物目录；这不等同于可版本化的角色/场景/道具资产库。
7. **执行器仍以整条 pipeline 为调度边界。** 一条 Run 的长流程由单个 pipeline 方法串行执行，无法由调度器独立并行研究、角色生成、镜头生成、渲染和审片。

## 1.5 数据库迁移的特别风险

仓库 README 明确说明：`script/sql/heron/001~045` 是历史基线/查阅材料，部署使用 Flyway；新迁移应放在 `ruoyi-admin/src/main/resources/db/migration/`，已经应用的迁移不能修改。`NewsMysqlTestSupport` 也明确把 Flyway 迁移目录作为 schema 的唯一定义来源。

同时，历史 `001-production.sql` 的主键列命名（如 `task_id / step_id / usage_id`）与当前部分 Java 实体的 `@TableId("id")` 映射存在需要核对的差异。不能从历史 SQL 文件直接推断线上真实列名。**实施前必须：**

- 查询生产库 `flyway_schema_history`，确认实际已应用版本与 checksum。
- 对 `heron_production_task / heron_task_step / heron_usage_record / heron_production_context / heron_news_work / heron_video_version` 执行 `SHOW CREATE TABLE`。
- 对照当前实体 `@TableId`、Mapper SQL 与线上真实列，形成 schema baseline。
- 新增迁移使用新的 17 位 UTC timestamp 版本，不修改已应用文件；先在隔离 MySQL 库做升级与回滚演练。

# 2. 目标领域模型

## 2.1 五个核心概念

| 概念 | 定义 | 生命周期 | 是否可独立重试 |
|---|---|---|---|
| **Project** | 一条视频作品的长期业务身份，含选题、证据入口、制作偏好和历史版本 | 从草稿创建，到归档 | 不重试；它是容器 |
| **Run** | 项目的一次完整生产运行，绑定当次冻结上下文和产物版本 | queued → running → success / failed / cancelled | 可以新建 Run；不是在原 Run 上覆盖输入 |
| **Task** | Run 内一个语义完整、可单独执行的业务节点 | blocked → ready → running → success / failed / retry_wait | 可以在输入不变时重试 |
| **Attempt** | 某个 Task 的一次实际执行尝试，记录模型/执行器请求与结果 | claimed → running → terminal | 每次重试都新增 Attempt |
| **Artifact** | Task 或 Run 产生的文件或结构化结果，如脚本、Storyboard、开头试片、MP4、QA 报告 | temporary → finalized → available / expired | 不覆盖旧产物；新结果产生新 Artifact |

另外保留两个业务实体：

- **VideoVersion**：用户可审片、批准、发布的不可变交付版本。它和 Run 相关，但不是 Run 的同义词；审核状态、发布状态与运行状态必须分开。
- **Asset**：可以跨 Project 复用的角色、场景、道具、风格、配音、BGM 等资产。资产版本不可变，Run 记录使用了哪个版本。

## 2.2 目标关系图

```text
VideoProject（视频项目）
  ├── Evidence / ProductionBrief（证据与制作单）
  ├── ProjectConfig（可编辑默认配置）
  ├── Run #1 ──────────────────────────────────────────┐
  │    ├── ProductionContext（不可变输入快照）          │
  │    ├── RunTask DAG                                  │
  │    │    ├── Task A ── Attempt 1 / 2                 │
  │    │    ├── Task B ── Attempt 1                     │
  │    │    └── Task C ── Attempt 1                     │
  │    ├── RunAsset（本次选用的资产版本）                │
  │    ├── Artifact（中间产物与成片）                    │
  │    └── VideoVersion（交付版本）                     │
  ├── Run #2（重制 / 新策略 / 新素材）                  │
  └── Version History                                   │
                                                         │
Asset Library（角色 / 场景 / 道具 / 风格 / 音频）─────────┘
```

核心基数：Project 1:N Run；Run 1:N Task；Task 1:N Attempt；Run Task N:N Dependency；Task/Run/Version 1:N Artifact；Run N:N AssetVersion。

## 2.3 Project / Run / Version 的边界

- Project 代表“我要做哪一条视频”，标题、主题、运营标签和默认制作偏好属于 Project。
- Run 代表“这一轮如何生产”。每次首次生产、全片重制、策略变更均创建新 Run，并有自己的输入快照与执行记录。
- VideoVersion 代表“这一轮产出的哪一个可审片版本”。Run 预留版本后执行，失败 Run 可保留失败版本记录；审片批准必须绑定该版本的 `contact_sheet_sha / video_sha`。
- Task retry 只适用于**输入 hash 不变、执行语义不变**的失败；换 Prompt、换模型策略、换角色版本、换证据、改脚本等输入变化，应创建新 Run 或显式 repair revision，不能伪装成普通重试。

## 2.4 Vibe 单线术语继续沿用

以仓库 2026-12-02 的业务/术语文档为准：

| 层次 | UI 文案 | 数据字段 / 代码语义 |
|---|---|---|
| 产品 | Vibe 知识视频 | 统一视频产品，不把数据看板、趋势、知识解释当独立产品线 |
| 证据来源 | 新闻 / 数据集 / 趋势 / 知识包 | 冻结快照 `kind`、`sourceType`；`article` 表示文稿证据形状 |
| 执行队列 | Vibe 执行队列 | `heron_production_lane.biz_type`；Run 的 `biz_type` 现阶段保留物理列名 |
| 表达方式 | 导演选择的视觉表达 | 创意导演 / VisualBible / Recipe，不进入 `ProductionBizType` |
| 制作单 | 制作问题、证据、必讲项、表达约束 | `productionBrief`，冻结在 context 中 |

**禁止回退：** 不为“3D 卡通、数据看板、夜曲、口播”等表达形式再创建并列 `ProductionBizType`。这会重新制造当前正在收敛的“业务线 / 证据来源 / 调度队列”混淆。

# 3. 数据库目标设计

## 3.1 现有表的保留、扩展与降级

| 表 | 目标动作 | 备注 |
|---|---|---|
| `heron_production_lane` | 保留 | 新 Vibe Run 进入 `vibe_video`；历史队列继续排空，完成后再移除 legacy queue bean |
| `heron_production_task` | 保留并扩展 | 作为 Run；增加 project/run 序号/上下文关联，不立即物理改名 |
| `heron_task_step` | 保留 | 旧阶段日志、兼容历史读取；新 DAG 不依赖它调度 |
| `heron_usage_record` | 保留并扩展 | 增加 `run_task_id`、`task_attempt_id`，旧数据允许为空 |
| `heron_production_context` | 保留并扩展 | 作为冻结输入的唯一规范来源；新 Project 直接关联，legacy `work_id` 兼容保留 |
| `heron_news_work` | 保留为 Adapter | 旧新闻候选到作品的映射；项目化后不再作为所有 Vibe 项目必经对象 |
| `heron_video_version` | 保留并扩展 | 加 `project_id / context_id`；`work_id` 可空以支持手工主题项目；旧工作流继续填充 |
| `heron_news_candidate / source` | 保留 | 仍是选题与证据来源，不提升成视频项目 |
| `heron_news_publish_attempt` | 保留 | 发布副作用账本独立于生成 Run；保持视频 SHA 绑定与不确定结果处置 |
| `heron_proto_project / version` | 已删除 | 原型工坊整线已作废（2026-11-25 迁移清库），不属于 Vibe 视频 Project |

## 3.2 建议新增的核心表

第一期只新增调度和可观察性所必需的表，不一次性铺开几十张表。

| 新表 | 核心用途 | 优先级 |
|---|---|---|
| `heron_video_project` | 统一视频项目根实体 | P0 |
| `heron_run_task` | Run 内真正可调度的执行节点 | P0 |
| `heron_task_dependency` | Task DAG 有向依赖边 | P0 |
| `heron_task_attempt` | 子任务每次执行尝试历史 | P0 |
| `heron_artifact` | 文件与结构化产物目录 | P1（可先 manifest 兼容） |
| `heron_run_event` | 状态事件持久化，支持 UI 断线重连 | P1 |
| `heron_media_asset` | 角色/场景/道具/风格等资产主档 | P2 |
| `heron_media_asset_version` | 资产不可变版本与生成参数 | P2 |
| `heron_run_asset` | Run 使用资产版本的关系与快照 | P2 |

## 3.3 核心字段建议

### A. `heron_video_project`

| 字段 | 类型建议 | 说明 |
|---|---|---|
| `id` | BIGINT | Snowflake 主键 |
| `owner_id` | BIGINT | 项目归属，沿用 `HeronAccessService` 对象级权限 |
| `title` | VARCHAR(200) | 项目标题 |
| `topic` | TEXT | 选题 / 核心问题 |
| `description` | TEXT NULL | 项目备注 |
| `origin_type` | VARCHAR(24) | `manual / candidate / research / scheduled` |
| `origin_ref_id` | BIGINT NULL | 候选或研究来源引用；无来源时为空 |
| `legacy_work_id` | BIGINT NULL | 迁移期关联旧 `heron_news_work`，唯一但允许为空 |
| `status` | VARCHAR(24) | `draft / ready / running / review_required / completed / archived` |
| `active_run_id` | BIGINT NULL | 当前活动 Run；数据库唯一性/业务锁防止并发生产 |
| `current_version_id` | BIGINT NULL | 当前展示版本 |
| `project_config` | JSON | 可编辑默认配置，不作为已运行 Run 的真实输入 |
| `revision` | BIGINT | CAS 乐观锁 |
| `create_time / update_time` | DATETIME(3) | UTC 毫秒 |

索引：`(owner_id, update_time)`、`(status, update_time)`、`UNIQUE(legacy_work_id)`（允许多行 NULL）。项目表不加入 `tenant_id`，当前产品明确是单租户自部署。

### B. 扩展 `heron_production_task`（逻辑 Run）

| 新字段 | 类型建议 | 说明 |
|---|---|---|
| `project_id` | BIGINT NULL（迁移期） | 新 Vibe Run 的规范 Project 引用 |
| `run_no` | INT NULL（迁移期） | Project 内的运行序号 |
| `run_kind` | VARCHAR(20) | `initial / rerun / repair / variation` |
| `parent_run_id` | BIGINT NULL | 从哪一轮派生，便于比较/追溯 |
| `context_id` | BIGINT NULL | 关联 `heron_production_context` |
| `graph_version` | VARCHAR(32) NULL | DAG schema / planner 版本 |
| `plan_hash` | CHAR(64) NULL | 本轮 DAG 计划摘要，便于重现 |

索引：`UNIQUE(project_id, run_no)`、`(project_id, create_time)`、`(status, biz_type, create_time)`。保留 `biz_type` 作为**执行队列**，保留 `biz_id` 兼容旧业务对象，不立即把数据库列改名为 `worker_queue`。

### C. `heron_run_task`

| 字段 | 类型建议 | 说明 |
|---|---|---|
| `id` | BIGINT | Snowflake 主键 |
| `run_id` / `project_id` | BIGINT | 所属 Run / Project |
| `parent_task_id` | BIGINT NULL | 可选父节点，仅表示逻辑分组，不替代依赖表 |
| `supersedes_task_id` | BIGINT NULL | 定点返工或新节点替换旧节点时关联 |
| `node_key` | VARCHAR(160) | Run 内稳定节点键，如 `storyboard.main`、`shot.s03.render` |
| `task_type` | VARCHAR(48) | 业务操作类型，不等于模型供应商 |
| `executor_type` | VARCHAR(20) | `LLM / AGENT / JAVA / PROCESS / REMOTE_API` |
| `executor_key` | VARCHAR(96) | 执行器注册名，如 `creative.director`、`render.hyperframes` |
| `role_code` | VARCHAR(48) NULL | AI 职能：导演、研究员、编剧、视觉导演、审片等 |
| `status` | VARCHAR(20) | `blocked / ready / queued / running / retry_wait / succeeded / failed / skipped / cancelled` |
| `input_snapshot` | JSON | 本节点不可变输入，或只保存上下文/产物引用 |
| `input_hash` / `output_hash` | CHAR(64) | 内容摘要，确认重试与缓存命中条件 |
| `output_snapshot` | JSON NULL | 结构化输出摘要；大文件只保存 Artifact 引用 |
| `attempt_count / max_attempts` | INT | 已尝试/上限 |
| `next_retry_at` | DATETIME(3) NULL | 延迟重试时刻 |
| `priority` | INT | 调度优先级 |
| `lease_token` / `lease_until` / `heartbeat_at` | VARCHAR(36) / DATETIME(3) | 子任务租约与 fencing |
| `worker_id` | VARCHAR(96) NULL | 执行 Worker 实例标识 |
| `started_at / finished_at` | DATETIME(3) | 生命周期 |
| `error_code / error_reason` | VARCHAR(64) / VARCHAR(2000) | 可解释错误 |

关键约束：`UNIQUE(run_id, node_key)`；索引 `(status, priority, next_retry_at)`、`(run_id, status)`、`(lease_until, status)`。不要将完整 MP4、图片、日志大文本直接塞入该表。

### D. `heron_task_dependency`

| 字段 | 类型建议 | 说明 |
|---|---|---|
| `id` | BIGINT | 主键 |
| `run_id` | BIGINT | 所属 Run |
| `task_id` | BIGINT | 下游节点 |
| `depends_on_task_id` | BIGINT | 上游节点 |
| `dependency_type` | VARCHAR(16) | `success / complete`；默认 success |
| `create_time` | DATETIME(3) | 建立时间 |

唯一键 `(task_id, depends_on_task_id)`；索引 `(run_id, task_id)`、`(run_id, depends_on_task_id)`。入图时由 Java 校验不能自依赖、不能成环；依赖写入后冻结，不允许运行中随意修改已有边。

### E. `heron_task_attempt`

每次真实执行都插入一行，不能把失败历史覆盖在 Task 主表上。

核心字段：`id`、`run_id`、`task_id`、`attempt_no`、`lease_token`、`executor_type`、`executor_key`、`provider`、`model`、`model_profile_snapshot`、`prompt_version`、`input_hash`、`output_hash`、`status`、`started_at`、`finished_at`、`elapsed_ms`、`error_code`、`error_reason`、`trace_id`。

唯一键 `(task_id, attempt_no)`；索引 `(run_id, started_at)`、`(task_id, status)`。`heron_usage_record` 增加 nullable `run_task_id` 与 `task_attempt_id`，让 Token、价格和耗时能下钻到具体任务执行。

### F. `heron_artifact`（P1）

核心字段：`artifact_id`（UUID CHAR(36)，兼容当前 `ProductionArtifactVo.artifactId`）、`project_id`、`run_id`、`run_task_id`、`version_id`、`artifact_type`、`file_name`、`media_type`、`storage_key`、`bytes`、`sha256`、`status`、`metadata` JSON、`create_time`。

文件本体继续放本地受控目录或 S3/OSS，不放 MySQL。该表保存目录、权限归属、版本关系和 hash。`heron_video_version.artifact_manifest` 保留为版本级清单缓存/历史兼容；新系统以 `heron_artifact` 作为查询入口，必要时双写并核对 SHA。

### G. 资产表（P2）

`heron_media_asset` 是资产主档：`id / asset_type / code / name / description / status / current_version_id / cover_artifact_id / tags / create_time / update_time`。

`asset_type` 第一批固定枚举：`CHARACTER / SCENE / PROP / STYLE / BGM / VOICE`。不要把动态表达风格写成 `ProductionBizType`。

`heron_media_asset_version` 保存：`id / asset_id / version_no / prompt / generation_config / manifest_json / preview_artifact_id / license / source / compatibility / content_hash / status / create_time`。版本不可变。

`heron_run_asset` 保存：`id / run_id / asset_id / asset_version_id / usage_role / shot_ref / selection_mode / override_snapshot / create_time`。`selection_mode` 为 `AUTO / PREFERRED / PINNED`；PINNED 是硬约束，PREFERRED 是偏好，AUTO 由导演决定。资产被更新后，旧 Run 的引用不改变。

## 3.4 兼容策略：新闻作品迁移到统一 Project

1. 新建 Project 表，不删除 `heron_news_work`。
2. 对每条现有 `heron_news_work` 回填一条 `heron_video_project`，写入 `legacy_work_id`；标题、owner、revision、候选来源与当前版本做映射。
3. 现有 `heron_production_task.biz_id` 与 `heron_video_version.work_id` 保持原值，保证旧页面/接口还能读。
4. 新任务写 `project_id`；旧新闻作品入口通过 `legacy_work_id` 找 Project。
5. `heron_video_version` 新增 nullable `project_id`；对新 Project 直接关联。`work_id` 暂时保留，评估完成后对新 Vibe 项目允许为空；旧行不改。
6. `heron_production_context` 新增 nullable `project_id`，继续保留 `work_id`、`version_id`、`task_id` 以兼容历史行；新 Project 的 Context 不再强制创建虚假的 NewsWork。
7. 等所有查询、审片、发布和清理入口都按 `project_id` 处理后，才考虑移除旧业务入口；不在第一轮做物理删表。

## 3.5 时间、ID、索引和软删除规范

- 数字主键沿用 Snowflake BIGINT；UUID 仅用于当前 Artifact UUID 或跨系统外部标识。
- 时间统一 UTC `DATETIME(3)`；API 使用带时区 ISO-8601。
- hash 字段 `CHAR(64) CHARACTER SET ascii COLLATE ascii_bin`。
- 所有新表沿用现有 `create_dept / create_by / create_time / update_by / update_time` 审计列模式；不擅自添加 `tenant_id` 或 `del_flag`。
- 不为每条业务边强加跨域外键；优先通过服务事务、唯一索引和对象级权限保证一致性，符合当前模块习惯。
- 关键唯一键、状态检查、幂等键必须落在数据库，不只依赖“先查再写”。

# 4. 动态任务 DAG 与执行机制

## 4.1 一个 Vibe Run 的典型任务图

以下是任务类型示例，不是固定模板。导演/制片根据选题与表达计划动态增删节点；某些节点可以并行，某些节点可以跳过。

```text
Create Run / Freeze Context
        │
        ▼
Editorial & Production Brief
        │
        ├──────── Evidence Research ────────┐
        │                                   │
        ▼                                   ▼
Creative Direction                  Evidence Validation
        │                                   │
        └────────────────┬──────────────────┘
                         ▼
                  Visual Bible / Style
                         │
                         ▼
                    Storyboard
                         │
              ┌──────────┴──────────┐
              ▼                     ▼
        Asset Selection        Opening Scene Build
              │                     │
              └──────────┬──────────┘
                         ▼
               Opening Sample Render
                         │
                  Opening Review Gate
                    │           │
                  PASS        REPAIR
                    │           └──> New repair node(s), bounded
                    ▼
          Parallel Shot / Scene Production
                    │
                    ▼
          Timeline Compile + Audio Mix
                    │
                    ▼
                Final Render
                    │
                    ▼
             Full Video Quality Review
                    │
                    ▼
            Artifact Finalization / Version
                    │
                    ▼
          Human Review / Publish Policy Gate
```

生产规格里已有的“证据准备 → 制作单 → 约 12 秒开头试片 → 开头审查通过后才继续全片”应保留为高价值门禁。默认无旁白、字幕与 9:16 规格按当前业务决策冻结；旁白、角色、场景、道具都由创作意图决定是否启用，不要每条视频强制生成所有资产。

## 4.2 Task 粒度规则

建议：**一个能够独立获得输入、产出可检查结果、独立失败并安全重试的业务操作，就是一个 RunTask。**

适合作为 Task：总编辑决策、证据研究、制作单整理、视觉方向规划、分镜规划、角色资产生成、单镜头生成、镜头渲染、开头审片、最终合成、整片质检。

不适合作为独立 Task：Agent 内部每一次 thought、同一 Agent turn 的多个低层工具消息、一个模型响应拆出来的每个 Token、单条普通日志。这些记录为 Attempt 的 trace / usage / tool log。否则 DAG 变成大量微任务，调度与 UI 都会失去意义。

## 4.3 Java 调度器职责

建议新增 `RunOrchestrator`（或 `ProductionTaskOrchestrator`），复用现有 `ProductionRunner` 的 Worker 生命周期概念，但把领取对象从“整条 Run”改为“可执行 child Task”。

- **Plan Service**：接收导演输出的任务计划，校验节点类型白名单、输入输出 Schema、依赖完整性、无环和预算。
- **Task Repository / Scheduler**：将 DAG 持久化；只调度依赖满足且状态 ready 的节点。
- **Task Claim**：在短事务里用 MySQL 行锁（必要时 `FOR UPDATE SKIP LOCKED`）领取任务，递增 attempt，签发 lease token。
- **Executor Registry**：按 `executor_key` 找 Java / AgentScope / LLM / Process / Remote API 执行器；不让模型直接决定任意类名或 Shell 命令。
- **Task Result Commit**：先定稿产物、写 Attempt 和 Task 结果，再原子推进下游节点状态；所有写回应检查 lease token。
- **Recovery Manager**：扫描租约过期、Worker 消失、待重试和取消中的任务；必须先确认旧进程结束，再判定是否重排。
- **Run Aggregator**：从 DAG 状态计算 Run 状态、阶段摘要、耗时和可展示进度；百分比仅作展示，不是调度事实。

第一版可以让 Orchestrator 和 Worker 仍在 `ruoyi-admin` 同一 Spring Boot 应用里运行，MySQL 作为持久化队列，Redis 继续服务现有缓存/通知。之后需要扩容时，再把 Worker 独立进程化，仍共享同一套数据库契约。

## 4.4 AgentScope 与 Java 的分工

| 部件 | 负责什么 | 不负责什么 |
|---|---|---|
| Java Project/Run 服务 | 项目生命周期、事务、幂等、版本、权限 | 不写创意内容 |
| Java Orchestrator | DAG 校验、调度、依赖、lease、重试、恢复、产物提交 | 不做导演判断 |
| AgentScope / LLM | 创意判断、研究、脚本、视觉规划、镜头创作、审稿 | 不直接改 Task 状态、不拥有 DB lease |
| Java Executor Adapter | 将模型/Agent 的输入输出转成严格结构化结果，写 usage/trace | 不替模型临时扩展未注册工具 |
| Process Executor | HyperFrames / FFmpeg / FFprobe 等进程执行、PID/进程组监护 | 不自行决定业务下游 |
| Artifact Service | 原子定稿、SHA、OSS/磁盘访问、保留与清理 | 不存储生产业务状态 |

结论：**AgentScope 是智能执行器，不是可靠任务数据库与调度系统。** 保留当前 Java + AgentScope + MySQL 的技术路线即可。

## 4.5 状态机

**Project 状态**（面向用户）：`draft / ready / running / review_required / completed / archived`。项目状态由当前 Run 和审核/发布事实聚合，不能只拿某个 Task 状态直接覆盖。

**Run 状态**：`queued / running / waiting_review / succeeded / failed / cancelling / cancelled / blocked`。可以在 API 层兼容当前 `ProductionStatus` 的六种状态，新增状态前先核实所有历史统计和 UI 枚举。

**Task 状态**：`blocked / ready / queued / running / retry_wait / succeeded / failed / skipped / cancelling / cancelled`。

**Attempt 状态**：`claimed / running / succeeded / failed / timed_out / interrupted / unknown`。

审核状态（`pending / approved / rejected`）与发布尝试状态（当前 publish attempt 状态）继续独立建模。生成完成不等于人工批准，更不等于已发布。

## 4.6 重试与恢复规则

| 失败类型 | 处理 | 是否自动重试 |
|---|---|---|
| 短暂网络错误、模型 429/5xx、可确认未执行的请求超时 | 同一 Task、新增 Attempt，指数退避并加随机抖动 | 是，受 maxAttempts 与总预算限制 |
| Java 参数校验、Schema 错误、证据缺失 | 标记明确失败，提供修复指引 | 否 |
| Agent 输出不满足结构契约 | 允许有限修复轮，修复次数计入 Attempt 与预算 | 有上限 |
| FFmpeg 失败且可确认进程已停止、输入文件仍完整 | 同一输入 hash 重试渲染 | 是，受上限限制 |
| 外部模型请求已发出但结果未知、外部副作用结果不确定 | 记录 `unknown`；先对账或人工处置 | **禁止盲重试** |
| 更换素材、Prompt、模型策略、脚本/分镜输入 | 新 Run 或明确 repair revision，并冻结新输入 | 不是普通 retry |

取消仍沿用现有安全语义：只写 `cancelling` 不等于已取消；必须确认子进程组停止后才能写 `cancelled`。Worker 心跳丢失时使用 lease fencing，旧 Worker 不得提交结果。

## 4.7 进度与事件

进度由 Task DAG 聚合：已完成权重 / 总权重。不同任务耗时差异极大，简单“10 个步骤完成 5 个 = 50%”不准确。建议 API 同时输出：`completedTaskCount / totalTaskCount / activeTaskCount / blockedTaskCount / failedTaskCount / currentStage / estimatedProgress`。估算百分比是 UI 信息，不作为自动化条件。

状态变化写 `heron_run_event`（或第一期写入现有推送事件表，若已有可复用结构）：事件最小包含 `run_id / task_id / event_type / payload / occurred_at / seq`。前端首屏先 GET 详情快照，再 SSE/WebSocket 订阅增量；重连用 `seq` 补事件。现有 `ProductionNotificationService` 终态消息可扩展，不必每次进度变化都发消息。

# 5. API 合同建议

命名按 Project / Run / Task / Artifact，而不是继续所有接口都叫 production task。保持当前 `/heron` 前缀、Sa-Token 对象级权限和统一 request/download 处理。

| API | 作用 |
|---|---|
| `GET /heron/projects` | 项目列表和筛选 |
| `POST /heron/projects` | 新建项目（手工选题或从候选/研究创建） |
| `GET /heron/projects/{projectId}` | 项目详情与当前状态 |
| `PATCH /heron/projects/{projectId}` | 更新未运行项目配置，CAS revision |
| `POST /heron/projects/{projectId}/runs` | 创建 Run，传 requestKey 与生产配置快照 |
| `GET /heron/projects/{projectId}/runs` | 项目历史 Run |
| `GET /heron/runs/{runId}` | Run 概要、版本、统计 |
| `GET /heron/runs/{runId}/graph` | DAG 节点和依赖边 |
| `GET /heron/runs/{runId}/tasks` | Task 列表/分页 |
| `GET /heron/tasks/{taskId}` | Task 输入摘要、输出摘要与 Attempt 列表 |
| `POST /heron/tasks/{taskId}/retry` | 同一 inputHash 的可重试 Task 重新排队 |
| `POST /heron/runs/{runId}/cancel` | 取消 Run，并级联处理子任务 |
| `POST /heron/projects/{projectId}/runs/{runId}/rerun` | 创建新 Run，不覆盖旧 Run |
| `GET /heron/projects/{projectId}/artifacts` | 项目产物列表 |
| `GET /heron/artifacts/{artifactId}/download` | 受权限保护的预览/下载 |
| `GET /heron/assets` / `GET /heron/assets/{id}` | 资产目录与详情 |
| `GET /heron/runs/{runId}/events` | SSE 事件流（或复用现有 push 能力） |

API 要点：

- 项目、Run、Task、Artifact 查询都必须执行 owner/object scope 检查，不能仅凭雪花 ID 可枚举访问。
- `retry` 接口要校验失败码白名单、最大尝试次数、inputHash、上游产物状态、是否存在外部结果未知和 Run 是否已结束。
- `rerun` 必须返回新 `runId + versionId`；不覆盖旧版本。
- 下载接口沿用当前受保护 ArtifactService，不向浏览器返回服务器磁盘绝对路径或可猜测的 MinIO 内部路径。
- 当前 `ProductionController` 的 `/list /capabilities /{taskId} /cancel /evidence` 暂时保留作为兼容 API，前端新页面逐步迁到新合同。

# 6. 前端业务重构设计

## 6.1 信息架构 / 菜单

建议把 Vibe 视频业务统一成以下主导航：

| 一级菜单 | 页面                                   | 来源 / 复用 |
|---|----------------------------------------|---|
| 视频项目 | 项目库、创建项目、项目 Studio          | 新增 Project 页面；复用 `news/work/studio.vue` 与 `CreativeVersionPanel.vue` |
| 选题与证据 | 选题雷达、证据来源、研究记录           | 保留 `news/topic`、`news/source`、`research`、数据集等页面 |
| 生产监控 | Run 列表、Task DAG、失败队列、模型用量 | 重构 `production/index.vue`，将它从“生产任务”变成“执行监控” |
| 视觉资产 | 角色、场景、道具、视觉风格、音频资产   | 新增 Asset Library；现有模板/数据集菜单保留为专用资料库 |
| 审片与交付 | 审片队列、版本审核、最终成片           | 复用 `review`、Studio 版本面板、Artifact 下载 |
| 发布与表现 | 发布记录、发布尝试、效果分析           | 保留 `publish`、`analytics`；不把发布状态塞入 Run 状态 |
| 决策记录 | 自动选题与总编辑决策日志               | 保留 `editorial`，作为诊断/运营页面，不再是核心制片入口 |
| 原型工坊 | 已删除（2026-11-25）                   |

## 6.2 页面一：视频项目库

目标：用户进入 Heron 首先看到“我正在做哪些视频、哪些已经完成、哪些失败待处理”，而不是先看到底层 worker queue。

**桌面端布局：**

```text
┌─────────────────────────────────────────────────────────────────────┐
│ 视频项目                                      [新建视频项目]          │
│ 搜索标题...  状态▼  证据来源▼  时间范围▼              [自动生产开关] │
├─────────────────────────────────────────────────────────────────────┤
│ [全部 28] [生产中 3] [待审片 2] [失败 1] [已完成 22]                 │
├─────────────────────────────────────────────────────────────────────┤
│ 封面   项目标题 / 选题       来源标签      当前 Run      操作         │
│ [图]   AI 编程改变软件开发   新闻/研究     渲染中 68%    [进入工作室] │
│ [图]   全球算力增长趋势      数据集        待审片        [进入工作室] │
│ [图]   为什么人会拖延        知识包        已完成        [播放/下载]  │
└─────────────────────────────────────────────────────────────────────┘
```

项目列表默认按更新时间排序；卡片封面取当前版本 contact sheet/cover；“失败”显示失败阶段与原因摘要；“生产中”显示当前 Run 进度和最近活动 Task。过滤维度使用“证据来源”，而不是旧业务线名。

## 6.3 页面二：创建视频项目 / 制作配置

采用 3–4 步向导，不把所有配置塞到一个长表单。

| 步骤 | 用户可控项 | 默认行为 |
|---|---|---|
| 1. 选题与证据 | 手工主题、从候选/研究导入；核心问题；必须讲清楚的事实 | 自动整理证据，证据未 ready 时不进入导演阶段 |
| 2. 创意与 AI 职能 | 总编辑/研究/编剧/视觉导演/审片角色策略；质量/速度偏好；模型档案（可隐藏高级项） | `AUTO`，交给制片与导演按题材分配 |
| 3. 画面资产 | 画面角色、场景、道具、视觉风格、BGM、配音；每个资产支持自动/偏好/锁定 | 默认全自动；只有用户指定时才形成偏好或硬约束 |
| 4. 输出规格 | 9:16、目标时长、无旁白/有旁白、字幕、目标平台 | 默认 9:16、无旁白；旁白需明确选择或导演说明理由 |

**资产选择交互必须区分三种语义：**

- 自动（AUTO）：导演自主判断，可不使用该资产类型。
- 偏好（PREFERRED）：优先考虑，但可因内容不适配而更换，并需记录理由。
- 锁定（PINNED）：用户明确指定，属于约束，不得静默替换；无法使用时任务应 BLOCKED 并说明原因。

AI 职能角色与画面人物角色要分开。前者是“谁负责研究/编剧/视觉导演”；后者是画面里的角色资产。

## 6.4 页面三：项目 Studio（核心页面）

建议采用三栏或上中下组合，不要单纯把所有模块堆成纵向长表。

```text
┌─────────────────────────────────────────────────────────────────────┐
│ ← 项目库  AI 编程改变软件开发   Run #03 · 生产中     [取消] [新一轮] │
│ 新闻证据 · 9:16 · 无旁白 · 预计 60 秒          当前阶段：镜头制作   │
├───────────────────────────────────────────┬─────────────────────────┤
│                                           │ 项目概览                │
│              视频 / 试片播放器             │ 主题、制作单、证据摘要  │
│                                           │ 视觉 Bible / 风格       │
│ [成片] [开头试片] [Contact Sheet] [下载]   │ 角色 / 场景 / 道具      │
├───────────────────────────────────────────┴─────────────────────────┤
│ [生产流程] [版本历史] [创意档案] [资产使用] [产物文件] [审片与发布] │
├─────────────────────────────────────────────────────────────────────┤
│ 任务 DAG / 时间线                                                    │
│ 研究 ✓ → 制作单 ✓ → 视觉规划 ✓ → 分镜 ✓ → 试片审查 ✓ → 镜头制作…   │
│                                                         镜头 s04 运行 │
│ 选中节点后右侧显示输入、输出、模型、Attempt、日志、重试入口         │
└─────────────────────────────────────────────────────────────────────┘
```

项目 Studio 的子页签建议：

1. **生产流程**：DAG/任务时间线；可筛选所有、运行中、失败、已跳过；失败节点能直接打开详情和重试。
2. **版本历史**：Run #1/#2/#3、版本号、输入摘要、成片 SHA、审核状态、用量与耗时；支持比较。
3. **创意档案**：复用当前 `CreativeVersionPanel` 的创作概要、Storyboard、VisualBible、Recipe、审片与返工记录。
4. **资产使用**：显示本次实际角色/场景/道具/风格/BGM/Voice 的具体版本，以及 AUTO/PREFERRED/PINNED 来源。
5. **产物文件**：MP4、封面、开头试片、contact sheet、脚本、字幕、Storyboard JSON、QA 报告；每项显示文件大小、SHA、预览/下载状态。
6. **审片与发布**：现有人工审核和发布回执；审批绑定视频与 contact sheet SHA，不因重渲后文件变化而自动沿用旧批准。

## 6.5 页面四：Task 详情抽屉

```text
┌──────────────────────────────────────────────────────────┐
│ 镜头 s04 · Scene Render                  [重试] [查看产物] │
├──────────────────────────────────────────────────────────┤
│ 状态：失败   尝试：2/3   执行器：HyperFrames              │
│ 开始：14:20:11   结束：14:23:09   耗时：178s               │
├──────────────────────────────────────────────────────────┤
│ 输入摘要                                                   │
│ storyboard hash / asset version refs / scene spec          │
├──────────────────────────────────────────────────────────┤
│ 执行与模型                                                   │
│ executor / provider / model / prompt version / token / cost│
├──────────────────────────────────────────────────────────┤
│ Attempt 历史                                                │
│ #1 FAILED 资源加载失败                                       │
│ #2 FAILED 进程超时                                            │
├──────────────────────────────────────────────────────────┤
│ 错误定位 / 日志 / 进程身份 / 产物证据                         │
└──────────────────────────────────────────────────────────┘
```

重试按钮只在后端返回 `retryable=true` 且输入 hash 不变时出现；如果需要更换输入，应引导用户“创建新 Run / 修复版本”，不能在一个按钮里默默改 Prompt 后重跑。

## 6.6 页面五：视觉资产库

一级分类：角色、场景、道具、视觉风格、BGM、配音。卡片显示缩略图/音频预览、名称、标签、版本、可用状态、授权范围。详情页显示 Prompt、生成参数、关联素材、许可/来源、兼容画幅、动作/姿势/镜头适用范围、历史版本。

资产生成应作为独立 Project 或后台 Asset Task 执行；生成结果经过基础质量校验后才发布为可选资产。Run 只能引用具体 asset version，不直接引用资产的 `current_version_id` 动态值。

## 6.7 结果页与下载

完成后项目页自动显示最终 MP4 播放器、封面、分辨率、时长、文件大小、SHA、创建时间。主按钮提供“播放 / 下载 MP4”；其他产物收在“产物文件”页签。下载仍走后端鉴权接口，不能把磁盘绝对路径或永久公开 URL 暴露给前端。

## 6.8 前端工程组织

保持 Vue 3 + TypeScript + Element Plus + Pinia + Vue Router，不迁 React，不改 RuoYi 登录、动态菜单、路由守卫、按钮权限、请求加密、文件下载和系统布局。

建议新业务模块：

```text
src/api/heron/
  project/       index.ts, types.ts
  run/           index.ts, types.ts
  task/          index.ts, types.ts
  artifact/      index.ts, types.ts
  asset/         index.ts, types.ts
  production/    兼容旧接口，逐步收敛

src/views/heron/
  project/
    index.vue                 # 项目库
    create.vue                # 制作向导
    studio.vue                # 项目工作室容器
    components/
      ProjectOverview.vue
      RunTimeline.vue
      RunGraph.vue
      TaskDetailDrawer.vue
      VersionHistory.vue
      ArtifactGallery.vue
      AssetUsagePanel.vue
  production/
    index.vue                 # 跨项目执行监控
  asset/library/
    index.vue                 # 角色/场景/道具/风格/音频
```

复用现有 hooks、request、download、`v-hasPermi`、统一表格壳和消息推送。项目级与 Task 级 Pinia store 只缓存选中的详情和事件流，不在前端维护“真实任务状态”；服务端数据库始终是状态真相。

# 7. 后端代码结构重构

不改 `ruoyi-common`、`ruoyi-api` 等基座层；所有新能力放 `ruoyi-modules/ruoyi-heron`。

```text
org.dromara.heron
├── controller/
│   ├── VideoProjectController
│   ├── ProductionRunController
│   ├── ProductionTaskController
│   ├── ArtifactController
│   └── MediaAssetController
├── domain/
│   ├── HeronVideoProject
│   ├── HeronRunTask
│   ├── HeronTaskDependency
│   ├── HeronTaskAttempt
│   ├── HeronArtifact
│   └── HeronMediaAsset / HeronMediaAssetVersion / HeronRunAsset
├── mapper/
├── service/
│   ├── IVideoProjectService
│   ├── IRunService
│   ├── IRunTaskService
│   ├── ITaskOrchestrator
│   ├── ITaskExecutor
│   └── IArtifactCatalogService
└── service/impl/
    ├── project/                 # Project CRUD、权限、legacy adapter
    ├── run/                    # Run 准入、快照、版本、聚合状态
    ├── orchestration/          # DAG planner、scheduler、claim、lease、recovery
    ├── executor/
    │   ├── llm/
    │   ├── agentscope/
    │   ├── process/
    │   └── java/
    ├── artifact/                # Catalog + 复用现有 ProductionArtifactService
    └── asset/                   # 资产版本与 RunAsset
```

现有 `NewsProductionDomain` / `NewsWorkServiceImpl` 不需要第一阶段整体删除。第一阶段把它们视为 Legacy News Adapter：负责从候选、NewsWork、selection 生成标准 ProductionBrief/EvidenceSnapshot，再调用 Project/Run Service。统一 Vibe engine 只认冻结的 Brief + Context，不继续把来源子线名扩散到 orchestrator 中。

# 8. 迁移实施计划

## Phase 0：契约与 Schema 对账（先做，零业务行为变化）

- 固定 dev 代码审查基线与当前生产库 schema baseline。
- 对照线上 Flyway 历史、`SHOW CREATE TABLE`、实体 `@TableId` 和 Mapper SQL。
- 明确 Project、Run、Task、Attempt、Artifact 的 DTO/状态枚举、输入输出 schema。
- 给现有核心表唯一键、租约、cancel、hash、审片双指纹写回归测试。
- 不删除旧表、不改已应用 migration、不改旧冻结 JSON 键。

## Phase 1：Project + Run（先建立用户可见的项目实体）

- 新建 `heron_video_project`。
- 为现有 `heron_news_work` 回填 Project，并建立 `legacy_work_id` 适配。
- `heron_production_task` 增加 `project_id / run_no / run_kind / parent_run_id / context_id`。
- `heron_video_version`、`heron_production_context` 增加 Project 关联；新 Vibe 手工主题不再伪造 NewsCandidate/NewsWork。
- 新建 Project list/detail/create API。
- 前端先上线 Project 列表与 Project Studio 容器；老工作室可通过 legacyWorkId 跳转到新项目页。

## Phase 2：子任务 DAG（核心生产内核）

- 建立 `heron_run_task / heron_task_dependency / heron_task_attempt`。
- 将当前统一创意生产流程拆出第一批 Task：制作单、导演决策、证据核验、VisualBible、Storyboard、Opening Render、Opening Review、Scene Render、Final Render、Final Review、Finalize。
- 先迁移“开头试片 + 开头审查 + 全片镜头生产 + 最终渲染”的主链，不要求第一天把所有工具步骤都拆出来。
- 新建 Task Dispatcher；旧 `ProductionRunner` 继续轮询 legacy queues 直到历史任务清空，同时新 `vibe_video` Run 走 DAG worker。
- 保持相同的 lease fencing、外部进程身份监护、unknown 用量语义和预算闸。

## Phase 3：可观察性与单节点重试

- 新建 Run/Task 详情 API 与事件流。
- 增加 Task retry endpoint，按错误码、输入 hash、attempt count、上游状态校验。
- 重构生产监控页为跨项目 Run/Task 面板。
- 项目 Studio 显示 DAG、Attempt、模型、Token/成本、产物与失败原因。
- 加服务重启、双 Worker 竞争领取、租约过期、取消确认、外部未知结果等集成测试。

## Phase 4：Artifact Catalog 与资产库

- 新建 `heron_artifact`，从现有 Artifact Manifest 渐进回填。
- 建立 Character/Scene/Prop/Style/Audio asset 与 asset version。
- Run 启动时冻结 `run_asset`，生成任务只消费冻结的 asset version。
- 前端提供自动/偏好/锁定三种资产配置和版本管理。

## Phase 5：统一工作室与旧入口排空

- 将 NewsWork Studio、Production drawer、Review 页面合并成 Project Studio 的不同 Tab/全局队列。
- `editorial` 页面定位为运营/诊断记录；候选池仍作为项目入口。
- 所有历史新闻作品可以从 Project 打开；发布记录、表现分析仍关联 VideoVersion。
- 旧业务队列在 queued/running 完全清空并验证无定时任务写入后，再删旧 pipeline bean 和菜单入口；不是直接删历史枚举和列。

# 9. 验收标准

## 9.1 数据与状态

- 一条 Project 可以有多个 Run；每次 Run 与 Version 的关联唯一且可回溯。
- 项目改标题或偏好不改变已经运行 Run 的冻结输入。
- 所有 Task 都有稳定 nodeKey、inputHash、Attempt 历史和可追溯产物。
- DAG 不允许环；所有 success dependency 满足后才可解锁下游。
- 任一 Task 的 retry 只在后端证明输入未变、错误可重试、租约安全时允许。
- 服务重启后，queued/retry_wait/expired lease 可恢复；running 进程先确认停止再处置。
- 外部调用状态未知时不自动重复收费或重复发布。
- VideoVersion 审核和发布状态不与 Run status 混用；审批指纹绑定成片与 contact sheet。

## 9.2 前端

- 用户从“视频项目”进入，能看到项目当前状态、历史 Run、最终成片。
- 失败节点支持查看错误、输入、输出、模型/执行器、Attempt 和重试资格。
- 点击任务图节点能关联到中间产物；下载 MP4 受登录和对象权限保护。
- 手工选题、候选导入、研究导入都能创建 Project；新项目不要求先有 NewsWork。
- 角色、场景、道具默认自动；锁定资产不可被 Agent 静默替换。
- 老 NewsWork、VideoVersion、PublishAttempt、ProtoProject 数据无丢失，旧菜单迁移期间仍可访问。

## 9.3 工程验证

- 后端：单元测试、MySQL 集成测试、并发 claim/lease/recovery/unique constraint 测试。
- 前端：`pnpm exec vue-tsc --noEmit`、`pnpm lint`、`pnpm build`。
- 渲染：保留现有 render tests；对每个 Executor 校验产物 schema 与 SHA；同一冻结输入能够复现关键产物。
- 迁移：隔离库从实际 baseline 升级到新版本；老数据回填前后行数、版本、SHA、权限和下载逐项对账。

# 10. 需要明确的架构决策

| 决策 | 结论 | 原因 |
|---|---|---|
| 现在是否做 Project/Run/Task 模型 | **做** | 不然 UI 只能继续围绕单条生产 task 解释全部业务，后续资产/多轮生产很难接入 |
| 是否推倒 `heron_production_task` | **不推倒** | 已有幂等、lease、heartbeat、attempt、cancel、recovery，是可靠底座 |
| 是否把 `heron_task_step` 直接改为 Task | **不可以** | 当前是 stage ledger，缺独立调度与重试语义 |
| 是否建立新的 Project 根表 | **建立** | `heron_news_work` 候选绑定，不是通用 Vibe 项目 |
| 是否新增 child DAG Task 表 | **新增** | 需要独立并行、重试、输入输出、attempt、依赖 |
| 是否现在做角色/场景/道具资产表 | **先定义，P2 实施** | 先让 Run/Task/Artifact 能可靠引用资产；资产要做版本化不能只存选中名称 |
| 是否立即做完整前端 | **做轻量版，然后逐步重构** | Project 列表、Studio、Task 详情是自动生产最需要的控制能力 |
| 是否引入 Temporal/消息队列 | **当前不引入** | 单租户、自部署，MySQL 持久化任务 + 当前 Redis/Push 足够；减少运维组件 |
| AgentScope 是否负责调度 | **不负责** | AgentScope 负责智能执行；Java 负责事务、租约、重试和持久化 |
| 是否将发布并入 Run | **不并入** | 发布有外部副作用、回执未知、视频 SHA 与审批指纹，必须独立账本 |

# 附录 A：新旧对象映射

| 旧概念 | 新概念 | 迁移策略 |
|---|---|---|
| `heron_news_work` | Legacy Work Adapter / Project 来源对象 | 保留并通过 `legacy_work_id` 关联 Project |
| `heron_production_task` | Run | 物理表不改名，增加 Project 关系 |
| `heron_task_step` | Run Stage Event / Legacy Stage Ledger | 只保留历史与旧 Pipeline 轨迹 |
| `heron_usage_record` | External Call Usage | 增加 Task / Attempt 关联，旧记录保持 null |
| `heron_production_context` | Frozen Run Context | 作为输入规范来源继续复用 |
| `heron_video_version` | Deliverable Version | 关联 Project + Run，审核状态独立 |
| Artifact Manifest / `ProductionArtifactService` | Artifact Catalog + Storage Adapter | 先双读双写，再渐进回填目录表 |
| `ProductionBizType` | Evidence Source（提交语义）+ Worker Queue（Run 落库语义，legacy 字段） | 按 2026-12-02 术语文档继续收敛，禁止扩散新语义 |

# 附录 B：需要改动的主要源码位置

**后端：**

- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/domain/`：新增 Project/RunTask/Dependency/Attempt/Artifact/Asset 实体。
- `.../service/impl/shared/production/ProductionServiceImpl.java`：保留现有 submit 幂等与事务，扩展 Project Run 入口。
- `.../service/impl/shared/production/ProductionExecutionServiceImpl.java`：Run 级 claim 逐步迁移为 Task 级 claim；保留旧接口兼容。
- `.../service/impl/shared/production/ProductionRunner.java`：保留旧队列排空，新增 Task dispatcher。
- `.../service/impl/shared/production/ProductionRecoveryService.java`：增加子任务租约恢复和取消级联。
- `.../service/impl/shared/support/ProductionArtifactService.java`：保持文件安全、原子定稿与 OSS；外层新增 Artifact catalog。
- `NewsWorkServiceImpl / NewsProductionDomain`：作为旧新闻作品与候选证据 Adapter，不直接承载新项目生命周期。
- `ruoyi-admin/src/main/resources/db/migration/`：新增 timestamp Flyway migrations；不得更改已应用版本。

**前端：**

- `src/views/heron/news/work/studio.vue`：拆分并迁入 Project Studio 子组件。
- `src/views/heron/news/work/CreativeVersionPanel.vue`：保留，改为项目创意档案面板。
- `src/views/heron/production/index.vue`：从旧 Run 任务列表改成跨项目执行监控。
- `src/api/heron/production/types.ts`：保持兼容，新增 Project/Run/Task/Attempt/Artifact 类型和 API 模块。
- `src/views/heron/editorial/index.vue`：定位为决策日志；从项目库可跳转关联记录。
- `src/views/heron/project/*` 与 `src/views/heron/asset/library/*`：新增项目与创意资产页面。

# 附录 C：审查参考文件

以下是本次读取并用于判断的仓库文件路径（使用 `dev` 分支内容）：

**后端：**

- `README.md`、`CODE_WIKI.md`
- `docs/plans/2026-10-29-heron-business-spec.md`
- `docs/plans/2026-12-02-vibe-single-line-business-design.md`
- `docs/plans/2026-12-02-vibe-terminology-and-model-alignment.md`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/enums/ProductionBizType.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/enums/ProductionStatus.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/domain/HeronProductionTask.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/domain/HeronTaskStep.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/domain/HeronProductionContext.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/domain/HeronNewsWork.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/domain/HeronVideoVersion.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/domain/HeronUsageRecord.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/service/impl/shared/production/ProductionServiceImpl.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/service/impl/shared/production/ProductionExecutionServiceImpl.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/service/impl/shared/production/ProductionRunner.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/service/impl/shared/production/ProductionRecoveryService.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/service/impl/shared/production/NewsProductionDomain.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/service/impl/shared/production/NewsWorkServiceImpl.java`
- `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/service/impl/shared/support/ProductionArtifactService.java`
- `ruoyi-admin/src/main/resources/db/migration/V46__candidate_research_id.sql` 至 `V49__news_quality_and_content_profile.sql`
- `script/sql/heron/028-production-context.sql`、`043-candidate-source.sql`

**前端：**

- `README.md`
- `src/views/heron/news/work/studio.vue`
- `src/views/heron/news/work/CreativeVersionPanel.vue`
- `src/views/heron/production/index.vue`
- `src/views/heron/editorial/index.vue`
- `src/api/heron/production/types.ts`
- `src/api/heron/newsWork/types.ts`

---

**最终建议：** 下一轮工程实现从 Phase 0 + Phase 1 开始：先对账真实 Flyway schema，再落 Project 根表与 Run 关联；同时把前端“视频项目库 + Studio 容器”立起来。Task DAG 作为 Phase 2 的生产内核，不要等所有前端页面做完才开始，也不要在没有 Project/Run 关系前先堆角色/道具选择器。

# 附录 D：核心表 DDL 草案

以下 SQL 用于表达字段、唯一键与索引意图，**不是可直接执行的生产迁移文件**。在 Phase 0 完成后，应根据真实 Flyway schema、BaseEntity 审计列、主键列命名和当前数据库默认字符集做最终调整。新表统一使用 Snowflake BIGINT 主键；若团队最终确认现有实体/表约定使用 `*_id` 主键列，需在实体与 DDL 中同步统一，不得混搭。

## D.1 Project 主表

```sql
CREATE TABLE heron_video_project (
  id BIGINT NOT NULL,
  owner_id BIGINT NOT NULL,
  title VARCHAR(200) NOT NULL,
  topic TEXT NULL,
  description TEXT NULL,
  origin_type VARCHAR(24) NOT NULL,
  origin_ref_id BIGINT NULL,
  legacy_work_id BIGINT NULL,
  status VARCHAR(24) NOT NULL DEFAULT 'draft',
  active_run_id BIGINT NULL,
  current_version_id BIGINT NULL,
  project_config JSON NOT NULL,
  revision BIGINT NOT NULL DEFAULT 0,
  create_dept BIGINT NULL,
  create_by BIGINT NULL,
  create_time DATETIME(3) NOT NULL,
  update_by BIGINT NULL,
  update_time DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_project_legacy_work (legacy_work_id),
  KEY ix_project_owner_update (owner_id, update_time),
  KEY ix_project_status_update (status, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

## D.2 Run 子任务与依赖

```sql
CREATE TABLE heron_run_task (
  id BIGINT NOT NULL,
  run_id BIGINT NOT NULL,
  project_id BIGINT NOT NULL,
  parent_task_id BIGINT NULL,
  supersedes_task_id BIGINT NULL,
  node_key VARCHAR(160) NOT NULL,
  task_type VARCHAR(48) NOT NULL,
  executor_type VARCHAR(20) NOT NULL,
  executor_key VARCHAR(96) NOT NULL,
  role_code VARCHAR(48) NULL,
  status VARCHAR(20) NOT NULL,
  input_snapshot JSON NOT NULL,
  input_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  output_snapshot JSON NULL,
  output_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  attempt_count INT NOT NULL DEFAULT 0,
  max_attempts INT NOT NULL DEFAULT 3,
  retry_policy JSON NULL,
  next_retry_at DATETIME(3) NULL,
  priority INT NOT NULL DEFAULT 100,
  lease_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
  lease_until DATETIME(3) NULL,
  heartbeat_at DATETIME(3) NULL,
  worker_id VARCHAR(96) NULL,
  started_at DATETIME(3) NULL,
  finished_at DATETIME(3) NULL,
  error_code VARCHAR(64) NULL,
  error_reason VARCHAR(2000) NULL,
  create_dept BIGINT NULL, create_by BIGINT NULL, create_time DATETIME(3) NOT NULL,
  update_by BIGINT NULL, update_time DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_run_task_node (run_id, node_key),
  KEY ix_run_task_ready (status, priority, next_retry_at),
  KEY ix_run_task_run_status (run_id, status),
  KEY ix_run_task_lease (lease_until, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE heron_task_dependency (
  id BIGINT NOT NULL,
  run_id BIGINT NOT NULL,
  task_id BIGINT NOT NULL,
  depends_on_task_id BIGINT NOT NULL,
  dependency_type VARCHAR(16) NOT NULL DEFAULT 'success',
  create_by BIGINT NULL,
  create_time DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_task_dependency (task_id, depends_on_task_id),
  KEY ix_dependency_run_task (run_id, task_id),
  KEY ix_dependency_upstream (run_id, depends_on_task_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

## D.3 Task Attempt 与 Artifact 目录

```sql
CREATE TABLE heron_task_attempt (
  id BIGINT NOT NULL,
  run_id BIGINT NOT NULL,
  task_id BIGINT NOT NULL,
  attempt_no INT NOT NULL,
  lease_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  executor_type VARCHAR(20) NOT NULL,
  executor_key VARCHAR(96) NOT NULL,
  provider VARCHAR(64) NULL,
  model VARCHAR(128) NULL,
  prompt_version VARCHAR(64) NULL,
  input_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  output_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  status VARCHAR(20) NOT NULL,
  started_at DATETIME(3) NOT NULL,
  finished_at DATETIME(3) NULL,
  elapsed_ms BIGINT NULL,
  error_code VARCHAR(64) NULL,
  error_reason VARCHAR(2000) NULL,
  trace_id VARCHAR(96) NULL,
  create_time DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_task_attempt_no (task_id, attempt_no),
  KEY ix_attempt_run_time (run_id, started_at),
  KEY ix_attempt_task_status (task_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE heron_artifact (
  artifact_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  project_id BIGINT NOT NULL,
  run_id BIGINT NOT NULL,
  run_task_id BIGINT NULL,
  version_id BIGINT NULL,
  artifact_type VARCHAR(32) NOT NULL,
  file_name VARCHAR(255) NOT NULL,
  media_type VARCHAR(128) NOT NULL,
  storage_key VARCHAR(768) NOT NULL,
  bytes BIGINT NOT NULL,
  sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status VARCHAR(20) NOT NULL,
  metadata JSON NULL,
  create_by BIGINT NULL,
  create_time DATETIME(3) NOT NULL,
  PRIMARY KEY (artifact_id),
  KEY ix_artifact_project_time (project_id, create_time),
  KEY ix_artifact_run_type (run_id, artifact_type),
  KEY ix_artifact_task (run_task_id),
  KEY ix_artifact_version (version_id),
  KEY ix_artifact_sha (sha256)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

## D.4 现有表增量字段（意图示例）

```sql
-- 实际列名、NOT NULL 约束与索引须按 Phase 0 的 schema baseline 调整。
ALTER TABLE heron_production_task
  ADD COLUMN project_id BIGINT NULL,
  ADD COLUMN run_no INT NULL,
  ADD COLUMN run_kind VARCHAR(20) NULL,
  ADD COLUMN parent_run_id BIGINT NULL,
  ADD COLUMN context_id BIGINT NULL,
  ADD COLUMN graph_version VARCHAR(32) NULL,
  ADD COLUMN plan_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL;

ALTER TABLE heron_video_version
  ADD COLUMN project_id BIGINT NULL,
  ADD COLUMN context_id BIGINT NULL;

ALTER TABLE heron_production_context
  ADD COLUMN project_id BIGINT NULL;

-- 仅在确认线上 work_id 当前为 NOT NULL，且新项目路径已完成服务层适配后执行：
-- 让新建的非新闻视频项目可以不创建虚假的 heron_news_work。
ALTER TABLE heron_video_version
  MODIFY COLUMN work_id BIGINT NULL;

ALTER TABLE heron_production_context
  MODIFY COLUMN work_id BIGINT NULL;

ALTER TABLE heron_usage_record
  ADD COLUMN run_task_id BIGINT NULL,
  ADD COLUMN task_attempt_id BIGINT NULL;
```

完成历史回填并核对重复数据后，再按实际索引名称补建或调整 `UNIQUE(project_id, run_no)`、`UNIQUE(project_id, version_no)`、`UNIQUE(run_id, node_key)`、`UNIQUE(task_id, attempt_no)` 等约束；不要在尚未回填时直接创建非空唯一键。

回填完成后再增加 `UNIQUE(project_id, run_no)`、`UNIQUE(project_id, version_no)`、`(run_id, attempt_no)` 等约束。`work_id`、`biz_id` 和历史唯一索引的放宽/调整应单独迁移，并在旧接口全量切换前保留兼容。`heron_media_asset`、`heron_media_asset_version`、`heron_run_asset` 与 `heron_run_event` 在 P2/P1 实施时再分别建立，不要把资产目录和事件流与第一批 Project/Task 迁移绑成一个超大变更。

---

**文档结束**
