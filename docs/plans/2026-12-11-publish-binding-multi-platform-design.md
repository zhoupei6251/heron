# 发布账号与多平台绑定设计

- 日期：2026-12-11
- 状态：设计草案；未实现、未迁移、未验收
- 范围：`ruoyi-modules/ruoyi-heron` 图文线的发布账号供给、平台绑定、发布任务账本与平台适配
- 目标：一个业务账号可以绑定并发布到多个平台；另一个业务账号也可以有自己的多平台绑定；内容生产主链路不重写
- 非目标：人设/创作者层、账号矩阵、自动注册平台账号、跨平台数据合并、平台官方 API 接入（可作为后续 adapter 实现）

> 当前落地范围是单账号单平台，见 [单账号单平台发布架构](2026-12-11-single-account-publish-architecture.md)。本文件保留为未来多平台参考，不实施。

## 0. 决策摘要

1. 不新建“人设”层。现有 `account_id` 就是业务账号（内容身份），继续承载文风、受众、栏目。
2. 新增 `heron_publish_binding`：`(account_id, platform)` 唯一，表示“这个业务账号在这个平台的出口”。
3. 发布任务按 binding 建，不按账号建；一个账号发三个平台就是三条 job，各自独立租约、会话、审批、回执。
4. 内容只生成一次；平台差异用 `PlatformProjection` + `PlatformCapability` 在发布前投影，不复制一套内容生产。
5. 先支持“1–2 个业务账号 × 2–3 个平台”，不做账号矩阵；以后加平台只加 adapter 和 binding，不改内容层。

## 1. 现状

### 1.1 `account` 现在同时是三种东西

| 语义 | 现在的位置 | 问题 |
| --- | --- | --- |
| 内容身份 | `heron_content_account_profile.account_id` | 文风、受众、栏目都挂在这里，这是对的 |
| 平台登录账号 | `account.json` + Playwright profile | 一个文件只能表达一个平台账号 |
| 发布绑定 | 不存在 | 无法表达“这个账号发头条和百家号” |

`platforms_json` 看起来像多平台，但只在提示词里使用（[ArticleAutoContent.java:1258](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ArticleAutoContent.java:1258)），发布链路不读它。

### 1.2 单平台/单账号的硬编码点

| 位置 | 现状 |
| --- | --- |
| [ArticlePublishProperties.java:17](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/config/properties/ArticlePublishProperties.java:17) | `browserProfileConfig` 是单个 `Path`；`allowedAccounts` 是 `Set`，但只有一个 profile |
| [ArticleAutoProperties.java:28](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/config/properties/ArticleAutoProperties.java:28) | 自动线也只有一个 `browserProfileConfig` |
| [ArticlePublishTransport.java:87](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/publish/toutiao/ArticlePublishTransport.java:87) | 所有发布都启动同一个 `publish.mjs`，传同一个 profile 路径 |
| [ToutiaoArticleWorker.java:28](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ToutiaoArticleWorker.java:28) | 自动线把 `data/tools/toutiao/publish.mjs` 写死 |
| [publish.mjs:5](../../data/tools/toutiao/publish.mjs:5) | `CONSOLE = 'https://mp.toutiao.com'`；`officialLink` 只认 `www.toutiao.com/article/<id>` |
| [ToutiaoArticleContract.java:17](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/api/contract/ToutiaoArticleContract.java:17) | 标题 30 字、正文 1000–3000 字、正文图 4–8 张写死在 Java |
| [V20261203170000004__article_automatic_run.sql:31](../../ruoyi-admin/src/main/resources/db/migration/V20261203170000004__article_automatic_run.sql:31) | `uk_article_auto_slot (slot_time)` 全局唯一，两个账号同一分钟会撞 |
| [V20261204181000000__article_v2_platform.sql:311](../../ruoyi-admin/src/main/resources/db/migration/V20261204181000000__article_v2_platform.sql:311) | `uk_article_publication_external (account_id, external_id)` 没有平台维度 |

结论：现在加第二个账号或第二个平台，不是加配置，是改代码和唯一键。

## 2. 目标模型

### 2.1 术语

- **业务账号 Account**：内容身份，现有 `account_id`。负责文风、受众、栏目、选题。
- **平台绑定 PublishBinding**：`(account_id, platform)` 唯一。负责平台登录账号、profile、审批、会话、能力、配额。
- **发布任务 PublishJob**：某个 `version_id` 发到某个 `binding_id` 的一次尝试。一个版本可以有 N 条 job。
- **发布事实 Publication**：平台确认发布成功后的外部记录，按 binding 唯一。

### 2.2 关系

```text
业务账号 A
  ├─ binding: toutiao
  ├─ binding: baijiahao
  └─ binding: wechat_mp

业务账号 B
  ├─ binding: toutiao
  └─ binding: baijiahao
```

一个账号在同一平台只有一个 binding；一个 binding 只属于一个账号。以后要“一个平台两个号”，再把唯一键扩成 `(account_id, platform, platform_account_key)`。

### 2.3 支持的场景

1. 账号 A 的一篇稿，同时发头条和百家号；头条失败，百家号继续。
2. 账号 B 的一篇稿，只发头条；不影响账号 A 的任何 binding。
3. 两个账号都发头条，但各自独立的登录态、审批、配额和回执。
4. 以后新增第三个平台，只加 binding 和 adapter，不改内容层。

## 3. 数据模型

### 3.1 `heron_publish_binding`

```sql
CREATE TABLE heron_publish_binding (
    id                     bigint       NOT NULL,
    account_id             varchar(64)  NOT NULL COMMENT '业务账号，与内容画像同源',
    platform               varchar(32)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    platform_account_key   varchar(128) NOT NULL COMMENT '平台侧稳定账号ID或别名',
    display_name           varchar(128) NULL,
    status                 varchar(20)  NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/ACTIVE/PAUSED/REVOKED',
    profile_ref            varchar(128) NOT NULL COMMENT 'profile 目录键，不是绝对路径',
    expected_identity      varchar(191) NOT NULL,
    identity_match         varchar(16)  NOT NULL DEFAULT 'EXACT' COMMENT 'EXACT/CONTAINS/REGEX',
    selectors_version      varchar(32)  NOT NULL,
    capability_json        json         NULL,
    live_enabled           tinyint(1)   NOT NULL DEFAULT 0,
    allowed_sources_json   json         NULL,
    daily_quota            int          NOT NULL DEFAULT 2,
    min_interval_minutes   int          NOT NULL DEFAULT 60,
    create_dept            bigint       NULL,
    create_by              bigint       NULL,
    create_time            datetime(3)  NOT NULL,
    update_by              bigint       NULL,
    update_time            datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_publish_binding_account_platform (account_id, platform),
    UNIQUE KEY uk_publish_binding_platform_key (platform, platform_account_key),
    UNIQUE KEY uk_publish_binding_profile (profile_ref),
    KEY ix_publish_binding_status (status, update_time),
    CONSTRAINT ck_publish_binding_status CHECK (status IN ('DRAFT','ACTIVE','PAUSED','REVOKED')),
    CONSTRAINT ck_publish_binding_identity CHECK (identity_match IN ('EXACT','CONTAINS','REGEX'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='业务账号在某个平台的发布出口';
```

`profile_ref` 由 `BindingProfileResolver` 解析到 `${heron.publish.profile-root}/<profile_ref>/`；数据库不存 Cookie、不存绝对路径。唯一键 `uk_publish_binding_profile` 保证一个 binding 独占一个 profile。

### 3.2 `heron_publish_approval`

```sql
CREATE TABLE heron_publish_approval (
    id                    bigint       NOT NULL,
    binding_id            bigint       NOT NULL,
    scope                 varchar(24)  NOT NULL COMMENT 'PUBLISH/TAKEDOWN',
    evidence_artifact_id  bigint       NULL COMMENT '授权/可下架证据',
    approved_by           bigint       NOT NULL,
    approved_at           datetime(3)  NOT NULL,
    expires_at            datetime(3)  NULL,
    revoked_at            datetime(3)  NULL,
    note                  varchar(1000) NULL,
    create_dept           bigint       NULL,
    create_by             bigint       NULL,
    create_time           datetime(3)  NOT NULL,
    update_by             bigint       NULL,
    update_time           datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    KEY ix_publish_approval_active (binding_id, scope, expires_at, revoked_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='按平台账号记录授权与可下架确认';
```

### 3.3 `heron_publish_session`

```sql
CREATE TABLE heron_publish_session (
    id                 bigint       NOT NULL,
    binding_id         bigint       NOT NULL,
    generation         int          NOT NULL DEFAULT 1,
    status             varchar(16)  NOT NULL COMMENT 'VALID/EXPIRED/UNKNOWN',
    last_verified_at   datetime(3)  NULL,
    last_result_code   varchar(64)  NULL,
    browser_version    varchar(64)  NULL,
    profile_updated_at datetime(3)  NULL,
    create_dept        bigint       NULL,
    create_by          bigint       NULL,
    create_time        datetime(3)  NOT NULL,
    update_by          bigint       NULL,
    update_time        datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_publish_session_binding (binding_id),
    CONSTRAINT ck_publish_session_status CHECK (status IN ('VALID','EXPIRED','UNKNOWN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='每个平台账号的当前登录态';
```

### 3.4 `heron_article_publish_job`

```sql
CREATE TABLE heron_article_publish_job (
    id                   bigint       NOT NULL,
    project_id           bigint       NOT NULL,
    version_id           bigint       NOT NULL,
    binding_id           bigint       NOT NULL,
    platform             varchar(32)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_id           char(36)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload_sha256       char(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    bundle_sha256        char(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status               varchar(24)  NOT NULL,
    external_id          varchar(191) NULL,
    url                  varchar(2048) NULL,
    receipt_artifact_id  bigint       NULL,
    error_code           varchar(64)  NULL,
    attempts             int          NOT NULL DEFAULT 0,
    next_attempt_at      datetime(3)  NULL,
    submitted_at         datetime(3)  NULL,
    resolved_at          datetime(3)  NULL,
    resolve_reason       varchar(1000) NULL,
    create_dept          bigint       NULL,
    create_by            bigint       NULL,
    create_time          datetime(3)  NOT NULL,
    update_by            bigint       NULL,
    update_time          datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_article_publish_job_request (binding_id, request_id),
    KEY ix_article_publish_job_status (status, next_attempt_at),
    KEY ix_article_publish_job_version (version_id),
    CONSTRAINT ck_article_publish_job_status CHECK (status IN
        ('PREPARED','LEASED','SUBMITTING','SUBMITTED','PUBLISHED','UNKNOWN','FAILED','NOT_PUBLISHED','SKIPPED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='按平台绑定拆分的发布任务';
```

`request_id` 必须包含 `binding_id`，例如 `UUID(projectId|versionId|bindingId|payloadSha256)`；否则同一版本发两个平台会生成同一个 request id。

### 3.5 旧表改造

| 表 | 改动 |
| --- | --- |
| `heron_article_publication` | 加 `binding_id bigint`、`platform varchar(32)`；唯一键从 `(account_id, external_id)` 改为 `(binding_id, external_id)`；`account_id` 先保留一个版本 |
| `heron_article_publish_attempt` | 加 `binding_id`、`platform`；新代码写 job 表，旧表保留历史；迁移期可双写 |
| `heron_article_auto_run` | 唯一键 `uk_article_auto_slot(slot_time)` 改为 `(account, slot_time)`；发布结果改由 job 聚合，旧字段保留但不再作为真相 |
| `heron_content_account_profile` | 不改结构；`platforms_json` 只作为默认目标提示，不作为发布绑定真相 |

唯一键变化：

```text
(account_id, external_id)  ->  (binding_id, external_id)
(slot_time)                ->  (account, slot_time)
```

## 4. 领域与适配

### 4.1 Java 服务

- `PublishBindingService`：binding 的 CRUD、状态流转、唯一键校验。
- `BindingProfileResolver`：`profile_ref` → 私有目录；只返回路径，不读 Cookie 内容。
- `PublishLeaseService`：Redis 租约，key `heron:publish:lease:<bindingId>`。
- `PublishApprovalService`：检查 `PUBLISH` 和 `TAKEDOWN` 两个 scope 是否有效。
- `PublishSessionService`：session 验证、generation 递增、过期暂停。
- `PublisherAdapterRegistry`：`platform -> PublisherAdapter`。

### 4.2 `PublisherAdapter`

```java
public interface PublisherAdapter {
    String platform();
    PlatformCapability capabilities();
    void validateProfile(PublishBinding binding);
    SessionResult verifySession(PublishBinding binding);
    PreparedPayload prepare(PublishBinding binding, ArticleDocument document);
    PublishReceipt submit(PublishJob job, PreparedPayload payload);
    PublishReceipt inspect(PublishJob job);
}
```

约束：

- Java 侧不写平台 DOM 选择器；Node 侧不读数据库策略。
- `prepare` 必须按 `PlatformCapability` 校验，不允许静默截断标题或删图。
- `submit` 只点一次；点击后任何不确定都返回 `unknown`。
- `inspect` 只读，不点击、不改变平台状态。

### 4.3 `PlatformCapability`

```java
public record PlatformCapability(
    String platform,
    String capabilityVersion,
    int titleMaxCodePoints,
    int bodyMinCodePoints,
    int bodyMaxCodePoints,
    int inlineImageMin,
    int inlineImageMax,
    boolean coverRequired,
    Set<String> declarations,
    String officialUrlRegex,
    Set<String> submittedStatuses,
    String publishedStatus,
    int dailyQuota,
    int minIntervalMinutes,
    String loginUrl,
    String editorUrl,
    String manageUrl,
    String verificationStatus // VERIFIED/UNVERIFIED
) {}
```

平台限制未实测前一律标 `UNVERIFIED`，不把当前页面观察写成平台永久规则。

### 4.4 `PlatformProjection`

```java
public interface PlatformProjection {
    String platform();
    JsonNode project(ArticleDocument document, PlatformCapability capability);
}
```

- `ToutiaoProjection` 复用现有 `ToutiaoArticleContract`。
- 第二平台实现自己的投影和结构闸。
- 第一版按最严平台写稿：标题 ≤ 30 字、正文 1000–3000 字、正文图 4–8 张。这样一份 `ArticleDocument` 可以投影到所有目标平台。
- 如果某平台必须不同标题/图片，再加 `ArticleVariant`；本次不建。

### 4.5 Node worker

```text
data/tools/publish/
  common/envelope.mjs
  common/receipt.mjs
  common/guards.mjs
  adapters/toutiao/publish.mjs
  adapters/baijiahao/publish.mjs
```

Job envelope：

```json
{
  "schema": "heron-publish-job/1",
  "requestId": "...",
  "bindingId": "123",
  "accountId": "keji-main",
  "platform": "toutiao",
  "mode": "publish",
  "sessionGeneration": 7,
  "capabilityHash": "...",
  "payloadSha256": "...",
  "bundleSha256": "...",
  "payload": {},
  "images": {}
}
```

Receipt：

```json
{
  "schema": "heron-publish-receipt/1",
  "requestId": "...",
  "bindingId": "123",
  "platform": "toutiao",
  "status": "submitted",
  "externalId": "",
  "url": "",
  "code": ""
}
```

`common/receipt.mjs` 校验回显字段；adapter 只负责平台页面操作。

## 5. 关键流程

### 5.1 登录 bootstrap

1. 运营在 UI 点“登录/刷新会话”，创建 bootstrap 任务。
2. 任务先拿 binding 租约；拿不到就排队。
3. publisher 启动带界面的浏览器（noVNC 或一次性 codegen），运营完成登录和身份核对。
4. 成功后 `session.generation++`，记录操作人、时间、浏览器版本，租约释放。
5. 发布任务携带 `sessionGeneration`；generation 不一致拒绝执行。

### 5.2 手动发布

1. 选账号 → 列出该账号所有 ACTIVE binding。
2. 每个 binding 显示：session、approval、配额、live 开关。
3. 勾选多个 binding，生成多条 job；每条 job 独立 `requestId`、`payloadSha256`。
4. 逐条拿租约、preflight、submit；一条失败不影响其他。
5. UI 显示每条 job 的状态；`UNKNOWN` 单独标红，走 reconcile/resolve。

### 5.3 自动发布

1. `auto_run` 仍按 `(account, slot_time)` 生产一篇内容。
2. 冻结后，对该账号所有 `live_enabled` 且 `status=ACTIVE` 的 binding 生成 job。
3. 每个 binding 独立沙箱 3 篇、独立 `allowed_sources`、独立配额。
4. 某个 binding 有 `UNKNOWN`，只跳过该 binding，不阻塞其他 binding。
5. `auto_run` 汇总为 `PARTIAL`（部分成功）或 `PUBLISHED`（全部成功）；不把单平台失败写成整条失败。

### 5.4 对账

- `reconcile` 只读，不受 `live_enabled` 限制。
- 只对 `UNKNOWN`/`SUBMITTING` 的 job 执行。
- 已发布 → 写 publication；未发布 → 保持 UNKNOWN，等人工 resolve。
- 对账仍要拿 binding 租约，避免和新的 submit 撞。

### 5.5 暂停/撤销

- binding `status=PAUSED`：不再生成新 job；在途 job 点击前中止。
- `status=REVOKED`：永久停用，保留历史。
- 本地 `binding.json` 的 `stop=true`：publisher 在点击前再读一次，作为紧急停发。
- 审批过期：应用在生成 job 前拒绝；不依赖 worker。

### 5.6 租约

- Redis `SET heron:publish:lease:<bindingId> <token> NX PX 300000`。
- 续租：每 30 秒比较 token 后续期。
- 释放：任务结束删除；异常由 TTL 兜底。
- 所有入口都拿同一把锁：手动 submit、自动 job、reconcile、bootstrap。
- 不同 binding 可以并行；同一 binding 永远串行。

## 6. 配置与开关

### 6.1 三层开关

1. **部署级**：`heron.publish.enabled=false`（环境变量 `HERON_PUBLISH_ENABLED`），全局 kill switch。
2. **绑定级**：`status=ACTIVE` + `live_enabled=1` + approval 有效 + session VALID。
3. **内容级**：`allowed_sources_json` + 沙箱 3 篇 + 平台能力校验。

手动/自动只是 `channel` 审计字段，不再各自维护一套 profile 路径。

### 6.2 配置迁移

删除：

```yaml
heron:
  news:
    auto:
      browser-profile-config: ...
  publish:
    toutiao:
      browser-profile-config: ...
      allowed-accounts: [...]
```

新增：

```yaml
heron:
  publish:
    enabled: ${HERON_PUBLISH_ENABLED:false}
    binding-enabled: ${HERON_PUBLISH_BINDING_ENABLED:false}
    multi-target-enabled: ${HERON_PUBLISH_MULTI_TARGET_ENABLED:false}
    profile-root: /var/lib/heron-publisher
    adapters:
      toutiao:
        script: data/tools/publish/adapters/toutiao/publish.mjs
      baijiahao:
        script: data/tools/publish/adapters/baijiahao/publish.mjs
```

`binding-enabled` 和 `multi-target-enabled` 是迁移期开关：M1/M2 默认 false，M3 灰度后逐步打开，稳定后删除。账号→binding 的真相在数据库；YAML 只保留全局开关和 adapter 路径。

### 6.3 命名

- `account_id`：业务账号，如 `keji-main`。
- `profile_ref`：binding 私有目录键，如 `toutiao-keji-main`。
- `platform`：`toutiao` / `baijiahao` / `wechat_mp`。
- 不再用 `toutiao` 同时当平台名和账号名。

## 7. API 与 UI

### 7.1 API

```text
GET  /heron/publish/accounts/{accountId}/bindings
POST /heron/publish/bindings/{bindingId}/session/verify
POST /heron/publish/bindings/{bindingId}/session/bootstrap
POST /heron/article/versions/{versionId}/publish/prepare   { bindingIds: [] }
POST /heron/article/publish-jobs/{jobId}/submit
POST /heron/article/publish-jobs/{jobId}/reconcile
POST /heron/article/publish-jobs/{jobId}/resolve
GET  /heron/article/projects/{projectId}/publish-jobs
```

旧接口保留一个版本，内部转调新服务；`accountAlias` 参数标记 deprecated。

### 7.2 UI

- 账号详情：binding 列表、状态、session、approval、最近发布。
- 手动发布：多选 binding，逐条显示 preflight 结果。
- 自动配置：按 binding 配 live、来源、配额；账号级只配 cron 和内容策略。
- 发布任务：按 binding/platform/status 过滤；`UNKNOWN` 单独视图。

## 8. 迁移计划

### 8.1 阶段

| 阶段 | 内容 | 回滚 |
| --- | --- | --- |
| M1 | 建 binding/approval/session 表；把现有 `toutiao` 账号回填成 `(account_id='toutiao', platform='toutiao')`；publication/attempt 加 `binding_id`；唯一键切换 | `heron.publish.binding-enabled=false`，旧路径继续 |
| M2 | 租约、session 验证、审批检查、bootstrap CLI、reconcile 解绑 live、启动自检 | 关闭租约开关，回到单进程串行 |
| M3 | `PublisherAdapter` + `PlatformProjection`；手动多选；自动 fan-out；`publish_job` 成为真相 | 关闭 `multi-target-enabled`，只发主 binding |
| M4 | 第二平台 adapter；沙箱 3 篇；逐源灰度 | 下线该 binding 的 `live_enabled` |

### 8.2 回填

```sql
-- 现有账号回填为第一个 Toutiao binding；profile_ref 用目录键，不写绝对路径。
INSERT INTO heron_publish_binding (
    id, account_id, platform, platform_account_key, display_name, status,
    profile_ref, expected_identity, identity_match, selectors_version,
    live_enabled, create_time, update_time
)
SELECT
    /* 雪花ID */, account_id, 'toutiao', account_id, account_id, 'ACTIVE',
    CONCAT('toutiao-', account_id), expected_identity, 'EXACT', 'v1',
    0, NOW(3), NOW(3)
FROM 现有账号来源
WHERE NOT EXISTS (
    SELECT 1 FROM heron_publish_binding b
    WHERE b.account_id = 现有账号来源.account_id AND b.platform = 'toutiao'
);
```

实际回填以 `heron_article_publication`、`heron_article_auto_run`、`heron_content_account_profile` 的去重 `account_id` 为准；没有 profile 的账号先建 `DRAFT` binding，不直接置 `ACTIVE`。

### 8.3 回滚

- 保留旧列和旧接口一个版本。
- `binding-enabled=false` 时走旧 `account` 路径，不读写新表。
- `publish_job` 只新增，不删除旧 attempt/publication。
- 迁移脚本可重复执行；唯一键冲突用 `INSERT IGNORE` 或先查后插。

## 9. 实施任务

| 里程碑 | 任务 | 验收 |
| --- | --- | --- |
| M1 | 表 + 迁移 + 回填 + binding 服务 + 唯一键切换 | 现有头条发布行为不变；旧数据能回填；`(binding_id, external_id)` 生效 |
| M2 | 租约 + session + approval + bootstrap + reconcile 解绑 live + 启动自检 | 同 binding 并发被拒；session 过期暂停；关 live 仍可对账 |
| M3 | adapter SPI + Toutiao adapter 抽取 + projection + 手动多选 + 自动 fan-out + job 表 | 两个 binding 发布互不影响；部分成功可见；内容只生成一次 |
| M4 | 第二平台 adapter + capability + 沙箱 + 灰度 | 第二平台沙箱 3 篇通过；逐源 live 可开关；失败可回滚 |
| M5 | UI 收尾、文档、迁移演练、回滚演练 | 运维按文档可完成登录、发布、对账、停发 |

## 10. 测试计划

### 10.1 单测

- binding 唯一键、状态流转、profile 解析。
- capability 校验：标题超长、图片不足、封面缺失、声明项不支持。
- projection：同一 `ArticleDocument` 投影到两个平台，字段和校验各自正确。
- lease：获取、续租、过期、token 不匹配。
- session：generation 不匹配、EXPIRED、verify 失败。
- approval：过期、撤销、scope 不匹配。
- reconcile：live 关闭仍可执行；UNKNOWN 不重复点击。

### 10.2 集成

- 迁移：在 `heron_dev` 副本上跑 M1，校验旧数据回填和唯一键。
- 手动：一个版本发两个 binding，一个成功一个失败；成功的不回滚。
- 自动：一个账号两个 binding，fan-out 两条 job；一个 UNKNOWN 只锁该 binding。
- 并发：同一 binding 两个 submit，只有一个拿到租约；不同 binding 可并行。
- 配额：超过 `daily_quota` 或 `min_interval_minutes` 被拒。

### 10.3 故障注入

- worker 点击前退出 → `failed`，可重试。
- worker 点击后超时 → `UNKNOWN`，不重试，可 reconcile。
- profile 缺失 / 浏览器版本不匹配 → `need_reauth`，binding 暂停。
- 审批过期 / session 过期 → 在创建 job 前拒绝。
- Redis 不可用 → 租约失败关闭，返回 503。

### 10.4 安全

- 日志不出现 Cookie、profile 绝对路径、identity 原文。
- publisher 容器非 root、无 DB 凭据、无 host network。
- 每个 binding 独立 profile，不跨平台共享。
- 回执 URL 只接受 capability 里的官方正则。

## 11. 风险与未决

### 11.1 风险

1. **平台差异**：登录、验证码、编辑器 DOM、图片上传、声明项都不同；第二个平台的 adapter 是主要工作量。
2. **无头检测**：登录 headed、发布 headless 可能指纹不一致；需要实测，必要时统一到 Xvfb headed。
3. **内容约束冲突**：最严平台约束可能压低其他平台质量；第一版接受，后续用 variant 解决。
4. **运维复杂度**：每个平台都要单独登录、单独审批、单独告警；需要 UI 和一键停发。
5. **迁移风险**：唯一键变更和回填要在副本演练；大表用 online DDL。
6. **范围膨胀**：不要顺手做账号矩阵、自动注册、跨平台数据合并。

### 11.2 未决

- 第二个平台是哪个？决定 adapter 工作量。
- 每个平台是否需要独立手机号/身份？谁负责登录和验证码？
- 同一标题/图片是否能被所有目标平台接受？如果不能，是否第一版就做 variant？
- 是否有平台提供官方发布 API？有则优先 API，不优先浏览器自动化。
- 自动线是“账号一个槽位”还是“每个 binding 一个槽位”？当前设计是账号一个内容槽位，发布 fan-out。

## 12. 验收清单

- [ ] 现有头条账号回填为 binding，`binding-enabled=false` 时行为不变。
- [ ] 手动发布可选两个 binding，生成两条 job；一条失败不影响另一条。
- [ ] 自动槽位只生成一篇内容，fan-out 多条 job；`PARTIAL` 可见。
- [ ] 同一 binding 并发 submit 被租约拒绝；不同 binding 可并行。
- [ ] session 过期 → binding 暂停，不消耗内容槽位。
- [ ] approval 过期 → job 创建前拒绝。
- [ ] 关 live 后仍可 reconcile，UNKNOWN 可闭环。
- [ ] 新增第二平台 binding 不需要改内容层。
- [ ] 数据库和日志无 Cookie/凭据；publisher 非 root、无 DB 凭据。

## 参考

- [热点图文线：自动产出与头条出口](2026-12-03-hot-article-auto-toutiao-operations.md)
- [图文 V3 局部修订设计](2026-12-09-article-v3-local-repair-design.md)
- [图文图源：Pixabay 主源 + Openverse 按 query 兜底](done/2026-12-10-article-image-pixabay-fallback-design.md)
- 现有发布链路：`ArticlePublishTransport`、`ToutiaoArticleWorker`、`data/tools/toutiao/publish.mjs`
- 现有账本：`V20261203170000004__article_automatic_run.sql`、`V20261204181000000__article_v2_platform.sql`
