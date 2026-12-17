# Heron

Heron 是一套**单租户、自部署的内容生产工作台**。主线是 **Vibe 知识视频**：从人工题目或热榜候选出发，先核对证据，再做开场试片和整片。制作过程留下分镜、成片、审片结论和失败记录，发布默认由人确认。

## 一条 Vibe 视频怎么做

1. **定题、备证。** 从候选池选题，或直接给一个问题。制作单明确这期要讲清什么、依据是什么；关键证据不够，就不开拍。
2. **先做开场。** 导演根据证据决定怎么讲，再出分镜和开场试片。开场没过审，就先改开场，不继续渲染整片。
3. **续做整片。** 开场通过后自动制作剩余镜头。整片仍需过质量和合规检查；有成片不代表可以发布。
4. **确认交付。** 审片人按版本查看成片、联络表和质量报告。人工确认绑定到当前版本，重渲后需要重新确认。

Vibe 支持四种**证据来源**，不是四条产线：

| 证据来源 | 用什么支撑内容 |
| --- | --- |
| 文稿 | 文章原文、引用段落 |
| 数据 | 数据集快照、指标口径 |
| 趋势 | 同口径的时序变化与对比 |
| 知识包 | 条目、出处与可核查引用 |

例如，要讲「为什么出口额涨了，平均单价却跌了」，先找到同口径的数据，再用看板摆出反差、用动画拆解原因。看板和动画可以出现在同一条视频里，不改变它的证据来源。

**自动续做不等于自动发布。** 自动发布是单独的受控模式，默认关闭；启用时仍须逐源准入、通过其他检查，并能停止发布或下架。沙箱回执不是平台发布成功的凭证。

## 项目、生产记录和交付版本

**项目（Project）**保存选题和创作目标；**生产运行（Run）**记录一次执行并冻结当次输入；**阶段任务（Task）**记录从取证到出片的进度、产物和失败原因。一个项目可以多次运行，交付版本单独留存，不覆盖已经审过的成片。

开发环境的项目化流程将 Vibe Run 拆成 11 个有依赖关系的阶段。阶段失败时可以定位到哪项检查、哪段输入、为什么失败，并从失败位置重跑，不必从头再做。完整的 11 阶段成片仍待验收，生产默认不启用这套流程。

## 在研：热点图文

热点图文面向今日头条文章，与 Vibe 的「文稿证据」不是一回事。当前开发中的能力包括从热点候选建工作单、保存稿件版本、审稿、选图时核验来源和许可，以及打包并模拟提交。**沙箱只生成本地回执，不连接今日头条，也不自动发布。** [热点图文设计](docs/plans/2026-12-03-hot-article-toutiao-line-design.md)描述目标流程，不代表平台已接通。

## 本地快速开始

后端基于 RuoYi-Vue-Plus 6.1.0，使用 JDK 21、Spring Boot、MySQL 和 Redis。`ruoyi-admin` 是启动入口，Heron 业务在 `ruoyi-modules/ruoyi-heron`，前端在独立的 [heron-ui 仓库](https://github.com/zhoupei6251/heron-ui)。

### 1. 准备开发库和 Redis

需要 JDK 21、Maven 3.9+、MySQL 8（含 `mysql` 客户端）和 Redis。可用 Docker Compose 启动[开发隔离栈](script/docker/dev/docker-compose.dev-isolated.yml)，默认映射 MySQL `3307`、Redis `6380`。它只适合本地开发，不要对公网开放。

```powershell
docker compose -f script/docker/dev/docker-compose.dev-isolated.yml up -d
```

Compose 初始化的库叫 `heron`，开发配置连接 `heron_dev`。如果还没有开发库，在仓库根目录运行以下命令，**仅向空的 `heron_dev` 导入一次**基座 SQL。复用已有开发库时跳过初始化，先核对数据源与账号。

```powershell
mysql -h 127.0.0.1 -P 3307 -u root -p -e "CREATE DATABASE IF NOT EXISTS heron_dev CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;"
```

```powershell
mysql -h 127.0.0.1 -P 3307 -u root -p heron_dev -e "source script/sql/ry_vue.sql"
```

业务迁移由 Flyway 在启动时执行，不手动执行历史迁移。新增迁移见[项目开发约定](CLAUDE.md)，不要改已应用的迁移。

### 2. 启动后端

在仓库根目录的 `.env` 中设置 `HERON_PASSWORD`，与 Redis 口令一致；不要提交 `.env`。开发配置默认启用 JEV 判断服务，需要 `heron.jev.api-key`。仅做本地启动检查、没有 JEV 凭据时，可按下面的命令临时关闭 JEV：

```powershell
mvn -Pdev -pl ruoyi-admin -am package
```

```powershell
java -jar ruoyi-admin/target/heron.jar --heron.jev.enabled=false
```

后端默认监听 `http://localhost:8085`。数据源、Redis 和生产开关见[开发配置](ruoyi-admin/src/main/resources/application-dev.yml)。生产环境须单独配置 `SA_TOKEN_JWT_SECRET`，不能使用开发兜底值。

### 3. 启动前端，按需准备渲染

按 [Heron UI README](https://github.com/zhoupei6251/heron-ui#readme) 启动前端。开发代理默认将 `/dev-api` 转发到 `http://localhost:8085`。

如果要生成视频，还需要 Node.js 22+、FFmpeg、FFprobe，以及模型配置（系统参数 `heron.model.*`）。从后端仓库根目录安装 HyperFrames 依赖：

```powershell
npm --prefix data/tools ci
```

从后端仓库根目录启动应用，渲染路径才会按默认相对路径解析。若渲染报工具缺失，检查 Node.js 版本、FFmpeg / FFprobe 是否在 `PATH`，以及开发配置里的 HyperFrames 入口。生产部署另见[生产 Compose 参考](script/docker/prod/docker-compose.yml)和[环境变量模板](script/docker/prod/.env.example)。

## 扩展阅读

| 想了解 | 文档 |
| --- | --- |
| Vibe 的选题、证据与表达 | [Vibe 单线业务设计](docs/plans/2026-12-02-vibe-single-line-business-design.md) |
| 审片、发布与自动模式的规则 | [业务规格](docs/plans/2026-10-29-heron-business-spec.md) |
| 导演、分镜、渲染与质量检查 | [创意引擎基线](docs/architecture/creative-engine-baseline.md) |
| 项目、运行、阶段任务与产物 | [项目化生产架构](docs/reference/root/heron_project_task_architecture.md) |
| 已登记的视频验收样例 | [Golden Benchmark](docs/architecture/golden-video-benchmark.md) |
| 双生产线架构（图文 + Vibe 选题/题材/质量终态） | [双生产线架构](docs/architecture/dual-line-production-architecture.md) |
| 首次真实生产手册（配置、开关、命令行、具名闸） | [首次生产手册](docs/operations/first-production-runbook.md) |
| GitHub 参考项目吸收与许可 | [参考项目借鉴](docs/architecture/github-reference-adoption.md) |
| 开发和贡献约定 | [CLAUDE.md](CLAUDE.md) |

## 许可

项目许可见 [LICENSE](LICENSE)。使用、修改或分发时请保留上游署名和许可声明。
