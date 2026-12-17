# heron 后端（RuoYi-Vue-Plus 6.1.0）

> 项目级指令，覆盖 `~/.claude/CLAUDE.md` 中冲突的默认习惯；全局的 L1–L4 自检（能配置/能复用/一条命令解决就不写代码）仍然有效。

## 这是什么

Heron 业务管理系统，基座 RuoYi-Vue-Plus 6.1.0（Spring Boot 4.1.2 / JDK 21 / MyBatis-Plus / Sa-Token / Jetty）。
业务模块 `ruoyi-modules/ruoyi-heron`，包 `org.dromara.heron`，由 `ruoyi-admin` 统一启动。顶层按两条业务线 + 共用域分包：`api`（含 `api.contract`）、`app`（`config` / `controller`）、`article`（热点图文线）、`video`（Vibe 知识视频线）、`intake`（取材）、`kernel`（执行内核）、`distribution`（分发）、`persistence`、`domain`、`config`。
业务规格与计划索引：[`docs/plans/README.md`](docs/plans/README.md)。闸与角色：`docs/plans/2026-10-29-heron-business-spec.md`。**Vibe 单线**：[业务设计](docs/plans/2026-12-02-vibe-single-line-business-design.md)、[术语对齐](docs/plans/2026-12-02-vibe-terminology-and-model-alignment.md)。单租户：两条业务线——**Vibe 知识视频**（`video`）与**热点图文**（`article`），共用上游取材、执行内核、分发出口；见 [两条业务线目标架构](docs/architecture/2026-12-11-two-line-architecture.md)。
前端在 `../heron-ui`（plus-ui）。
设计工具 `hallmark`（做新落地页/官网页用，`Skill: hallmark`）已挂到 `.claude/skills/hallmark`，指向 `D:\zhoupei\hallmark`。

### Vibe 视频线：一种产品，多种证据来源

视频线（`video`）的产品是 **Vibe 知识视频**。`kind` / `sourceType` 表示**证据来源与取证闸**；看板、动画等是**表达方式**（导演选）。`task.biz_type` 多为**执行队列**（如 `vibe_video`）。

| `kind` | 含义 |
| --- | --- |
| `article` | 文稿证据（不是「写文章」） |
| `data_board` | 数据证据 |
| `trend` | 趋势证据 |
| `knowledge_explainer` | 知识包证据 |

栏目（全球数据图鉴等）是**选题分类**，不是与 Vibe 并列的产线。

## 写代码前必读（不得凭记忆）

1. Read `.codex/skills/ruoyi-plus-ai-coding/SKILL.md`
2. 后端任务读 `.codex/skills/ruoyi-plus-ai-coding/references/backend.md`；配套前端页面读 `references/frontend.md`
3. 不确定任务边界或需要标准用法时再读 `references/examples.md`

`.claude/agents/*.md` 是分场景子代理定义：`backend-crud`、`backend-query-permission`、`backend-module-enhancement`、
`backend-common-infrastructure`、`backend-javadoc`、`backend-engineering`。

## 取样顺序（冲突时从高到低）

1. 当前模块内最近似的业务代码
2. 仓库公共基础模块约定（`ruoyi-common-*`）
3. 代码生成器模板 `ruoyi-modules/ruoyi-gen/src/main/resources/fm/` —— **是 `fm/`，不是 `vm/`**
4. 通用 Spring Boot / MyBatis-Plus 习惯

## 不可妥协的约定

分层固定 `domain` / `domain.bo` / `domain.vo` / `mapper` / `service` / `service.impl` / `controller`：不发明新分层，不把业务堆进 controller。

- entity 继承 `org.dromara.common.mybatis.core.domain.BaseEntity`，`@TableName` + `@TableId`；有 `delFlag` 保留 `@TableLogic`，有乐观锁保留 `@Version`
- mapper 继承 `BaseMapperPlus<Entity, Vo>`；`selectVoList` / `selectVoPage` 不够才补 XML 或自定义方法
- BO `@AutoMapper(target = Entity.class, reverseConvertGenerate = false)`；VO `@AutoMapper(target = Entity.class)`；请求/查询专用字段（含 `params`）放 BO，展示派生字段和 `@Translation` 放 VO
- BO 转 entity 一律 `MapstructUtils.convert(bo, Entity.class)`
- 查询用 `QueryBuilder.lambda(Entity.class)` / `BaseMapperPlus#lambda()` + `eqIfText` / `likeIfText` / `eqIfPresent` / `inIfNotEmpty` / `betweenParams`；日期范围从 `bo.getParams()` 取 `begin*/end*`；不手写 SQL、不自造 wrapper
- 分页：`mapper.selectVoPage(pageQuery.build(), lqw)` → `PageResult.build(records, total)`；分页对象只用 `PageQuery` / `PageResult`
- controller 继承 `BaseController` 返回 `R<T>`；权限 `@SaCheckPermission("${module}:${business}:${action}")`；写/导出接口配 `@Log(businessType = ...)`，附近有防重就配 `@RepeatSubmit`；分组校验用 `AddGroup` / `EditGroup`
- 业务失败抛 `ServiceException`；不吞异常、不静默重试、不静默降级
- 多表写操作 `@Transactional(rollbackFor = Exception.class)`；模块已有 `@Cacheable` / `CacheUtils` 的，写操作要同步失效缓存
- 新增工具类或通用辅助方法前，先按**能力类别**检索同模块、`ruoyi-common` 与已有依赖（不能只搜拟新增的方法名），并核对为空/非法输入/默认值/异常语义；满足需求就复用，不写无业务语义的包装
- 优先使用 `MapstructUtils`、`StringUtils`、`StreamUtils`、`ValidatorUtils`、`SpringUtils`、`RedisUtils` 等项目工具

## 验证

- 构建：`mvn -pl ruoyi-admin -am package`，产物 `ruoyi-admin/target/heron.jar`
- 改 Java 至少保证目标模块编译通过；只改注释/文档不跑构建，也不做无关格式化或 import 重排
- 运行前提：MySQL 库 `heron`（先导 `script/sql/ry_vue.sql`），**Redis 必需**（Sa-Token / Redisson）
- schema 变更写 `ruoyi-admin/src/main/resources/db/migration/V{UTC时间戳}__{描述}.sql`，时间戳固定为 `yyyyMMddHHmmssSSS`（17 位，精确到毫秒）；各分支独立命名，不申请序号。应用启动时由 Flyway 按版本顺序执行未应用的部分（记录在 `flyway_schema_history`）。**不再手工跑 SQL**，也不要改已应用的迁移——校验和不匹配会直接拒绝启动。已有的 `V46~V65` 保留原名，只作为历史迁移。`script/sql/heron/001~045` 是手工迁移时代的历史，已作为基线跳过，只作查阅
- 新闻线渲染前提：**Node ≥ 22**，且 `cd data/tools && npm ci`（`node_modules` 不进仓库，靠 `package-lock.json` 还原）。模板、字体、音效与 BGM 已进 git，clone 后无需另外下载
- 渲染相关路径用 `HERON_NODE` / `HERON_HYPERFRAMES` / `HERON_NEWS_TEMPLATE` 覆盖，默认相对仓库根 `./data/...`，从 `heron/` 目录启动
- 格式：UTF-8、LF、4 空格（JSON/YAML 2 空格）
- 修 bug 必须带 `*RegressionTest` 或 `*GuardTest`（命名即约定）；`script/bin/guard-tests.sh` 只跑这一子集，合并前跑一遍；`script/bin/check-migration-versions.sh` 检查迁移撞号、改写与命名

## 边界

- 不引入多租户、套餐、配额、计费、自助注册、微服务、第二套 RBAC；账号、审计、存储、定时任务、在线会话、代码生成都用基座
- 发布与交付默认人确认。唯一例外是新闻线「自动模式」（业务规格 §3.10）：只关人工闸，其余闸照常；必须逐源开启 + 灰度准入 + 可下架 + 槽位幂等，且发布出口未拿到开放平台凭据前只走 `publish_source = "sandbox"`。任何"一个全局开关就全线直发"的实现都不接受
- 每个失败必须能回答：哪条闸 + 哪段输入 + 为什么拒
- 提示词模板只在 `ruoyi-modules/ruoyi-heron/src/main/resources/prompt/<shared|article|video>/`（命名与归属见 `prompt/README.md`）；风格卡 / 参考卡 / 配方卡等静态弹药桶数据进 `ruoyi-modules/ruoyi-heron/src/main/resources/ammo/<line>/...`（视频参考卡 `ammo/video/reference-cards/`，插画风格卡 `ammo/article/illustration/styles/<id>/card.json`），不写数据库，见 `ammo/README.md`

## Harness（自动加载）

@harness-factory/CLAUDE.harness.md
