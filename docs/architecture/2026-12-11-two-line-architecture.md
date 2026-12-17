# Heron 两条业务线目标架构与迁移方案

> 状态：2026-12-11 草案，待确认后分阶段执行。
> 承接：[2026-12-03 包结构与依赖规则](2026-12-03-package-structure.md)（按域分包第一轮）、[Vibe 单线业务设计](../plans/2026-12-02-vibe-single-line-business-design.md)、[热点图文线运营](../plans/2026-12-03-hot-article-auto-toutiao-operations.md)。
> 本文替代 2026-12-03 文档 §3.3「已知债务」的处理方向；该文档其余规则（命名后缀、方法命名、测试包规则）继续有效。

## 1. 结论

Heron 只有两条业务线，代码顶层就按这两条线分：

| 线 | 产品 | 成果（线的唯一交付物） | 出口 |
|---|---|---|---|
| **A · article** | 热点图文 | 通过质量闸、事实账本全部核实、带配图授权的**冻结稿件包**（bundle sha256） | 头条（沙箱 / 真实） |
| **B · video** | Vibe 知识视频 | 制作单 → 开场试片 → 整片，达到 `PUBLISH_ELIGIBLE` 的**成片版本** | 抖音 / YouTube（沙箱 / 真实） |

两条线共用三样东西，且只共用这三样：**上游取材**（来源、选题、趋势、研究）、**执行内核**（Run/Task/DAG/租约/恢复/产物）、**分发出口**（账号、租约、库存、对账、平台适配器）。

2026-12-03 的第一轮按「content / studio / distribution」分，是按**工序**分，不是按**业务线**分。结果是一条线散在多个顶层包里，而两条线的类又混在同一个包里。第二轮改成「按线分，线内按能力分」。

## 2. 现状诊断（2026-12-11 实测）

规模：`ruoyi-heron` 主代码约 5.3 万行；前端 `views/heron` 约 1.2 万行。基线 `compile` 通过。

### 2.1 一条线散在多处

图文线（A）的代码分布：

- `content.article`、`content.article.application`、`content.article.v2`
- `content.publish.toutiao`、`content.publish.account`（发布适配器放在了 content，而不在 distribution）
- `studio.production.ArticleWorkServiceImpl`（图文用例放进了视频工作室）
- `app.controller` 里 10 个 `Article*Controller` 与视频线控制器平铺

### 2.2 两条线混在一个包里

- `studio.production`：56 个类、1.8 万行，同时装着视频导演、视频新闻管线、通用 DAG 执行器（`DagRunWorker`、`ProductionRunner`）和图文用例。
- `content.article.NewsModelScriptAuthor` 是视频线的稿件作者，却放在图文包。
- `content.research.agentscope` 里混着视频专用的 `ShotDirectorAgent`、`ShotRenderTools`。

### 2.3 依赖方向（import 去重计数）

| 方向 | 数量 | 判定 |
|---|---:|---|
| studio → content | 37 | 视频线依赖上游取材，属正常；但混着对 `content.article` 的依赖 |
| content → studio | 8 | 违规：数据集/知识包/图文调用导演与媒体实现 |
| studio → distribution | 7 | 应收口到分发 api |
| kernel → studio | 1 | 违规：内核反向依赖工作室 |
| api → content | 1 | 违规：`IResearchAgent` 暴露 AgentScope 类型 |

根因：数据集、知识包本质是**视频线的证据来源**，却被放在共享的 content 里，于是「内容 → 导演」只能跨域。按线分以后这些依赖会变成线内依赖，大部分会自然消失。

### 2.4 命名

| 问题 | 例子 | 后果 |
|---|---|---|
| 版本号进了包名和类名 | `content.article.v2`、`ArticleV3Pipeline`、`ArticleV3StageService`、`ArticleV2Gate`、`ArticleV2Properties` | 实测 V3 是在用的管线，v2 是 V3 在用的**事实账本子系统**，并不是旧版。名字让人误以为可以删掉 |
| `News` 一词两义 | `NewsSourceFetcher`（新闻来源） vs `NewsWorkServiceImpl` / `NewsProductionPipeline` / `NewsAutoService`（视频线） | 读代码要靠上下文猜是哪条线 |
| `application` 子包语义模糊 | `content.article.application` 15 个后台用例服务 | 和 2026-12-03 规则「子包用能力名」冲突 |
| 接口前缀不统一 | `api` 里 `I*` 与 `AutoPauseStore`、`NewsScriptAuthor`、`ProductionStageReporter` 并存 | — |

### 2.5 超大类（> 1000 行）

`ArticleAutoContent` 2366、`CreativeScenes` 1489、`domain.CreativeContracts` 1483、`NewsAutoService` 1238、`NewsWorkServiceImpl` 1217、`ArticleV3StageService` 1138、`NewsProductionPipeline` 1066、`NewsProductionDomain` 1037、`VibeStageOrchestrator` 1020。前端 `news/work/studio.vue` 2079 行。

## 3. 目标结构（后端）

```text
org.dromara.heron
├── app                     # 入站适配，按线分子包
│   ├── config
│   └── controller
│       ├── article          # Article*Controller
│       ├── video            # NewsWork/VideoProject/Production/ReferenceCard/TrendVideo…
│       ├── intake           # NewsSource/NewsCandidate/Topic/ResearchTask/DataSource/DataOpportunity…
│       ├── distribution     # PublishInventory…
│       └── ops              # Health/RunTask/Artifact/Asset/ExceptionHandler
├── api                     # 跨线用例接口与稳定契约（不变）
├── domain                  # 实体/BO/VO/枚举（保持 RuoYi 分层，不按线拆）
├── persistence.mapper      # Mapper（不动，XML namespace 不动）
├── config.properties       # 配置绑定（类可改名，yaml 前缀不改）
├── kernel                  # 执行内核
│   ├── execution            # ← DagRunWorker、ProductionRunner、ProductionWorkerExecutor、RunTaskServiceImpl、
│   │                        #    ProductionExecutionServiceImpl、ProductionServiceImpl、ProductionCapabilityService、
│   │                        #    ProductionExecutorStatusReporter、ProductionNotificationService
│   ├── artifact             # ← ArtifactCatalogServiceImpl、AssetServiceImpl、RunAssetCatalogService、RunAssetResolver、
│   │                        #    ProductionCleanupService、ProductionArtifactCleanupRunner、ProductionArtifactService
│   ├── run / schedule / observability / support   # 现有
│   ├── visual               # 共享程序化绘图：VisualRenderer/VisualGate/VisualSpecs/VisualThemes（契约在 domain.visual）
├── intake                  # 两线共用的上游取材
│   ├── source               # ← content.source + FrozenArticleService（改名 FrozenSourceBodyService）
│   ├── topic                # ← content.topic
│   ├── research             # ← content.research（不含视频专用 agent/tool）
│   ├── strategy             # ← content.strategy
│   └── profile              # ← content.profile
├── article                 # 线 A：热点图文
│   ├── pipeline             # ArticleV3Pipeline→ArticlePipeline、ArticleV3StageService→ArticleStageService、
│   │                        # ArticleV3RunService→ArticleRunService、ArticleProductionDomain
│   ├── writing              # ArticleAutoContent 拆分后的 规划/起稿/修稿/审稿、ArticleMarkdown、ArticleSourceCorpus
│   ├── claim                # ← content.article.v2：ArticleV2Compiler→ArticleClaimCompiler、ArticleV2Gate→ArticleClaimGate、
│   │                        #    ArticleV2AuditService→ArticleClaimAuditService，其余（ClaimLedger 等）原名
│   ├── quality              # ArticleQualityGate、ArticleFormatProfile、ArticleFormatSelector
│   ├── image                # ArticleImages、ArticleImageSources
│   ├── auto                 # ArticleAutoRunner、ArticleSandboxService、ArticleSandboxPublisher、ArticleBundleService、ArticleEvidenceStorage
│   ├── workbench            # ← content.article.application + studio.production.ArticleWorkServiceImpl
│   └── publish              # 头条准入（ArticlePublishService、ArticlePublishAdmissionService）
├── video                   # 线 B：Vibe知识视频
│   ├── evidence             # ← content.dataset、content.knowledge、content.trend（证据来源 = kind/sourceType）
│   ├── script               # ← NewsModelScriptAuthor（改名 VideoScriptModelAuthor）、StoryRewriter
│   ├── director             # CreativeDirector、CreativeScenes、CreativeSceneCompiler、CreativeTimeline、TreatmentDirector、
│   │                        # DirectorPipeline、DirectorVisualRework、CreativeReview、CreativeBeatCheck、BeatAnalysis、
│   │                        # AttentionContract、ProfileRegistry、BoundAsset、ShotDirectorAgent、ShotRenderTools
│   ├── pipeline             # News*Stage→Video*Stage、NewsProductionPipeline→VideoProductionPipeline、
│   │                        # NewsProductionDomain→VideoProductionDomain、VibeStageOrchestrator、VideoLanePipelines、
│   │                        # ProductionGates、RepairBudget、DeliveryFiles、NewsDeliveryOrchestrator→VideoDeliveryOrchestrator
│   ├── auto                 # NewsAutoService→VideoAutoService、NewsAutoRunner→VideoAutoRunner、NewsCleanupRunner→VideoCleanupRunner
│   ├── workbench            # NewsWorkServiceImpl→VideoWorkServiceImpl、VideoProjectServiceImpl、FrozenContextService、
│   │                        # ReferenceCardService、ReferenceCardManagementService
│   ├── quality              # ← studio.quality
│   └── media                # ← studio.media
└── distribution            # 分发出口（与线无关）
    ├── account              # ← content.publish.account
    ├── lease                # ← content.publish（PublishLeaseService、PublisherCapabilityProbe）
    ├── inventory            # PublishInventoryService、PublishInventorySync、PublishCuratorService、PublishReconciler、PublishScheduler、NewsPublishAttempts
    └── adapter
        ├── toutiao          # ← content.publish.toutiao：ToutiaoPublisher、PublishDispatcher、PublishDispatcherScheduler
        ├── douyin           # DouyinCliPublishAdapter
        ├── youtube          # YouTubePublishAdapter
        └── sandbox          # SandboxPublishAdapter
```

「两线都用 → intake / kernel / distribution；只有一线用 → 放进那条线」。迁移时每个类按实测引用决定，不按名字猜。

### 3.1 依赖规则（写进 ArchUnit）

| 起点 | 允许依赖 | 禁止 |
|---|---|---|
| `domain` | JDK、公共库 | 任何 heron 包 |
| `persistence` / `config` / `api` | `domain` | 业务包 |
| `kernel` | `domain`、`api`、`config`、`persistence` | `intake`、`article`、`video`、`distribution`、`app` |
| `distribution` | 上述 + `kernel` | `intake`、`article`、`video` |
| `intake` | 上述 + `kernel` | `article`、`video`、`distribution` |
| `article` | 上述 + `intake`、`distribution` | **`video`** |
| `video` | 上述 + `intake`、`distribution` | **`article`** |
| `app` | 全部 | 被任何包依赖；controller 不碰 mapper |

两条线之间**互不依赖**是本轮的硬规则。线需要共享的东西，下沉到 `intake` 或 `kernel`。

2026-12-17 P3 已落 P3a–P3d（未提交，对照实验未运行）：共享程序化视觉的纯契约（`VisualKind`/`VisualRoute`/`VisualDatum`/`VisualSpec`/`VisualProvenance`/`VisualRenderResult`）放在 `domain.visual`（满足 `domain` 叶子包边界），服务 `kernel.visual`（渲染调用、统一质量闸、主题与校验、溯源）与 Node 模板/渲染脚本 `data/tools/visual` 由图文线与视频线按路由共用、互不依赖；生图默认链新增 `illustration-min-quality-score` 准入门槛。详见 [P3 共享程序化绘图与按需生图路由设计](../plans/2026-12-17-p3-shared-visual-drawing-design.md)。

内核调度线的管线时不认识具体类：`DagRunWorker` / `ProductionRunner` 通过注入 `List<IProductionPipeline>`（`api` 已有该接口）按 `bizType` 选择管线。这是消除 `kernel → studio` 和执行器对 `ArticleV3Pipeline` 硬引用的唯一改动，属于 L2 复用。

## 4. 命名规范（在 2026-12-03 §4 基础上增补）

1. **版本号不进包名和类名。** 新旧并存靠 git 和 Flyway；要并存两套实现时用能力名区分（`ArticleClaimCompiler`），不用 `V2/V3`。
2. **`News` 只指新闻来源。** 视频线一律用 `Video*`（技术名）或 `Vibe*`（产品名）；图文线一律用 `Article*`。
3. **线内子包用能力名**：`pipeline`、`writing`、`claim`、`director`、`evidence`、`workbench`、`auto`、`publish`。不用 `application`、`service`、`impl`、`common`、`util`。
4. **`api` 接口统一 `I` 前缀**（与 RuoYi 一致）：`AutoPauseStore`→`IAutoPauseStore`，`NewsScriptAuthor`→`IVideoScriptAuthor`，`ProductionStageReporter`→`IProductionStageReporter`。
5. **不改的名字**：表名、实体类名（`Heron*`）、Mapper、XML namespace、HTTP 路径、权限字符串、yaml 前缀、Flyway 文件名。改这些会波及数据库、生产配置和前端，收益不抵风险；实体改名另立项。
6. **Properties 类改名不改前缀**：`ArticleV2Properties`→`ArticleClaimProperties`，`@ConfigurationProperties` 的 prefix 原样保留。

## 5. 超大类拆分原则

- 只在搬家完成、测试全绿之后拆，不和搬家混在同一个提交。
- 按**阶段/职责**拆，不按「工具方法」拆：例如 `ArticleAutoContent` 先读出它的职责段（规划、起稿、修稿、审稿、格式化），每段一个类，原类保留为门面直到调用方迁完。
- `domain.CreativeContracts`（1483 行）是契约集合，按契约拆成独立 record 文件放进 `domain.creative`，不改字段。
- 前端 `news/work/studio.vue` 按面板拆成同目录组件（版本面板已有先例 `CreativeVersionPanel.vue`）。

## 6. 前端结构

```text
src/views/heron/
├── article/        # 已成型：work、studio、publish、analytics、eval
├── video/          # ← news/work、project、production、review、referenceCard、editorial、decision
├── intake/         # ← news/source、news/topic、topic/radar、research
├── asset/          # dataset、library、media（不动）
├── publish/        # 分发库存（不动）
├── analytics/      # 跨线看板（不动）
└── shared/         # ← heron-text.ts、heron-time.ts、news/publish-state.ts、PublishAttemptReview.vue
```

- `src/api/heron/*` 按后端 `@RequestMapping` 一一对应，HTTP 路径不改，所以 **api 目录本轮不动**。
- 菜单的 `component` 存在 `sys_menu` 表里，移动 views 必须配一条 Flyway 迁移更新 `sys_menu.component`，与前端移动同一批上线。
- 目录名沿用 plus-ui 的 camelCase（`referenceCard`），不混用 kebab-case。
- 前端仓库根目录的临时件已处理（2026-12-14）：`__heron-reference-card-preview.*` 已删除，`.vitest/` 已加入 `.gitignore`。

## 7. 两条线的成果与闸（各自能独立产出好结果）

每条线固定为「输入 → 闸 → 成果 → 反馈」，失败必须能回答：哪条闸 + 哪段输入 + 为什么拒。

| | 线 A · article | 线 B · video |
|---|---|---|
| 输入 | 热点候选 + 冻结正文（intake） | 候选 / 人工题目 + 证据（intake + video.evidence） |
| 生产 | 规划 → 起稿 → 事实账本 → 修稿 → 格式档案审稿 → 配图 | 制作单 → 创意契约 → 开场 12s 试片 → 整片 → 审片 → 定点返工 |
| 闸 | 账本全核、格式档案、配图授权、篇幅口径 | 制作单证据闸、开场审片、整片客观检查 + 视觉审稿、响度 |
| 成果 | 冻结稿件包（sha256） | `PUBLISH_ELIGIBLE` 成片版本 |
| 出口 | distribution.adapter.toutiao | distribution.adapter.douyin / youtube |
| 反馈 | `ArticleMetricService` → 格式/提示词评测 | `NewsMetricService` → 策略、趋势学习 |
| 评测基线 | `prompt-golden` + 文章评测页 | [golden-video-benchmark](golden-video-benchmark.md) |

## 8. 分阶段执行与出口判据

每阶段一个分支、一组提交，阶段之间可停。每阶段出口都要求：`mvn -pl ruoyi-admin -am package` 通过、模块测试全绿、ArchUnit 规则收紧一档。

| 阶段 | 内容 | 行为变化 | 出口判据 |
|---|---|---|---|
| **P0 准备** | 提交当前未提交改动；记录测试基线 | 无 | 工作区干净、测试数与失败数有记录 |
| **P1 搬家与改名** | 按 §3 移动包、按 §4 改类名；控制器按线分子包 | 无（纯移动，URL/权限/表不变） | 编译 + 测试与 P0 一致；`PackageDeclarationTest` 通过 |
| **P2 依赖倒置** | 内核按 `List<IProductionPipeline>` 调度；`IResearchAgent` 契约下沉；线间依赖清零 | 无 | ArchUnit §3.1 全部规则启用，无豁免 |
| **P3 拆超大类** | §5 所列，逐个提交 | 无 | 单类 ≤ 800 行（门面除外），测试一致 |
| **P4 前端** | §6 移动 + `sys_menu` Flyway 迁移 + 拆 `studio.vue` | 菜单路径变化 | `pnpm build`、`vitest` 通过，菜单可点开 |
| **P5 文档** | `docs/plans` 90+ 份按「现行 / 已完成 / 作废」归档；更新 CLAUDE.md、CODE_WIKI.md 的目录说明 | 无 | 每个现行设计有唯一入口 |

> 执行状态（2026-12-14，P0–P5 集成分支 `refactor/two-line-p1`）：§3.1 规则已在 `PackageBoundaryTest` 全部启用、**无豁免**；模块 `mvn test` **1787** 个用例，0 失败 / 8 跳过；`mvn -pl ruoyi-admin -am package -DskipTests` **通过**。
>
> - **P2（已完成）**：内核调度、线间依赖清零、契约下沉见上版记录；`IProductionStageExecutor` + legacy `IProductionPipeline` 双入口保留。
> - **P1 收尾**：34 个 `@RestController` 迁入 `app.controller.{article,video,intake,distribution,ops}`，URL / `@SaCheckPermission` / `@Log` 与基线三清单 diff 一致；ArchUnit 控制器互斥规则 +2。
> - **P3 拆超大类**：`ArticleAutoContent` 2369→415（`ArticlePlanner`/`Drafter`/`Auditor`/`Repairer`/`Visuals`/`Prompts`/`ModelCall`）；`ArticleStageService` 1142→116（`ArticleStageNodes`/`Support`/`Freeze`）；视频侧 `VideoProduction*`、`VibeStageOrchestrator`、`CreativeContracts`→`domain.creative.*`、`VideoAutoService`/`VideoWorkServiceImpl`/`RunTaskServiceImpl` 已按阶段拆分。**扫描** `ruoyi-heron/src/main/java` 无单类 &gt;800 行（门面与子阶段类均 ≤800）。
> - **P4 前端**：`heron-ui` 分支 `dev` 已合并 `refactor/two-line-p4`（`video/`、`intake/`、`shared/` 目录重组；`studio.vue` 拆面板）；Flyway `V20261214035439190__heron_menu_component_by_line.sql` 已入后端主线（**需与前端同批上线**）。
> - **P5 文档**：`docs/plans` 归档 + `docs/plans/README.md`、`script/check-markdown-links.py`；`CLAUDE.md` / `CODE_WIKI.md` 已更新。链接：2026-12-14 修复 142 处，已入库 Markdown 的相对链接 0 处失效；收录的上游副本、兄弟仓库路径由脚本跳过。
> - **P4 已定（2026-12-14，用户确认）**：① 参考卡预览夹具删除（未入库、无引用）。② `asset/template`（菜单 2080–2081）与 `proto`（2100–2110）不补页：两组菜单与角色授权已由 `V20261126070733088`、`V20261125051922644` 删除，无需新迁移；`V20261214035439190` 末尾「留给后续确认」的注释已过时，但迁移已入主线，为免校验和不一致不改其内容；`script/sql/heron/004-menu.sql` 是基线历史脚本，不改。③ 上线顺序：前端 dist 与 `ruoyi-admin`（启动时执行 `V20261214035439190`）在同一窗口发布，先前端后后端；发布后重新登录刷新路由，抽测原 `news/*` 入口（视频工作台、选题、来源、参考卡）；回滚时两端一起回退。
> - **改名**：`content`→`intake`（P1）；视频线实现类改为 `Video*`；`api` 接口 `INewsWorkService`→`IVideoWorkService`、`NewsScriptAuthor`→`IVideoScriptAuthor`、`AutoPauseStore`→`IAutoPauseStore`、`ProductionStageReporter`→`IProductionStageReporter`（2026-12-14，§4 第 4 条已全部完成）。`domain.bo` / `domain.vo` 的视频线 14 个类型同日改为 `Video*`（`NewsDraftBo`→`VideoDraftBo`、`NewsWorkVo`→`VideoWorkVo`、`NewsVideoVersionVo`→`VideoVersionVo` 等，§4 第 2 条）；保留 `News` 的 12 个类型均为新闻来源/取材（`NewsSource*`、`NewsCandidate*`、`NewsMetric*`、`NewsNow*`、`NewsSuggestionVo`、`NewsPerformanceInsightVo`）。实体、Mapper、表名按 §4 第 5 条不改，VO 与实体不再同名（如 `VideoWorkVo` ↔ `HeronNewsWork`）。

## 9. 参考

- [Spring Modulith](https://github.com/spring-projects/spring-modulith)：顶层包即模块、模块间只走公开 API 或事件、`ApplicationModules.verify()` 验证依赖。本方案的「两线互不依赖」可在 P2 之后直接用它验证，替代手写 ArchUnit。
- [ddd-by-examples/library](https://github.com/ddd-by-examples/library)：按业务能力分包、包内再分层的实际样例。
- 仓库内：`docs/reference/agentscope`（研究与导演 Agent）、`docs/reference/hyperframes`（渲染契约）、`docs/reference/article-viral-content-playbook.md`（图文写法）、`docs/plans/2026-11-25-openmontage-borrowing-plan.md`（视频管线借鉴）。
