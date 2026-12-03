# Project / Run / Task 契约冻结（M0）

**日期：** 2026-12-03  
**配套计划：** [实施计划](2026-12-03-project-run-task-implementation-plan.md)  
**状态：** 契约基线，M1/M2 按此实现

---

## 1. 状态枚举

| 枚举 | 取值 | 使用位置 |
|---|---|---|
| `VideoProjectStatus` | `draft / ready / running / review_required / completed / archived` | `heron_video_project.status` |
| `VideoProjectOrigin` | `manual / candidate / research / scheduled` | `heron_video_project.origin_type` |
| `RunKind` | `initial / rerun / repair / variation` | `heron_production_task.run_kind` |
| `RunStatus` | `queued / running / waiting_review / succeeded / failed / cancelling / cancelled / blocked` | Run 聚合与 API |
| `RunTaskStatus` | `blocked / ready / queued / running / retry_wait / succeeded / failed / skipped / cancelling / cancelled` | `heron_run_task.status`（M2） |
| `AttemptStatus` | `claimed / running / succeeded / failed / timed_out / interrupted / unknown` | `heron_task_attempt.status`（M2） |

**硬规则：**

- 审核状态（pending / approved / rejected）与发布尝试状态独立建模，不塞进 Run 状态。
- `unknown` 表示外部副作用结果未知，禁止自动重试。
- 取消只写 `cancelling` 不等于已取消；必须确认进程组停止后才能写 `cancelled`。

## 2. 执行器类型与节点命名

### executorType

| 值 | 含义 |
|---|---|
| `LLM` | 单次模型调用 |
| `AGENT` | AgentScope 智能执行 |
| `JAVA` | 进程内 Java 服务/校验/渲染编排 |
| `PROCESS` | HyperFrames / FFmpeg / FFprobe 子进程 |
| `REMOTE_API` | 外部 HTTP 服务 |

### 首批节点注册表（M2 实施）

| nodeKey | taskType | executorType | executorKey | 依赖 |
|---|---|---|---|---|
| `brief.main` | `production_brief` | `JAVA` | `brief.production` | — |
| `director.main` | `creative_director` | `AGENT` | `creative.director` | `brief.main` |
| `evidence.check` | `evidence_check` | `JAVA` | `evidence.validate` | `brief.main` |
| `visual.bible` | `visual_bible` | `AGENT` | `creative.visual_bible` | `director.main` |
| `storyboard.main` | `storyboard` | `AGENT` | `creative.storyboard` | `visual.bible` |
| `opening.render` | `opening_render` | `PROCESS` | `render.hyperframes` | `storyboard.main` |
| `opening.review` | `opening_review` | `AGENT` | `review.opening` | `opening.render` |
| `scene.render` | `scene_render` | `PROCESS` | `render.hyperframes` | `opening.review` |
| `final.render` | `final_render` | `PROCESS` | `render.hyperframes` | `scene.render` |
| `final.review` | `final_review` | `AGENT` | `review.full` | `final.render` |
| `finalize.main` | `finalize` | `JAVA` | `artifact.finalize` | `final.review` |

**命名规则：**

- `nodeKey`：Run 内稳定，格式 `域.动作`，小写 ASCII，允许 `.`；单节点返工用 `supersedes_task_id` 关联旧节点，不复用 nodeKey。
- `taskType`：业务操作类型，不等于模型供应商。
- `executorKey`：执行器注册名；模型不得直接指定类名或 Shell 命令。
- 新增节点类型必须先进白名单，再进 `PlanService`。

## 3. 输入/输出 schema 约定

- Run 的规范输入快照仍由 `heron_production_context.contentJson` 冻结；`Task.input_snapshot` 只存本节点所需输入或引用。
- 大文件不进数据库：`input_snapshot` / `output_snapshot` 存 JSON，文件只存 `artifactId` / `storageKey` / `sha256`。
- `inputHash` / `outputHash` 为规范 JSON 的 SHA-256；同输入 hash + 同 executorKey 才允许普通重试与缓存命中。
- 输出必须能被下游结构化消费；自由文本必须包进有字段名的 JSON，不直接透传。

## 4. API 与权限

| API | 权限 |
|---|---|
| `GET /heron/projects/list` | `heron:project:list` |
| `GET /heron/projects/{id}` | `heron:project:query` |
| `POST /heron/projects` | `heron:project:add` |
| `PUT /heron/projects` | `heron:project:edit` |
| `POST /heron/projects/{id}/runs` | `heron:project:generate` |
| `GET /heron/projects/{id}/runs` | `heron:project:query` |

对象级范围沿用 `HeronAccessService.requireObject(ownerId, ...)`：超管放行；否则要求本人或产线全量权限。

## 4.1 M2 阶段执行落点（2026-12-03）

- 执行器：`VibeStageOrchestrator`，按上表 11 个 `nodeKey` 顺序执行；依赖为线性链，`evidence.check` 与 `director.main` 都只依赖 `brief.main`。
- 阶段状态：稳定工作目录 `data/work/vibe_video/{runId}/stages/stage-state.json` 保存脚本、证据、Plan 产物、音频窗口、开场候选、镜头结果与终审结论；大文件只存路径。
- 工作目录：`ProductionRunVo.staged=true` 时按 Run 稳定，不按 attempt/token 隔离，保证阶段重试能续跑；旧单节点仍按 attempt 隔离。
- 定稿：`finalize.main` 用 `finalizeFile(..., keepSource=true)`，源文件留在稳定目录，finalize 失败可重试。
- 重试：`POST /heron/tasks/{id}/retry` 重置失败节点及全部下游为 `queued`；上游 `succeeded` 节点不重跑。
- 准入：开发环境 `heron.production.creative-engine-enabled=true`，项目 Run 经 `admissionLane` 进入 `vibe_video`；未开该开关的环境仍走旧 `news_explainer` 队列，不规划阶段节点。

## 4.2 Run 绑定资产契约（2026-12-03）

- 读取：`RunAssetResolver.resolve(runId)`（实现 `RunAssetCatalogService`）把 `heron_run_asset` 绑定行与 `heron_asset` / `heron_asset_version` 拼成 `BoundAsset(assetType, code, name, mode, usageRole, versionNo, prompt, source, license, compatibility, manifest)` 快照；资产或版本缺失、版本不属于该资产时 409 `asset_binding_missing`，不静默跳过。
- 冻结：`brief.main` 把快照写进 `stage-state.json` 的 `boundAssets`；之后改绑定不影响已开跑的 Run（重跑 `brief.main` 除外）。
- 消费语义：
  - BGM（`director.main`）：PINNED/PREFERRED 且本地文件可用（`manifest.file` 或 `source`，非 URL）时接管曲库摇号；PINNED 不可用 409 `asset_pinned_missing`；PREFERRED 不可用回落曲库并留 WARN。发布范围默认 `preview-only`，manifest 写 `useScope=preview+publish` 才允许发布。
  - VOICE（`prepareAudio`）：`manifest.voiceKey` 优先；PINNED 缺 voiceKey 409，PREFERRED 缺则回落快照默认音色。
  - CHARACTER/SCENE/PROP/STYLE（`visual.bible`）：type/code/name/mode/prompt/compatibility 注入视觉导演输入；提示词声明 PINNED 必须按其 prompt 融入画面，PREFERRED 优先，AUTO 仅供参考。
  - AUTO 不进确定性资产链路（BGM/VOICE）。
- 闸：`director.main` 记 `asset_binding` 闸（gate=asset_binding, check=heron_run_asset），measured 只用数字/布尔（`boundAssets`、`bgmBound`）。

## 5. M1 桥接约束（临时）

- 新项目发起 Run 时，内部确保一条 `heron_news_work` 承载现有 pipeline；用户不必创建或看到 NewsWork。
- 提交时按文稿证据 `news_explainer`（`kind=article`）进入现有准入；`creativeEngine` 开启时由 `admissionLane` 转入 `vibe_video` 执行队列。
- **旧 NewsWork 入口不自动补项目**：数据按“清空重来”处理，M1 只保证新项目发起的 Run 有 `project_id`；旧入口在 M5 退场。
- 该桥接在 M2 引入 Project 原生 Domain 后删除；`shortcut` 注释必须留在代码中。
