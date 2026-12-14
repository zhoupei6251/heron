# Heron 包结构与依赖规则

> 状态：2026-12-03 已按“模块化单体、按业务域分包”完成第一轮迁移。
> 适用模块：`ruoyi-modules/ruoyi-heron`。
> 与 `ruoyi-demo` 的关系：`ruoyi-demo` 是 RuoYi 的按层示例；Heron 是业务模块，采用按域分包，域内再分层。

## 1. 目标

Heron 有 500 多个 Java 文件、6 万多行，包含执行内核、内容生产、导演渲染、审片、发布多条业务线。
继续使用单个 `controller / service.impl / mapper` 扁平结构，类会全部堆在同一层，依赖方向无法约束。

本结构要解决三件事：

1. **业务边界可见**：内核、内容、工作室、分发各自成域，不靠包名猜测。
2. **依赖方向可控**：`domain` 是叶子，`app` 是入口；业务域不反向依赖入口和实现。
3. **可逐步治理**：先按域收口，再用 ArchUnit/Modulith 把规则变成测试，而不是一次性重写。

## 2. 目录

```text
org.dromara.heron
├── api                 # 跨模块用例接口（原 service 接口）
│   └── contract        # 稳定契约与轻量参数对象
├── app                 # 入站适配：HTTP、启动装配、运行期守卫
│   ├── config
│   └── controller
├── config              # 共享 @ConfigurationProperties
│   └── properties
├── domain              # 共享模型：实体、BO/VO、枚举、异常
│   ├── bo
│   ├── enums
│   ├── exception
│   └── vo
├── kernel              # 执行内核：Run/Task/Attempt/Event、租约、恢复、成本、产物、资产
│   ├── observability   # Micrometer 指标出口
│   ├── run             # Run 终态与恢复入口
│   └── support         # 进程、用量、产物、运行时身份
├── persistence         # MyBatis Mapper
│   └── mapper
├── content             # 内容生产域
│   ├── article
│   ├── dataset
│   ├── knowledge
│   ├── research
│   │   └── agentscope
│   ├── source
│   └── trend
├── studio              # 工作室域
│   ├── production      # 导演、分镜、舞台、渲染、新闻生产
│   ├── quality         # 客观检查与视觉审稿
│   └── media           # 媒体资产
└── distribution        # 分发域
    └── publish
```

## 3. 依赖规则

### 3.1 允许方向

| 起点 | 允许依赖 | 说明 |
|---|---|---|
| `domain` | 仅 JDK / 基础公共库 | 依赖图的叶子，不能依赖任何 Heron 包 |
| `config` | `domain` | 只做配置绑定 |
| `persistence` | `domain` | Mapper 只映射领域模型 |
| `api` | `domain` | 接口签名只暴露领域类型 |
| `kernel` | `domain`、`api`、`config`、`persistence`、`kernel.*` | 不依赖 `studio/content/distribution/app` 的实现 |
| `content` | `domain`、`api`、`config`、`kernel`、`persistence`、`content.*` | 不依赖 `app` |
| `studio` | `domain`、`api`、`config`、`kernel`、`persistence`、`studio.*` | 过渡期允许依赖 `content` 的公开能力 |
| `distribution` | `domain`、`api`、`config`、`kernel`、`persistence`、`distribution.*` | 发布适配器不反向依赖工作室内部实现 |
| `app` | 全部 | 只做入站适配，业务域不得反向依赖 |

### 3.2 禁止方向

- `domain` 不得 import `api/app/kernel/content/studio/distribution/persistence`。
- `app` 之外的任何包不得 import `app.*`。
- `kernel` 不得 import `studio.*`、`content.*`、`distribution.*`。
- `distribution` 不得 import `studio.*`、`content.*`。
- 业务域不得把 Mapper 暴露到 `api` 或 `app`；Mapper 只在实现层使用。
- 控制器不得直接调用 Mapper，也不得写业务规则。

### 3.3 当前已知债务

以下依赖是历史实现留下的，迁移完成前不假装它们不存在：

| 债务 | 例子 | 处理方向 |
|---|---|---|
| `content -> studio` | 数据集/知识包直接调用导演与媒体实现 | 抽 `api` 的渲染/资产接口，工作室实现接口 |
| `studio -> distribution` | `NewsWorkServiceImpl` 直接装配发布适配器 | 发布编排上移到 `distribution`，工作室只发事件/调接口 |
| `api -> content.research` | `IResearchAgent` 引用 AgentScope 研究类型 | 把研究契约下沉到 `api.contract` 或 `domain` |
| `studio.production` 仍然过大 | `CreativeScenes`、`NewsWorkServiceImpl` 等 50+ 文件同包 | 下一步按 `production/director`、`production/render`、`production/news` 再分 |

这些债务不阻塞本次结构落地，但新代码不得继续扩大。

## 4. 命名规范

### 4.1 包名

- 全小写，不使用下划线、复数、缩写堆叠。
- 业务域用单数业务名词：`content`、`studio`、`distribution`、`kernel`。
- 子包用能力名，不用技术层重复：`content.article` 而不是 `content.article.service`。
- 包名表达“是什么”，不表达“怎么实现”。

### 4.2 类名后缀

| 后缀 | 用途 | 例子 |
|---|---|---|
| `Controller` | HTTP 入站 | `ProductionRunController` |
| `Service` / `ServiceImpl` | 用例接口与实现 | `IVideoWorkService` / `VideoWorkServiceImpl` |
| `Mapper` | MyBatis 映射 | `HeronRunTaskMapper` |
| `Repository` | 领域仓储（新增时优先） | `RunRepository` |
| `Scheduler` / `Worker` / `Runner` | 后台调度与执行 | `RunRecoveryScheduler`、`DagRunWorker` |
| `Guard` / `Policy` / `Gate` | 规则与准入 | `HeronPublishGuard`、`ProductionGates` |
| `Properties` | 配置绑定 | `HeronProductionProperties` |
| `Bo` / `Vo` | 入参 / 出参 | `ProductionFailureBo`、`ProductionRunVo` |
| `Contract` / `Spec` | 稳定契约 / 规格 | `CreativeContracts`、`CreativeSceneSpec` |
| `Check` / `Report` | 可测量检查与报告 | `ObjectiveVisualChecks`、`QualityReport` |

### 4.3 方法命名

- 查询：`get` / `find` / `query` / `list`，返回空集合用 `list`，返回可空单值用 `find`。
- 写入：`create` / `save` / `update` / `delete`，状态迁移用业务动词：`succeed`、`fail`、`cancel`、`recover`。
- 判断：`is` / `has` / `can` / `needs`，不要用 `check` 返回布尔。
- 转换：`toXxx` / `fromXxx`，不要在 `get` 里做重计算。

## 5. 放置判定

新增一个类时，按顺序问：

1. 它是 HTTP/启动装配吗？→ `app`。
2. 它是跨模块用例接口吗？→ `api`。
3. 它是实体、BO/VO、枚举、异常或稳定契约吗？→ `domain`。
4. 它是 Run/Task/Attempt/Event、租约、恢复、成本、产物、资产，或跨域的定时任务注册吗？→ `kernel`。
5. 它是选题、来源、研究、数据集、知识包、图文、趋势吗？→ `content`。
6. 它是导演、分镜、渲染、审片、媒体资产吗？→ `studio`。
7. 它是平台发布、回执、平台指标吗？→ `distribution`。
8. 它是 MyBatis 映射吗？→ `persistence.mapper`。

## 6. 迁移记录

本轮由按层结构迁移为按域结构，主要映射：

```text
controller                         -> app.controller
config                             -> app.config
config.properties                  -> config.properties
mapper                             -> persistence.mapper
service                            -> api
enums                              -> domain.enums
exception                          -> domain.exception
service.impl.shared.production     -> studio.production
service.impl.shared.quality        -> studio.quality
service.impl.shared.media          -> studio.media
service.impl.shared.support        -> kernel.support
service.impl.shared.publish        -> distribution.publish
service.impl.shared.research       -> content.research
service.impl.shared.source         -> content.source
service.impl.article               -> content.article
service.impl.dataset               -> content.dataset
service.impl.knowledge             -> content.knowledge
service.impl.trend                 -> content.trend
agentscope                         -> content.research.agentscope
```

`RunCompletionService`、`RunFailureService`、`RunRecoveryScheduler`、`ProductionRecoveryService`
已从 `studio.production` 进一步收口到 `kernel.run`。

`HeronScheduleRegistry`、`HeronScheduleProperties` 放在 `kernel.schedule`：部署级定时任务的注册、
异常兜底与关停是横切能力，任务体仍留在各自业务包（`content.*` / `studio.*` / `distribution.*`）。
各包只调用 `schedule.fixedDelay(...)` / `schedule.cron(...)`，不再直接向线程池提交周期任务。

### 6.1 迁移后的实际体量

| 包 | 文件数 | 行数 | 说明 |
|---|---:|---:|---|
| `api` | 36 | 1,868 | 用例接口与稳定契约 |
| `app` | 32 | 3,246 | HTTP、装配、运行期守卫 |
| `config` | 5 | 242 | 配置绑定 |
| `content` | 122 | 20,378 | 选题、来源、研究、数据集、知识包、图文、趋势 |
| `distribution` | 10 | 1,115 | 发布适配、库存、调度 |
| `domain` | 176 | 7,719 | 共享实体、BO/VO、枚举、异常 |
| `kernel` | 22 | 2,712 | Run 终态、恢复、成本、产物、指标 |
| `persistence` | 44 | 956 | MyBatis Mapper |
| `studio` | 77 | 21,552 | 导演、分镜、渲染、审片、媒体 |

`studio.production` 仍是最大单包（约 52 个类）。它是下一步拆分对象，不是“已治理完成”的状态。

## 7. 测试包规则

- 测试包与被测类同包，保留 package-private 访问能力。
- 跨域集成测试放 `org.dromara.heron.integration`（迁移中），不要塞进 `api.impl`。
- 测试夹具放 `org.dromara.heron.support`，不进入生产包。
- 新增 ArchUnit 规则后，包边界破坏应让测试失败，而不是只写在文档里。

## 8. 后续动作

1. 把 `studio.production` 再拆为 `production/director`、`production/render`、`production/news`、`production/asset`。
2. ~~用 ArchUnit 固化第 3 节规则~~：`PackageBoundaryTest` 已固化 6 条边界；已知债务暂不纳入规则，避免长期红灯。
3. 把 `content -> studio`、`studio -> distribution` 改为 `api` 接口调用。
4. 把 `IResearchAgent` 的研究类型下沉到 `api.contract`。
5. 所有新代码按本文件放置；代码评审先看依赖方向，再看实现。
6. 任何文件移动后必须同时改 `package` 声明；`PackageDeclarationTest` 会把“目录已搬、包名没改”直接打红。
