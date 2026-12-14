# CODE_WIKI — Heron

> 一句话：Heron 是单租户内容生产系统；后端 `ruoyi-heron` 按两条业务线组织——**article** 热点图文线、**video** Vibe 知识视频线（对外一条产品线，多种证据来源 `kind`），共用 **intake** / **kernel** / **distribution**；基座 RuoYi-Vue-Plus 6.1.0，前端 plus-ui 分支。
>
> 本文件回答**代码怎么组织、每块干什么、怎么跑起来、改哪里**。业务规则、角色权限细节、契约字段、阶段背景**不在这里重写**，见文末「文档索引」。
>
> 生成日期：2026-11-10。基于工作区当前文件；不随代码自动更新。
>
> 位置：`heron/CODE_WIKI.md`（后端仓库根目录）。内容覆盖 `heron/` 与同级 `../heron-ui/` 两个仓库，跨仓链接用 `../` 相对路径。

---

## 0. 怎么用这份文档

| 你想做的事 | 先看 |
| --- | --- |
| 第一次接手，想知道东西都在哪 | 第 1、2 节 |
| 改一个后端接口/加字段 | 第 4、10 节 |
| 搞懂新闻视频线怎么跑 | 第 5 节 |
| 新增数据源、发布出口 | 第 5.4、5.5、10 节 |
| 本地把系统跑起来 | 第 9.1 节 |
| 部署到服务器 | 第 9.2、9.3 节 |
| 配置项在哪、有哪些开关 | 第 8 节 |
| 跑测试 | 第 11 节 |

---

## 1. 仓库地图

前后端是 `D:\zhoupei\` 下两个彼此独立、各自提交的仓库，同级并列：

```text
D:\zhoupei\
├── heron\                 # 后端仓库（独立 Git）：RuoYi-Vue-Plus 6.1.0 + Heron 业务模块
│   ├── ruoyi-admin\       # 唯一启动入口，聚合所有模块
│   ├── ruoyi-api\         # 跨模块 API 接口（RemoteXxx）
│   ├── ruoyi-common\      # 25 个公共子模块（core/web/mybatis/redis/satoken/...）
│   ├── ruoyi-extend\      # 扩展服务：monitor-admin、snailjob-server、snailai-server
│   ├── ruoyi-modules\     # 业务模块：system/job/gen/demo/workflow/ai/heron
│   ├── script\            # sql / docker / bin 部署脚本
│   ├── data\              # 运行时数据（creative-knowledge、字体、音频、工具、profile 等）
│   └── docs\              # architecture / plans / prompt-engineering / reference / reports 等
├── heron-ui\              # 前端仓库（独立 Git）：plus-ui 分支
│   └── src\
│       ├── api\heron\     # Heron 接口封装
│       ├── views\heron\   # Heron 页面
│       └── ...            # 基座页面与框架代码
├── harness-factory\       # AI 工具/技能仓库，与 Heron 产品无关
└── personal-ai-context\   # 个人 AI 上下文仓库，与 Heron 产品无关
```

**命名约定**：产品名统一用 Heron；`ruoyi-*` 坐标、模块名、基座类名保持不变，不要为了「干净」去改。

---

## 2. 系统架构

### 2.1 运行时拓扑

```mermaid
flowchart LR
  subgraph Client[浏览器]
    UI["heron-ui<br/>Vue 3 + Element Plus"]
  end
  subgraph Edge[入口]
    NG["nginx :80 / :443<br/>upstream ip_hash"]
  end
  subgraph App[应用层]
    S1["heron-server1 :8080"]
    S2["heron-server2 :8081"]
  end
  subgraph Store[数据层]
    MY[("MySQL 8<br/>库 heron")]
    RD[("Redis<br/>缓存 / 会话 / 暂停位")]
    OS[("MinIO / OSS<br/>产物可选")]
  end
  subgraph Out[外部出口]
    LLM["OpenAI 兼容模型端点"]
    WEB["新闻源 / 公开数据源 HTTP"]
    PUB["sau CLI → 抖音"]
  end
  UI --> NG
  NG -->|"/prod-api/"| S1
  NG --> S2
  S1 --> MY
  S1 --> RD
  S1 --> OS
  S1 --> LLM
  S1 --> WEB
  S1 --> PUB
  S2 --> MY
  S2 --> RD
```

要点：

- 应用本身**无状态**，任务状态全在 MySQL；Redis 承担缓存、Sa-Token 会话与「自动生产暂停位」。
- 两个 server 实例通过 nginx `ip_hash` 分流；同一业务线的生产任务靠 `heron_production_lane` 的**数据库行锁**串行，不依赖 Redis 分布式锁。
- 模型调用走 OpenAI 兼容 HTTP（`/chat/completions`），不绑定某一家 SDK。

### 2.2 一次请求怎么走

前端请求 → `nginx /prod-api/` → `heron-server` → `ruoyi-admin` 内嵌容器（`context-path=/`，端口 8080）→ Sa-Token 鉴权 → `org.dromara.heron.app.controller.*` → 各线 `pipeline` / `workbench` / `kernel` 编排 → `persistence` Mapper → MySQL。

前端路由**不是静态的**：登录后调 `/getRouters` 拿后端菜单树，再 `router.addRoute` 动态挂载（见 7.2）。

---

## 3. 后端模块职责

### 3.1 顶层模块

| 模块 | 职责 | 改不改 |
| --- | --- | --- |
| `ruoyi-admin` | 唯一启动入口，聚合全部模块；产物 `ruoyi-admin/target/heron.jar` | 配置改这里 |
| `ruoyi-api` | 跨模块接口与共享 DTO（`ConfigService`、`DeptService`、`OssService`、`UserDTO` 等） | 基座，只读 |
| `ruoyi-common` | 25 个公共子模块：core/web/mybatis/redis/satoken/security/log/excel/oss/ai/push/doc/job/mqtt/sms/mail/social/translation/sensitive/encrypt/json/elasticsearch/liteflow/mcp/bom | 基座，只读 |
| `ruoyi-extend` | 独立扩展服务：`ruoyi-monitor-admin`、`ruoyi-snailjob-server`、`ruoyi-snailai-server` | 基座，只读 |
| `ruoyi-modules/ruoyi-system` | 用户/角色/菜单/部门/字典/参数/公告/OSS 配置 | 基座，只读 |
| `ruoyi-modules/ruoyi-job` | SnailJob 定时任务接入 | 基座，只读 |
| `ruoyi-modules/ruoyi-gen` | 代码生成器 | 基座，只读 |
| `ruoyi-modules/ruoyi-demo` | 框架示例 | 基座，只读 |
| `ruoyi-modules/ruoyi-workflow` | Warm-Flow 工作流 | 基座，按需 |
| `ruoyi-modules/ruoyi-ai` | 若依自带 AI 能力（SnailAI） | 基座，与本业务模型调用不是同一条路 |
| **`ruoyi-modules/ruoyi-heron`** | **全部 Heron 业务**，包名 `org.dromara.heron` | **你的主战场** |

**边界**：`ruoyi-common`、`ruoyi-api`、`ruoyi-system` 等基座模块默认只读。确需改动时按项目规范单独确认，不要把业务塞进公共模块。

### 3.2 ruoyi-heron 的依赖

```text
ruoyi-heron
├── ruoyi-common-core
├── ruoyi-common-web
├── ruoyi-common-mybatis
├── ruoyi-common-log
├── ruoyi-common-push        # SSE 消息推送
├── ruoyi-common-ai          # AI 基础设施
├── ruoyi-common-oss         # 产物落对象存储
├── ruoyi-api
├── httpclient5              # 外部 HTTP（新闻源、模型、数据源）
└── mysql-connector-j        # test scope
```

`ruoyi-admin` 依赖 `ruoyi-heron` 后随应用一起启动；**没有独立启动类**。

---

## 4. ruoyi-heron 内部分层

### 4.1 包结构

```text
org.dromara.heron
├── api\              跨线服务接口、生产扩展点（domain / pipeline / publish）、contract 契约类型
│   └── contract\
├── app\
│   ├── config\       Spring 装配、Properties、按开关条件注册 Bean
│   └── controller\   HTTP 入口（约 34 个 Controller + 全局异常处理）
├── article\          热点图文线：claim / image / pipeline / publish / quality / workbench
├── video\            Vibe 知识视频线：auto / director / evidence / media / pipeline / quality / script / workbench
├── intake\           共用采集与选题：source / topic / profile / research / strategy
├── kernel\           共用执行内核：execution / run / schedule / artifact / observability / support
├── distribution\     发布出口、库存与发布编排
├── persistence\
│   └── mapper\       MyBatis-Plus Mapper；复杂 SQL 见 resources/mapper/heron/*.xml
├── domain\           表实体、bo\、vo\、enums\
└── config\
    └── properties\   类型安全配置属性
```

规模参考：约 `752` 个 `src/main/java` 文件、`320` 个测试类、`34` 个 Controller。惯例查询用 `QueryBuilder` / Lambda；实体与表名前缀 `heron_*`。

### 4.2 分层规则

- Controller 只做参数校验、权限注解、调用各线 workbench / `api` 接口；不写业务分支。
- 业务实现按线在 `article.*`、`video.*`、`intake.*`、`kernel.*`、`distribution.*` 组织；跨线契约在 `api` 与 `api.contract`。
- 实体与表一一对应，集中在 `domain`（`bo` / `vo` / `enums`）；基座字段继承 `BaseEntity`。
- 持久化仅在 `persistence.mapper`；不出现独立 `service.impl` 顶层包（历史文档若仍写 `controller\` + `service\`，以本结构为准）。
- 权限走 `@SaCheckPermission` 与项目内访问封装（与业务规格一致）。

### 4.3 Controller 按域概览

全部在 `app.controller`，路由前缀均为 `/heron/…`（另有少量类级 `@RequestMapping` 拼接子路径）。按业务域归纳：

| 域 | 路由前缀（代表） | 职责 |
| --- | --- | --- |
| **video / news** | `newsSource`、`newsCandidate`、`newsWork`、`metrics`、`production`、`auto`、`health` | Vibe 线来源、候选、稿件版本、生产任务、指标、自动调度、健康概览 |
| **video 扩展** | `projects`、`trend`、`referenceCard`、`research`、`decision`、`editorial`、`strategy` | 项目、趋势片、参考卡、调研任务、决策链、编审、策略反馈 |
| **article** | `article`、`articleWork`、`articleAuto/runs` | 热点图文项目、稿件与版本、自动跑数 |
| **intake / 资产** | `topics`、`dataSource`、`dataOpportunity`、`mediaAsset` | 选题、数据源注册、数据机会、媒体资产 |
| **distribution / 运维** | `publish/inventory` | 发布库存与绑定 |
| **共用** | `ArtifactController`、`AssetController`、`ContentDecisionController`、`RunTaskController` 等 | 产物目录、资产、内容决策、运行任务等横切入口 |

精确路径与权限串以源码 `@RequestMapping` / `@SaCheckPermission` 为准；菜单与 `component` 重组见 P3/P4 迁移与 `docs/plans/README.md`。

---

## 5. 关键类与主链路

- **共用执行**：`kernel.execution`（任务 claim、阶段、产物）、`kernel.run`（运行计划/DAG）、`app.config` 中的生产与线别开关装配；扩展点接口在 `api`（`IProductionService`、`IProductionPipeline`、`IProductionDomain`、`IPublishAdapter` 等）。
- **Vibe 视频线**：`video.pipeline` 编排渲染与闸门；`video.director` / `video.script` / `video.evidence` 承担导演、脚本与证据（含 `kind=data_board` 数据集分支）；工作台在 `video.workbench`；HTTP 仍以 `news*` / `production` 等前缀暴露（表名与历史 API 未改名）。
- **热点图文线**：`article.pipeline` / `article.claim` / `article.workbench`；头条与配图、发布相关在 `article.publish` / `article.image`。
- **intake**：`intake.source` / `topic` / `research` / `strategy` 服务采集、选题与调研入口。
- **distribution**：`distribution.publish` 实现 `IPublishAdapter` 与发布库存。

业务步骤、闸门字段与验收口径见 [业务规格](docs/plans/2026-10-29-heron-business-spec.md) 与 [plans 索引](docs/plans/README.md)；本节不展开类级调用表。

### 5.0 统一生产执行底座

```mermaid
flowchart TD
  A["业务线提交 generate"] --> B["IProductionService.submit"]
  B --> C["IProductionDomain.reserve<br/>锁 heron_production_lane + 业务对象"]
  C --> D[("heron_production_task<br/>queued")]
  D --> E["ProductionRunner 轮询 claim"]
  E --> F["IProductionExecutionService.claim<br/>queued → running"]
  F --> G["IProductionPipeline.execute<br/>按 bizType 选 Bean"]
  G --> H["beginStage / checkpoint<br/>写 heron_task_step"]
  H --> I{结果}
  I -->|成功| J["succeed<br/>产物落盘/OSS → domain.complete"]
  I -->|失败| K["fail → domain.release"]
  J --> L[("succeeded")]
  K --> M[("failed")]
```

| 组件 | 类 | 说明 |
| --- | --- | --- |
| 业务类型 | `ProductionBizType`（`domain.enums`） | 视频侧证据来源 `news_explainer`/`data_board`/`trend_insight`/`knowledge_explainer`（共用视频流水线，靠冻结快照 `kind` 分支）+ 执行队列 `vibe_video`；另可 `article_v3`（图文共享队列）与 `music_video`（仅占位）；不接受任意字符串 |
| 容量锁 | `HeronProductionLane` + `HeronProductionLaneMapper.lockByType` | 每条线一行，行锁即并发闸 |
| 提交与查询 | `IProductionService` / `ProductionServiceImpl` | 按 `bizType` 取 domain Bean；任务不存在或线未初始化直接报错 |
| 执行状态机 | `IProductionExecutionService` / `ProductionExecutionServiceImpl` | `claim/heartbeat/beginStage/checkpoint/succeed/fail/finishCancellation/requeueRecovered`；状态 `queued→running→succeeded/failed/cancelled`（`cancelling` 为过渡态） |
| 后台执行器 | `ProductionRunner` | 调度线程 + `heron-production-worker` 线程；按 `bizType` 选 pipeline Bean；受 `heron.production.worker-enabled` 控制 |
| 外部进程 | `ProductionProcessService` | 统一跑 `node/python/ffmpeg/ffprobe` 子进程，注入运行身份 |
| 产物 | `ProductionArtifactService` | 工作区/产物落盘、`finalizeFile`、可选 OSS |
| 能力探测 | `ProductionCapabilityService` | 检查工具是否就绪，前端 `capabilities` 接口的数据来源 |
| 恢复/清理 | `ProductionRecoveryService`、`ProductionCleanupService` | 重启后回收超时任务；清理只生成候选清单不自动删 |
| 通知/用量 | `ProductionNotificationService`、`ProductionUsageService` | SSE 通知；模型调用与 Token 记账 |
| 运行身份 | `ProductionRuntimeIdentityService` | 子进程运行身份 |

上表类分布在 `kernel.execution`（提交、状态机、worker、通知）、`kernel.support`（外部进程、模型客户端）、`kernel.artifact`（产物）、`kernel.run`（恢复）与 `api`（扩展点接口），P1 已从扁平 `service` / `service.impl` 迁入这些包。

**扩展点 Bean 是硬约定**（名字不对会让提交返回 `production_capability_missing`）：

- `api.IProductionDomain` + `api.IProductionObjectScope`：按线提供容量锁与业务对象；
- `api.IProductionPipeline`：按 `bizType` 选实现（视频线为 `video.pipeline.DirectorPipeline` 等）；
- `ProductionBizType.domainBean()` / `pipelineBean()` 是唯一的名字来源，不要在调用点重新硬编码；
- 开关未开时接口不 404，而是提交/执行时返回「生产线不可用」。**先查开关，再查代码。**

### 5.1 视频/新闻线的取材与成稿

```mermaid
flowchart LR
  SRC[("heron_news_source")] -->|"fetch / collectDue"| FETCH["intake.research<br/>NewsSourceFetcher"]
  FETCH --> COLL["intake.research<br/>NewsCandidateCollector"]
  COLL --> CAND[("heron_news_candidate")]
  CAND -->|"claim"| WORK[("heron_news_work")]
  WORK -->|"generate"| TASK[("heron_production_task")]
  TASK --> PIPE["video.pipeline<br/>script → voice → render → finalize"]
  PIPE --> VER[("heron_video_version")]
  VER -->|"review / confirm"| CONF[确认]
  CONF -->|"publish"| PUB["distribution.publish<br/>IPublishAdapter"]
  VER --> MET[("heron_news_metric")]
```

| 环节 | 位置（包） |
| --- | --- |
| 来源维护、定时采集、抓取安全 | `intake.research` / `intake.source`；开关 `heron.news.collection.enabled` 与白名单 `allowed-hosts` |
| 候选入库与筛选 | `intake.research`；去重在 `kernel.support` |
| 稿件与版本 | `video.workbench`（`INewsWorkService` 实现）；领域对象在 `domain` |
| 稿件生成与契约校验 | `video.script` + `api.contract.NewsScriptContract` |
| 渲染流水线 | `video.pipeline`；阶段进度写 `heron_task_step` |
| 模型调用 | `kernel.support.OpenAiModelClient`（配置见 8.3） |
| 发布 | `distribution.publish`（见 5.5） |
| 指标 | `intake.research`（`INewsMetricService`） |

改视频线流程先看 `video.workbench` 与 `video.pipeline`；历史类名（如 `NewsWorkServiceImpl`、`NewsProductionPipeline`）在 P1/P2 改名或迁包，以当前源码为准。

### 5.3 自动调度

| 组件 | 位置 | 说明 |
| --- | --- | --- |
| 入口 | `app.controller`（auto） | `status/run/pause/resume`，暂停位在 Redis |
| 调度器 | `video.auto` | 按 `heron.vibe.auto.slots` 的 cron 列表触发；`heron.vibe.auto.enabled` 才装配 |
| 业务编排 | `video.auto` | 选源 → 筛候选 → 建 work → 生成 → 可选自动确认 |
| 暂停位 | `api.AutoPauseStore` 及其实现 | Redis 持久化，重启不丢 |
| 日槽 | `domain`（AutoSlot 实体与 Mapper） | 每天最多几条由 slots 数量决定 |

`heron.vibe.auto.slots` 为空 = 不自动产出；`confirm-enabled` 控制生成后是否自动确认；`actor-id` 是自动动作的操作人。

### 5.4 数据看板（dataset）

视频流水线里 `kind=data_board` 的输入走数据集分支，**不是独立业务线**。实现集中在 `video.evidence.dataset`：选源（`DatasetRouter`）、取数（`DatasetFetchService` + `DatasetAdapter` 实现）、契约校验、脚本生成、快照一致性；注册表 `heron_data_source`，用量表 `heron_dataset_usage`。新增数据源只需实现唯一 `sourceKey` 的适配器并在取数服务注册，`sourceKey` 重复会在启动时直接抛异常。

### 5.5 发布出口

| 实现 | 触发条件 | 行为 |
| --- | --- | --- |
| `distribution.publish.SandboxPublishAdapter` | `heron.publish.adapter` 缺省或 `sandbox` | 回执 URL 用 `sandbox://` 前缀，明确表示「未上抖音」 |
| `distribution.publish.DouyinCliPublishAdapter` | `heron.publish.adapter=douyin-cli` | 调 `sau` 命令（浏览器自动化），不碰开放平台凭据；**命令不回传作品链接**，`workUrl` 留空，界面显示「已提交，待补链接」 |

两个实现互斥注册（`@ConditionalOnProperty`），任何时刻容器里只有一个 `IPublishAdapter`；发布库存与绑定在 `distribution` 同包。

---

## 6. 依赖关系

### 6.1 后端模块依赖

```text
ruoyi-admin
├── ruoyi-heron ──┬── ruoyi-common-core/web/mybatis/log/push/ai/oss
│                 ├── ruoyi-api
│                 └── httpclient5
├── ruoyi-system
├── ruoyi-job
├── ruoyi-ai
├── ruoyi-workflow
├── ruoyi-gen
├── ruoyi-demo
├── ruoyi-common-doc / social / mail / mcp
└── spring-boot-admin-starter-client
```

### 6.2 运行时外部依赖

| 依赖 | 用途 | 缺了会怎样 |
| --- | --- | --- |
| MySQL 8 | 主库 `heron`，全部业务表 | 起不来 |
| Redis | Sa-Token、缓存、锁、自动生产暂停位 | 起不来 |
| 模型端点（OpenAI 兼容） | 写稿/选源/脚本生成 | 新闻生产返回 `model_not_configured`/`model_failed` |
| 新闻源 / 数据源 HTTP | 采集与数据集 | 对应来源拉空或报错 |
| MinIO / OSS | 定稿产物外存 | 可留空，走本地产物盘 |
| `sau` CLI | 真实抖音发布 | 仅 `douyin-cli` 出口需要 |
| `ffmpeg/ffprobe`、`python` | 渲染与监护 | 新闻渲染阶段失败 |
| `hyperframes` | 新闻 composition 渲染 | 能力检查报 `tool_missing:hyperframes` |

### 6.3 前端 → 后端契约

- 所有 Heron 接口在 `src/api/heron/<域>/index.ts` 封装，类型在 `types.ts`。
- 请求基址 `VITE_APP_BASE_API`（dev `/dev-api`，prod `/prod-api`），由 Vite 代理或 nginx 转发到后端。
- 鉴权头 `Authorization`（Sa-Token）；SSE 推送额外带 `clientid`（`src/utils/push.ts`）。
- 前端不做字段二次映射，**后端 VO 字段名即前端类型字段名**。

---

## 7. 前端 heron-ui

### 7.1 结构

```text
heron-ui/src
├── api\heron\      按域分包：article / video 相关（work/decision/editorial/production/project/review/referenceCard/…）、
│                  intake 相关（topic/source/research/…）、assetLibrary / publish / execution / health
├── views\heron\
│   ├── article\   图文线工作台、评审与发布
│   ├── video\     Vibe 线：work / decision / editorial / production / project / review / referenceCard
│   ├── intake\    radar / research / source / topic
│   ├── asset\     dataset / library / media
│   ├── publish\  发布库存与绑定
│   ├── analytics\、shared\
├── router\        仅静态基础路由
├── store\modules\permission.ts   动态路由生成
├── permission.ts  路由守卫
└── utils\request.ts   axios 实例
```

技术栈：Vue 3 + TypeScript + Element Plus + Vite + Pinia + vue-router + UnoCSS；格式化/检查用 `oxfmt` / `oxlint`。

### 7.2 路由是动态的

`src/router` 里**没有** `views/heron` 的静态路由。流程：

1. 登录 → `permission.ts` 守卫 → `store/modules/permission.ts#generateRoutes`
2. 调 `getRouters()`（`src/api/menu`）取后端菜单树
3. 逐个 `router.addRoute`
4. 菜单本身来自 SQL 种子 `script/sql/heron/004-menu.sql` 的保留段 `1761400000000002000-1761400000000002999`

**新增页面除了写 `.vue`，还要写菜单 SQL**，否则页存在但进不去。

### 7.3 页面 → API → 后端

| 页面（`views/heron/…`） | 使用的 API | 后端域 |
| --- | --- | --- |
| `video/work`、`video/review` | `api/heron/newsWork` + `production` + `metrics` | 稿件版本、生产任务、指标 |
| `video/decision`、`video/editorial` | `api/heron/decision`、`editorial` | 决策链、编审 |
| `video/production` | `api/heron/production` + `execution` | 生产任务与执行 |
| `video/project`、`video/referenceCard` | `api/heron/project`、`referenceCard` | 项目、参考卡 |
| `intake/topic`、`intake/source` | `api/heron/topic`、`newsSource`、`newsCandidate` | 选题、来源、候选池 |
| `intake/radar`、`intake/research` | `api/heron/research` | 热榜与调研任务 |
| `article/work`、`article/studio`、`article/eval`、`article/publish` | `api/heron/article*` | 热点图文工作台、工作室、评测、发布 |
| `asset/dataset`、`asset/library`、`asset/media` | `api/heron/dataSource`、`assetLibrary`、`mediaAsset` | 数据源、资产库、媒体 |
| `publish` | `api/heron/publish` | 发布库存 |
| （无独立页面） | `api/heron/auto`、`health` | 自动调度、健康概览 |

页面目录在 P4 已按 `video/` / `intake/` / `article/` 重组，旧 `views/heron/news/*` 路径不再存在；`sys_menu.component` 已同步。

---

## 8. 配置项与环境变量

### 8.1 配置加载顺序

1. `ruoyi-admin/src/main/resources/application.yml` + `application-{dev|prod}.yml`
2. `spring.config.import: optional:file:./.env[.properties]` —— **启动工作目录**下的 `.env`
3. `ruoyi-heron/src/main/resources/heron-production.yml`（`@PropertySource` 加载，作为 heron.* 默认值）
4. 数据库 `sys_config`（模型三键最高优先级，见 8.3）

profile 由 Maven 过滤 `@profiles.active@` 决定。

### 8.2 Heron 业务配置（`heron-production.yml`）

| 键 | 默认 | 作用 |
| --- | --- | --- |
| `heron.production.data-root` | `./data` | 任务工作区与产物根目录，相对应用工作目录 |
| `heron.production.news-max-bytes` | `209715200` | 新闻任务产物上限（200 MB） |
| `heron.production.worker-enabled` | `false` | **生产执行线程总开关** |
| `heron.production.cleanup-retention-days` | `15` | 清理候选的保留天数（不自动删） |
| `heron.production.python/node/ffmpeg/ffprobe` | `python3/node/ffmpeg/ffprobe` | 外部命令 |
| `heron.production.hyperframes` | `null` | 新闻渲染入口 `.mjs` |
| `heron.production.guard-enabled` | `true` | 监护脚本，仅 Linux 生效；Windows 开发机必须设 `false` |
| `heron.production.news-template` | `./data/templates` | 渲染模板根（每套带 `LOCK.json`）；配置键名保留历史 `news-` 前缀，现由 `video.pipeline` / `video.script` 读取 |
| `heron.production.oss-config-key` | `null` | 指向 `sys_oss_config.config_key`；空 = 本地产物盘 |
| `heron.news.auto.enabled` | `false` | **头条图文自动线装配开关** |
| `heron.news.auto.cron` | `-` | 头条图文自动线 cron；空/`-` 不跑 |
| `heron.news.collection.enabled` | `false` | **定时采集开关**（装配 `NewsSourceRunner`） |
| `heron.news.collection.allowed-hosts` | `[]` | 采集白名单，空 = 不开放任何网络来源 |
| `heron.vibe.pipeline-enabled` | `false` | **Vibe 视频流水线装配开关** |
| `heron.vibe.auto.enabled` | `false` | **Vibe 自动调度装配开关** |
| `heron.vibe.auto.slots` | `[]` | Vibe 生产 cron 列表，几条 = 每天最多几条 |
| `heron.vibe.auto.confirm-enabled` | `true` | Vibe 自动生成后是否自动确认 |
| `heron.vibe.auto.actor-id` | `1` | Vibe 自动动作的操作人 |
| `heron.publish.adapter` | 缺省 = `sandbox` | `sandbox` / `douyin-cli` / `youtube` |
| `heron.publish.command` | 无 | `douyin-cli` 时 `sau` 可执行文件路径 |
| `heron.publish.account` | 无 | `douyin-cli` 使用的账号名（cookie 存本地） |
| `heron.publish.timeout-seconds` | 无 | 发布命令超时 |

`application-dev.yml` 当前对本机做了覆盖（**绝对路径，换机器要改**）：

```yaml
heron:
  production:
    python: python
    guard-enabled: false
    node: D:/Users/zhoupei/AppData/Local/nvm/v24.22.1/node.exe
    hyperframes: D:/zhoupei/heron/data/tools/node_modules/hyperframes/bin/hyperframes.mjs
    news-template: D:/zhoupei/heron/data/templates
    worker-enabled: true          # 与 heron-production.yml 默认值相反
    oss-config-key: qiniu
  news:
    auto:
      enabled: false
      cron: "0 30 7,11,18 * * *"
    collection:
      enabled: true
      allowed-hosts: [www.ithome.com, sspai.com, www.ifanr.com, www.tmtpost.com, m.tmtpost.com, www.199it.com]
  vibe:
    pipeline-enabled: true
    auto:
      enabled: false
      slots: ["0 0 11 * * ?", "0 0 15 * * ?", "0 0 19 * * ?"]
  publish:
    adapter: douyin-cli
    command: D:/zhoupei/heron/data/tools/social-auto-upload/.venv/Scripts/sau.exe
    account: heron
    timeout-seconds: 240
```

**注意**：本地 dev 把生产 worker 和两条流水线都打开了，而 `heron-production.yml` 默认全关。排查「生产环境为什么不动」时别拿本机行为当基准。

（`application-prod.yml` 有自己的 Heron 覆盖：头条图文线、Vibe 总闸与发布出口都以该文件为准；其余默认值来自 `heron-production.yml`。）

### 8.3 模型配置（三键）

`OpenAiModelClient` 读取顺序：`sys_config` → Spring Environment。

| `sys_config` 键 | 环境变量回退 |
| --- | --- |
| `heron.model.base-url` | `HERON_MODEL_BASE_URL` |
| `heron.model.name` | `HERON_MODEL_NAME` |
| `heron.model.api-key` | `HERON_MODEL_API_KEY` |

- `base-url` **不含** `/chat/completions`，代码自己拼。
- 三键任一为空 → `503 model_not_configured`。
- `005-model-config.sql` 只插入空值占位，真实密钥由部署侧在「参数管理」里填，不进 Git。

### 8.4 数据库与中间件

| 项 | dev | prod |
| --- | --- | --- |
| MySQL | `localhost:3307/heron`（`docker-compose.dev-isolated.yml`） | `localhost:3306/heron` |
| Redis | `localhost:6380` | `localhost:6379` |
| 应用端口 | `8080` | `8080`（compose 里 server2 用 8081） |
| context-path | `/` | `/` |

口令现状（**不一致，改密时注意**）：

- 数据源的 `password` 在 `application-dev.yml` / `application-prod.yml` 里是**明文**写死的开发口令，改密要同时改两个 profile。
- Redis 的 `password` 两个 profile 都引用 `${HERON_PASSWORD}`，来自启动目录 `.env` 或环境变量。
- `.env` 里另有 `REDIS_PASSWORD` 一项；后端 Redis 配置目前不引用它，别把它当成生效配置。

部署侧文档要求：主应用与扩展应用的数据源、Redis 统一使用 `HERON_PASSWORD`（见 `heron/README.md`）。实际 yml 尚未全部收敛到这一点。

### 8.5 前端环境变量

| 变量 | dev | prod | 作用 |
| --- | --- | --- | --- |
| `VITE_APP_BASE_API` | `/dev-api` | `/prod-api` | 请求基址 |
| `VITE_APP_PROXY_TARGET` | 默认 `http://localhost:8080` | — | dev 代理目标；当前 `.env.development.local` 设为 `http://localhost:18081` |
| `VITE_APP_CONTEXT_PATH` | `/` | `/` | 部署子路径 |
| `VITE_APP_ENCRYPT` | `true` | `true` | 请求加密开关（RSA 密钥在 `.env.*`，勿外传） |
| `VITE_APP_MESSAGE_*` | SSE | SSE | 消息推送 |
| `VITE_APP_MONITOR_ADMIN` / `SNAILJOB_ADMIN` / `SNAILAI_ADMIN` | 本地地址 | 相对路径 | 外链入口 |

---

## 9. 运行与部署

> 以下命令按仓库内 `README.md`、`pom.xml`、`package.json`、compose 文件转写，**本次未实测**。标注「仓库原文」的为文档原话。

### 9.1 本地开发

前置：JDK 21（README 标注支持 21/25）、Maven 3.9+（或 `./mvnw`）、Node 22+、pnpm、Docker（可选）。

以下后端命令在 **`heron/` 仓库根目录**执行；前端命令在 `../heron-ui/`。

**① 起依赖**（本机隔离栈，端口 3307/6380，容器名 `heron-dev-mysql` / `heron-dev-redis`）：

```bash
docker compose -f script/docker/docker-compose.dev-isolated.yml up -d
```

口令写在 compose 文件里，直接用；不要把它复制到别处。

**② 建库**

仓库原文：先创建空库 `heron`，再导入 `script/sql/ry_vue.sql`；按需导入工作流脚本。

**③ 起后端**

```bash
./mvnw -pl ruoyi-admin -am package
java -jar ruoyi-admin/target/heron.jar
```

启动工作目录下需要 `.env`（至少 `HERON_PASSWORD`），否则数据源与 Redis 连不上。

**④ 起前端**

```bash
cd ../heron-ui
pnpm install
pnpm dev
```

Vite 把 `/dev-api` 代理到 `VITE_APP_PROXY_TARGET`（默认 8080）。

### 9.2 容器部署

```bash
# 1) 构建产物
./mvnw -pl ruoyi-admin -am package

# 2) 构建镜像（标签是本地约定，不是已发布地址）
docker build -t heron-server:6.1.0 ruoyi-admin

# 3) 起全栈（在本仓库根目录执行）
docker compose --env-file .env -f script/docker/docker-compose.yml up -d
```

compose 拓扑：

| 服务 | 镜像 | 端口 |
| --- | --- | --- |
| `mysql` | `mysql:8.4.9` | `3306` |
| `redis` | `redis:8.6.3` | `6379` |
| `nginx-web` | `nginx:1.31.1` | `80` / `443` |
| `minio` | `pgsty/minio` | `9000` / `9001` |
| `heron-server1` | `heron-server:6.1.0` | host 网络，`SERVER_PORT=8080` |
| `heron-server2` | `heron-server:6.1.0` | host 网络，`SERVER_PORT=8081` |
| `ruoyi-monitor-admin` | `ruoyi/ruoyi-monitor-admin:6.1.0` | `9090` |
| `ruoyi-snailjob-server` | `ruoyi/ruoyi-snailjob-server:6.1.0` | `8800` / `17888` |
| `ruoyi-snailai-server` | `ruoyi/ruoyi-snailai-server:6.1.0` | `8900` / `18888` |

nginx 配置：`upstream server { ip_hash; 127.0.0.1:8080; 127.0.0.1:8081; }`；`/prod-api/ → server/`，`/admin/ → monitor-admin`，`/snail-job/`、`/snail-ai/` 分别反代。

Redis 私密配置：`script/docker/dev/redis/conf/redis-local.conf` 写 `requirepass`，与 `HERON_PASSWORD` 一致；缺文件 Redis 拒绝启动。

### 9.3 数据库脚本

| 脚本 | 用途 | 注意 |
| --- | --- | --- |
| `script/sql/ry_vue.sql` | 若依基座建表与初始数据 | 手工导入空库 `heron`（一次性基线） |
| `ruoyi-admin/src/main/resources/db/migration/V*.sql` | **Heron schema 变更主路径** | Flyway 启动时按版本号执行未应用脚本，记录写 `flyway_schema_history`；新增变更写新文件，不改已应用文件（校验和不匹配会拒绝启动） |
| `script/sql/ry_workflow.sql` | 工作流 | 按需 |
| `script/sql/ry_ai.sql`、`ry_job.sql` | AI / 定时任务 | 按需 |
| `script/sql/heron/001~048-*.sql` | 手工迁移时代的历史脚本（业务表、菜单种子、模型配置占位、数据源注册） | **只作查阅**；已作为 Flyway 基线跳过，不要在现有库重跑 |
| `script/sql/update/` | 基座版本升级 | 按版本顺序 |

Heron 业务表（12 张）：

```text
heron_production_lane   heron_production_task   heron_task_step
heron_usage_record      heron_news_source       heron_news_candidate
heron_news_work         heron_video_version     heron_auto_slot
heron_news_metric       heron_data_source       heron_dataset_usage
```

### 9.4 裸机启停

```bash
./script/bin/ry.sh start|stop|restart|status
```

脚本约定 `AppName=heron.jar`，JVM 参数含 `-Xms512m -Xmx1024m`、ZGC、`HeapDumpOnOutOfMemoryError`；日志 `logs/heron.jar.log`。

---

## 10. 常见改动路径

| 改动 | 必动文件 | 容易漏的地方 |
| --- | --- | --- |
| 给业务表加字段 | `domain/HeronXxx.java`、`domain/bo`、`domain/vo`、新建 `ruoyi-admin/src/main/resources/db/migration/V*__*.sql` | 前端 `api/heron/*/types.ts`；Mapper 若用 Lambda 不用改 |
| 新增一个后端接口 | `app/controller/XxxController.java`，service/impl 放进所属线包（`article.*` / `video.*` / `intake.*` / `kernel.*` / `distribution.*`） | `@SaCheckPermission` 权限串；菜单 SQL 里的按钮权限 |
| 新增新闻来源 | 无需写代码：`heron_news_source` 数据 + `heron.news.collection.allowed-hosts` 加主机名 | `heron.news.collection.enabled=true` 才会装配定时采集 |
| 新增数据源适配器 | 实现 `DatasetAdapter`（唯一 `sourceKey`，位于 `video.evidence.dataset`）；在 `DatasetFetchService` 构造器注册一个实例；新数据源行用新 `db/migration` 迁移写入 | `sourceKey` 重复会在启动时 `toUnmodifiableMap` 直接抛异常 |
| 新增发布出口 | 实现 `IPublishAdapter`（`distribution.publish`），加 `@ConditionalOnProperty(prefix="heron.publish", name="adapter", havingValue="<新值>")` | 配置里同时只能命中一个实现 |
| 新增业务线 | `ProductionBizType` 加枚举（`domain.enums`）、`heron_production_lane` 加行（新迁移）、写 `IProductionDomain` + `IProductionPipeline` 实现（放对应线包）并在 `app.config.HeronProductionConfiguration` 注册 Bean | Bean 名硬约定；选线逻辑散在 `ProductionRunner`、`DagRunWorker`、`ProductionServiceImpl`、`ProductionExecutionServiceImpl` 四处，都要加分支 |
| 新增前端页面 | `views/heron/<页面>/index.vue`、`api/heron/<域>/index.ts` + `types.ts`、菜单 SQL | 不写菜单 SQL 页面进不去（动态路由） |
| 调整流水线阶段 | 视频线阶段在 `video.pipeline`（`VibeStageOrchestrator` 调 `beginStage` 与百分比）；文章线在 `article.pipeline` | 阶段名会进 `heron_task_step`，前端进度依赖它 |
| 打开某条线 | `heron-production.yml` 或部署侧环境变量里的 `*-enabled` 开关 | 开关是 Bean 装配条件，改了要重启，不是热生效 |
| 换模型 | `sys_config` 三键（优先）或 `HERON_MODEL_*` 环境变量 | `base-url` 不含 `/chat/completions` |

---

## 11. 测试与验证

### 11.1 后端

- 位置：`ruoyi-modules/ruoyi-heron/src/test/java`，共 56 个测试类；夹具在 `src/test/resources/news-feeds`（RSS/Atom/XXE）与 `process-fixtures`。
- 默认排除组由 `pom.xml` 控制：`heron.test.excludedGroups = exclude,mysql,render`。即默认**不跑**标了 `@Tag("exclude")`、`mysql`、`render` 的用例（需要真库或渲染环境）。

```bash
# 默认（跳过 exclude/mysql/render）
./mvnw -pl ruoyi-modules/ruoyi-heron test

# 全量（含 render/mysql，需对应环境；未实测）
./mvnw -pl ruoyi-modules/ruoyi-heron test -Dheron.test.excludedGroups=
```

测试覆盖重点：流水线阶段与闸门（`VideoProductionPipelineTest`、`DirectorPipelineTest`、`NewsProductionPipelineRenderTest`、`NewsProductionPipelineSoundIntegrationTest`、`DataBoardPipelineRenderTest`，标了 `render` 需渲染环境）、数据集契约与适配器（`Dataset*Test`）、发布出口（`DouyinCliPublishAdapterTest`）、模型客户端（`ModelClientTest`）、菜单与表结构（`HeronMenuSeedTest`、`ProductionSchemaTest`）。测试类里仍大量保留 `News*` 前缀（历史命名），对应的是当前视频线包。

### 11.2 前端

```bash
cd heron-ui
pnpm lint                                        # oxlint src
pnpm fmt                                         # oxfmt .
pnpm exec vitest run --config vitest.heron.config.ts
pnpm build                                       # vite build --mode production
```

`vitest.heron.config.ts` 只收集 `src/**/heron/**/*.test.ts`（当前有 `views/heron/production/task-state.test.ts`）。`package.json` 里没有 `test` 脚本，必须显式带 `--config`。

### 11.3 验收提醒

- 后端单测通过 ≠ 功能可用：流水线依赖外部命令（Node/ffmpeg/hyperframes），这些在 CI 里通常没有。
- 前端改动要在浏览器里实际走一遍：登录 → 菜单 → 页面；只跑 lint/build 不能证明交互正确。

---

## 12. 文档索引

| 文档 | 内容 |
| --- | --- |
| [**docs/plans/README.md**](docs/plans/README.md) | **plans 唯一的现行入口**：按 9 个主题列出主入口与补充文档；`done/` 为已完成历史，`obsolete/` 为已作废 |
| [业务规格](docs/plans/2026-10-29-heron-business-spec.md) | 角色、业务流程、验收口径（**业务规则的唯一来源**） |
| [单线业务设计](docs/plans/2026-12-02-vibe-single-line-business-design.md) / [术语对齐](docs/plans/2026-12-02-vibe-terminology-and-model-alignment.md) | Vibe 单线与 kind/sourceType 术语 |
| [两线架构](docs/architecture/2026-12-11-two-line-architecture.md) | article / video 两线与共用 intake / kernel / distribution |
| [Dataset 契约](docs/plans/2026-11-10-dataset-contract.md) | 数据看板契约与产物格式 |
| [后端仓库指令](AGENTS.md) / [CLAUDE.md](CLAUDE.md) | 后端编码规范与验证要求 |
| [前端仓库指令](../heron-ui/AGENTS.md) / [CLAUDE.md](../heron-ui/CLAUDE.md) | 前端规范与组件约定 |
| [产品定义](../heron-ui/PRODUCT.md) | 用户、角色、产品目的与边界 |
| [UI 第二阶段报告](docs/2026-11-04-heron-ui-phase2-report.md) | 「静默工业」方向与改造结论 |
| 运行时契约 md | `ruoyi-modules/ruoyi-heron/src/main/resources/heron/`、`prompt/`、`director/` 下的写稿与渲染契约 |

历史实现设计（生产底座、状态机）已归档：[实现设计](docs/plans/done/2026-11-03-heron-implementation-design.md)、[双线需求](docs/plans/done/2026-11-02-heron-two-line-requirements.md)。

---

## 维护约定

- 只写**代码组织**；业务规则变化改 plans 里的文档，不在这里复述。
- 改动落点变了，同步更新第 10 节；开关/配置键变了，同步更新第 8 节。
- 本文夹带的本机绝对路径（8.2）换机器时必须改。
