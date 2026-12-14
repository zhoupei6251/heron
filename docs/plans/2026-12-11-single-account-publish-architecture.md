# 单账号单平台发布架构

- 日期：2026-12-11
- 状态：P1/P2/P3 代码已实现并通过 `ruoyi-heron` 全量测试；数据库迁移与生产容器加固未执行、未验收
- 范围：`ruoyi-modules/ruoyi-heron` 图文线的头条发布账号、发布队列、租约、会话与对账
- 目标：在“一个平台、一个账号”的前提下，把并发、会话、审批、对账四个真实问题解决掉，不引入多平台抽象
- 非目标：多账号矩阵、多平台 binding、adapter 注册表、人设/creator 层

> 多平台方案见 [发布账号与多平台绑定设计](2026-12-11-publish-binding-multi-platform-design.md)。该文件保留为未来参考，本次不实施。

## 0.1 先区分两个“账号”

这份文档里的“账号”很容易和登录 Heron 的系统用户混淆，先定口径：

| 概念 | 字段 | 说明 | 当前数量 |
| --- | --- | --- | --- |
| 系统用户 | `owner_id` / `tenant_id` | 登录 Heron、拥有发布资源的人 | 1 个（你自己） |
| 平台发布账号 | `publish_account_id` | 头条号、百家号等具体发布身份，属于某个系统用户 | 1 个（头条号） |
| 平台 | `platform` | `TOUTIAO` 等平台标识 | 1 个（`TOUTIAO`） |

关系是 **系统用户 1:N 平台发布账号**，每个平台发布账号只属于一个平台。当前只落 1 条平台账号记录；以后加第二个平台账号，只插一行，不改表、不新建 binding 表。

本文旧文里的 `account` / `account_id` 都指“平台发布账号”，不是系统用户。P2 建表时统一用 `publish_account_id`，系统用户统一用 `owner_id`；现有代码里的 `accountAlias` 字符串暂时保留，作为平台账号别名的兼容字段。

## 0.2 P1 实施记录（2026-12-11）

已落地并通过 `ruoyi-heron` 全量测试：

- 新增 `ToutiaoPublisher`，合并原 `ArticlePublishTransport` 与 `ToutiaoArticleWorker`；手动、自动、对账共用一套超时、输出上限、脚本路径和回执校验。
- 新增 `PublishLeaseService`，Redis key 为 `heron:publish:lease:<publishAccount>`；手动 submit、自动 publish、手动/自动 reconcile 共用一把租约。
- `ArticlePublishService.reconcile` 与 `ArticleAutoRunner.reconcile` 不再检查 `live-enabled`；关 live 止损后仍可核对 `UNKNOWN`。
- 浏览器 profile 只从 `heron.publish.toutiao.browser-profile-config` 读取；`heron.news.auto.browser-profile-config` 已删除。
- 新增 `PublisherCapabilityProbe` 与 `GET /heron/article/publish/health`，启动时检查 profile、脚本、Node、Playwright、Chromium；失败只标记 DOWN，不阻断启动。
- 自动线在产稿前检查账号租约；已有 `ready` 冻结稿时优先重试发布，避免账号忙时白产一篇。

未做：生产 compose 的 `privileged` / `network_mode: host` / root 用户调整。该项会改变 WSL2 下 DB/Redis 的 localhost 访问和 Chromium 沙箱行为，必须按实际部署验证后再改，不能和代码 P1 一起盲改。

## 0.3 P2/P3 实施记录（2026-12-11）

已落地并通过 `ruoyi-heron` 1763 个测试、Node worker 5 个测试：

- 新增迁移 `V20261211130000000__publish_account_registry.sql`：`heron_publish_account`、`heron_publish_approval`、`heron_publish_session`；attempt 增加 `channel`、`bundle_sha256`、`attempts`、`next_attempt_at`、`session_generation`；auto_run 增加 `publish_attempt_id`。
- 新增 `PublishAccountService`、`PublishApprovalService`、`PublishSessionService`、`PublishAccountBootstrap`；首次启动只登记 `DRAFT` 账号，不自动激活、不自动授予审批。
- `ToutiaoPublisher` 增加 `verifySession`、`bootstrapLogin`；`publish.mjs` 增加 `verify` 模式；新增 `login.mjs` 人工 headed 登录；`profileFor` 去掉 `approved`/`takedownVerified`/`authorizationRef`，改为只检查 `stop`、身份和选择器。
- 新增 `PublishDispatcher` 和 `PublishDispatcherScheduler`：手动/自动统一发送；自动槽位只产稿、写 `PREPARED` attempt，不再在 tick 内直接发布。
- 新增 `PublishDispatcherTest`；`ArticlePublishServiceTest`、`ArticleAutoRunnerTest` 已按新路径更新。

**防封号的实现口径（比设计稿更保守）：**

- 不在每个槽位前自动 `verifySession`。登录态由人工 bootstrap/verify 建立，成功发布本身刷新 `last_verified_at`；超过 24 小时未验证直接判定 stale，拒绝启动浏览器，等人工处理。
- dispatcher 每 5 分钟最多处理 1 条；自动入队随机延迟 0–10 分钟；账号 24 小时默认最多 2 次、最小间隔 60 分钟。
- 点击前失败才按 10/20/40 分钟退避，最多 3 次；点击后 `unknown` 永不自动重试。
- `need_reauth` 立即把账号置 `PAUSED` 冷却 24 小时，并让 session 置 `EXPIRED`；期间不再启动任何浏览器。
- 审批/账号状态/登录态/配额/间隔全部在租约和 Chromium 之前检查；Redis 不可用时失败关闭。

未做：迁移未在本机执行（没有 MySQL 客户端和 `HERON_DB_PASSWORD`）；生产 `bootstrap` 需要 WSLg/noVNC/桌面环境，Docker 容器默认无显示，不能直接完成 headed 登录。

## 0. 结论

单平台单账号不需要 binding/adapter。当前架构的问题不是“抽象不够”，而是：

1. 账号只是配置字符串，没有生命周期和审计。
2. 手动和自动各走一套 worker 调用，能同时打开同一个 Playwright profile。
3. 发布挂在生产槽位尾部，session 过期就浪费一篇稿。
4. 关掉 live 会锁死对账，`UNKNOWN` 无法闭环。

本次改为五个单例：

- 一个账号资源：`heron_publish_account`
- 一个发布出口：`ToutiaoPublisher`
- 一个发布队列：复用 `heron_article_publish_attempt`
- 一个调度器：`PublishDispatcher`
- 一把账号租约：Redis `heron:publish:lease:<accountId>`

## 1. 现状

### 1.1 五个需要修的点

| 问题 | 证据 | 影响 |
| --- | --- | --- |
| 手动/自动并发打开同一 profile | [ArticlePublishTransport.java:87](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/publish/toutiao/ArticlePublishTransport.java:87) 和 [ToutiaoArticleWorker.java:90](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ToutiaoArticleWorker.java:90) 都直接 `launchPersistentContext`，无共享租约 | 会话损坏、重复点击 |
| 审批是手改 JSON | `account.json` 的 `approved` / `takedownVerified` / `authorizationRef`；应用自己可写 | 不可审计、不会过期、不能撤销 |
| 关 live 锁死对账 | [ArticlePublishService.java:141](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/publish/toutiao/ArticlePublishService.java:141) 的 `reconcile` 和 [ArticleAutoRunner.java:573](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ArticleAutoRunner.java:573) 都要求 `live-enabled` | `UNKNOWN` 永久锁账号 |
| 发布与产稿耦合 | [ArticleAutoRunner.java:377](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ArticleAutoRunner.java:377) 在槽位内直接调用 worker | session 过期浪费一篇稿 |
| 两份 worker 调用 | `ArticlePublishTransport` 与 `ToutiaoArticleWorker` 各自实现超时、输出校验、脚本路径 | 行为漂移，修一处漏一处 |

另外，生产 compose 仍是 `privileged: true`、`network_mode: host`，Dockerfile `USER root`，浏览器会话和 DB/Redis/MinIO 凭据在同一个容器里。单账号不等于可以忽略这个边界。

### 1.2 单账号下不需要的东西

- 不建 `heron_publish_binding`
- 不建 `PublisherAdapter` 注册表
- 不建 `PlatformCapability` / `PlatformProjection`
- 不建 `ArticleVariant`
- 不做多账号调度、账号矩阵、creator 层

## 2. 目标架构

```text
ArticleAutoRunner ─┐
Manual Publish ────┼→ publish_attempt（outbox）→ PublishDispatcher → ToutiaoPublisher → publish.mjs → mp.toutiao.com
Reconcile ─────────┘                                  │
                                                      ├─ Redis：一个账号一把租约
                                                      └─ DB：账号 / 审批 / 会话
```

### 2.1 组件职责

| 组件 | 负责 | 不负责 |
| --- | --- | --- |
| `PublishAccountService` | 账号状态、profile 定位、配额 | 平台页面操作 |
| `PublishApprovalService` | 授权/可下架证据、有效期、撤销 | 判断平台是否已授权 |
| `PublishSessionService` | 登录态、generation、过期暂停 | 保存 Cookie 明文 |
| `PublishLeaseService` | 账号级互斥、续租、释放 | 业务状态判断 |
| `PublishDispatcher` | 拿租约、检查准入、调发布器、落状态 | 写稿、配图 |
| `ToutiaoPublisher` | 组装 job、调用 Node worker、校验回执 | 账号审批、队列调度 |

## 3. 数据模型

### 3.1 `heron_publish_account`

```sql
CREATE TABLE heron_publish_account (
    id                    bigint       NOT NULL,
    owner_id              bigint       NOT NULL COMMENT '系统用户 ID；当前只有一个用户',
    publish_account_id    varchar(64)  NOT NULL COMMENT '平台账号别名，如 toutiao-main',
    platform              varchar(32)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'TOUTIAO',
    display_name          varchar(128) NULL,
    status                varchar(20)  NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/ACTIVE/PAUSED/REVOKED',
    profile_ref           varchar(128) NOT NULL COMMENT 'profile 目录键，不是绝对路径',
    expected_identity     varchar(191) NOT NULL,
    identity_match        varchar(16)  NOT NULL DEFAULT 'EXACT' COMMENT 'EXACT/CONTAINS/REGEX',
    live_enabled          tinyint(1)   NOT NULL DEFAULT 0,
    daily_quota           int          NOT NULL DEFAULT 2,
    min_interval_minutes  int          NOT NULL DEFAULT 60,
    create_dept           bigint       NULL,
    create_by             bigint       NULL,
    create_time           datetime(3)  NOT NULL,
    update_by             bigint       NULL,
    update_time           datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_publish_account_alias (owner_id, platform, publish_account_id),
    UNIQUE KEY uk_publish_account_profile (profile_ref),
    KEY ix_publish_account_owner_status (owner_id, status),
    CONSTRAINT ck_publish_account_status CHECK (status IN ('DRAFT','ACTIVE','PAUSED','REVOKED')),
    CONSTRAINT ck_publish_account_identity CHECK (identity_match IN ('EXACT','CONTAINS','REGEX'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='平台发布账号资源；一行就是一个平台账号';
```

当前只允许一条 `ACTIVE`；服务层拒绝同一 `owner_id + platform` 下的第二条 `ACTIVE`。`platform` 参与唯一键，为以后同一用户添加第二个平台账号留位置，但当前不实现多账号调度。

### 3.2 `heron_publish_approval`

```sql
CREATE TABLE heron_publish_approval (
    id                    bigint       NOT NULL,
    publish_account_id    varchar(64)  NOT NULL COMMENT '平台账号别名，对应 heron_publish_account.publish_account_id',
    scope                 varchar(24)  NOT NULL COMMENT 'PUBLISH/TAKEDOWN',
    evidence_artifact_id  bigint       NULL,
    approved_by           bigint       NOT NULL,
    approved_at           datetime(3)  NOT NULL,
    expires_at            datetime(3)  NOT NULL,
    revoked_at            datetime(3)  NULL,
    note                  varchar(1000) NULL,
    create_dept           bigint       NULL,
    create_by             bigint       NULL,
    create_time           datetime(3)  NOT NULL,
    update_by             bigint       NULL,
    update_time           datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    KEY ix_publish_approval_active (publish_account_id, scope, expires_at, revoked_at),
    CONSTRAINT ck_publish_approval_scope CHECK (scope IN ('PUBLISH','TAKEDOWN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='按账号记录授权与可下架确认';
```

新记录必须填 `expires_at`；历史回填统一给 90 天。`PUBLISH` 和 `TAKEDOWN` 两个 scope 都有效才允许发布。

### 3.3 `heron_publish_session`

```sql
CREATE TABLE heron_publish_session (
    id                 bigint       NOT NULL,
    publish_account_id varchar(64)  NOT NULL COMMENT '平台账号别名，对应 heron_publish_account.publish_account_id',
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
    UNIQUE KEY uk_publish_session_account (publish_account_id),
    CONSTRAINT ck_publish_session_status CHECK (status IN ('VALID','EXPIRED','UNKNOWN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='账号当前登录态';
```

### 3.4 `heron_article_publish_attempt` 改造

复用现有表作为 outbox，不新建 job 表：

```sql
ALTER TABLE heron_article_publish_attempt
    ADD COLUMN channel varchar(16) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL/AUTO' AFTER account_alias,
    ADD COLUMN bundle_sha256 char(64) CHARACTER SET ascii COLLATE ascii_bin NULL AFTER payload_hash,
    ADD COLUMN attempts int NOT NULL DEFAULT 0 AFTER error_code,
    ADD COLUMN next_attempt_at datetime(3) NULL AFTER attempts,
    ADD COLUMN session_generation int NULL AFTER next_attempt_at;

ALTER TABLE heron_article_publish_attempt
    DROP CHECK ck_article_publish_status,
    ADD CONSTRAINT ck_article_publish_status CHECK (status IN
        ('PREPARED','SUBMITTING','SUBMITTED','PUBLISHED','UNKNOWN','FAILED','RECONCILING','RESOLVED','NOT_PUBLISHED'));
```

状态含义：

| 状态 | 含义 |
| --- | --- |
| `PREPARED` | 已冻结载荷，等待调度 |
| `SUBMITTING` | 已拿租约，worker 执行中 |
| `SUBMITTED` | 平台已受理，未确认公开 |
| `PUBLISHED` | 已确认公开，有官方链接 |
| `UNKNOWN` | 点击后不确定，禁止重发 |
| `FAILED` | 点击前失败，可按 `attempts` 重试 |
| `RECONCILING` | 只读对账中 |
| `RESOLVED` / `NOT_PUBLISHED` | 人工处置结果 |

### 3.5 `heron_article_auto_run` 改造

只加一个关联字段，不改唯一键：

```sql
ALTER TABLE heron_article_auto_run
    ADD COLUMN publish_attempt_id bigint NULL COMMENT '当前槽位对应的发布尝试' AFTER version_id;
```

`auto_run` 继续只表达“产稿状态”。`platform_url`、`receipt_json` 等旧字段过渡期保留，新代码不再把它们当发布真相；UI 改读 attempt。

### 3.6 不改的表

- `heron_article_publication`：仍是 `(account_id, external_id)` 唯一，单账号够用。
- `heron_content_account_profile`：继续存文风、受众、栏目；`platforms_json` 只做展示。
- `heron_article_version`：不动。

## 4. 接口与类

### 4.1 `ToutiaoPublisher`

一个类，不是接口加注册表：

```java
public class ToutiaoPublisher {
    PreparedPayload prepare(ArticleDocument document);
    PublishReceipt submit(PublishAttempt attempt, PreparedPayload payload);
    PublishReceipt inspect(PublishAttempt attempt);
    SessionResult verifySession();
}
```

`ArticlePublishTransport` 和 `ToutiaoArticleWorker` 合并进它：

- 一套超时、一套输出大小上限、一套脚本路径。
- 一套 `request.json` / `result.json` 协议。
- 一套官方 URL 校验。
- 敏感日志只记 `attemptId`、`account`、`status`、`code`，不记 Cookie、identity 原文、profile 绝对路径。

### 4.2 Job 与回执

Job：

```json
{
  "attemptId": "123",
  "account": "toutiao-main",
  "mode": "publish",
  "bundleSha256": "...",
  "title": "...",
  "sourceUrl": "...",
  "paragraphs": [],
  "coverFile": "..."
}
```

`mode` 取值：`publish` / `inspect` / `verify`。`verify` 只核对登录身份，不打开编辑器、不提交。`session_generation` 只存在 attempt/DB，不传给 worker，避免把登录态元数据写进临时 job。

回执：

```json
{
  "attemptId": "123",
  "account": "toutiao-main",
  "bundleSha256": "...",
  "status": "submitted",
  "url": "",
  "code": ""
}
```

允许的状态：`submitted` / `published` / `failed` / `need_reauth` / `unknown`；`verify` 模式额外允许 `verified`。

### 4.3 `PublishDispatcher`

```java
public class PublishDispatcher {
    HeronArticlePublishAttempt dispatch(long attemptId, long actor); // 手动同步
    void dispatchPending();                                          // outbox 定时，每拍最多一条
    HeronArticlePublishAttempt reconcile(long attemptId, long actor); // 只读对账
    HeronPublishSession verifySession(String account, long actor);   // 人工触发，不自动跑
    HeronPublishSession bootstrap(String account, long actor);       // 人工 headed 登录
}
```

调度顺序固定：

1. 读 attempt，确认状态可执行；自动 attempt 的 `next_attempt_at` 未到不执行。
2. 校验账号 `ACTIVE`、`live_enabled`、`PUBLISH`/`TAKEDOWN` 审批、session `VALID`、generation 匹配、24 小时配额、最小间隔。
3. 拿账号租约；拿不到返回 409 `publish_busy`。
4. CAS 置 `SUBMITTING`，`attempts = attempts + 1`。
5. 调 `ToutiaoPublisher`。
6. 按回执落状态；释放租约。
7. 点击前失败且 `attempts < 3`，置 `PREPARED` + `next_attempt_at` 退避；点击后 `unknown` 不重试；`need_reauth` 暂停账号。

### 4.4 租约

- Redis key：`heron:publish:lease:<accountId>`。
- 获取：`SET key token NX PX 300000`。
- 续租：每 30 秒比较 token 后续期。
- 释放：任务结束删除；异常由 TTL 兜底。
- 手动、自动、对账、登录 bootstrap 全部先拿同一把锁。
- Redis 不可用时不降级，直接返回 503；不允许“没锁也发”。

## 5. 关键流程

### 5.1 自动产稿

1. 槽位 tick 只负责选题、取证、写稿、冻结、沙箱。
2. 通过灰度后，创建一条 `PREPARED` attempt（`channel=AUTO`、`bundleSha256`、`session_generation`），写回 `auto_run.publish_attempt_id`。
3. 入队随机延迟 0–10 分钟；tick 结束，不在生产事务里点发布。
4. 每 5 分钟 `dispatchPending()` 最多取一条；session 过期、审批缺失、配额或间隔不满足时 attempt 留在 `PREPARED`，内容不丢，也不启动 Chromium。

### 5.2 手动发布

1. `prepare` 创建 `PREPARED` attempt（`channel=MANUAL`）。
2. `submit` 调 `dispatcher.dispatch(attemptId)`，同步等结果；拿不到租约返回 409 `publish_busy`。
3. UI 仍看到同步结果，但底层和自动走同一条路径。

### 5.3 对账

1. `reconcile` 只对 `UNKNOWN` / `SUBMITTING` / `SUBMITTED` 执行。
2. 只检查 profile 存在和账号未被撤销，不检查 `live_enabled`，也不检查审批是否过期；否则关 live/审批到期会锁死 `UNKNOWN`。
3. 调用 `inspect`，只读；`published`/`submitted` 落对应状态，未确认保持 `UNKNOWN`。
4. 对账也要拿租约，避免和新的 submit 撞。

### 5.4 登录 bootstrap 与 verify

1. 运营调用 `POST /heron/article/publish/accounts/{account}/bootstrap`（或等价 CLI），请求会阻塞到人工完成扫码/短信或超时。
2. 先拿租约；拿不到就提示“发布任务占用中”。
3. 启动 headed 浏览器（WSLg 或 noVNC），人工完成登录和身份核对；`login.mjs` 只认 `expectedIdentity`，一致才退出 0。
4. 成功后 `session.generation++`、`status=VALID`，账号保持 `live_enabled=false`，需要再显式激活 live。
5. **不把 verifySession 放进自动槽位**：超过 24 小时未验证直接判 stale 并拒绝发布，人工调用 `verify-session` 或重新 bootstrap；一次成功发布/受理会刷新 `last_verified_at`，不需要为了“保鲜”额外开浏览器。

### 5.5 紧急停发

- 全局：`heron.publish.enabled=false`。
- 账号：`live_enabled=0` 或 `status=PAUSED`。
- 本地：`account.json` 的 `stop=true`，worker 在点击前再读一次。
- 已点击的尝试不自动回滚，仍走人工核对。

## 6. 配置与开关

### 6.1 配置

```yaml
heron:
  news:
    auto:
      enabled: ${HERON_TOUTIAO_AUTO_ENABLED:false}   # 产稿开关
      account: toutiao
      live-enabled: ${HERON_TOUTIAO_AUTO_LIVE_ENABLED:false} # 自动出口开关
      live-sources: [2119000000000000002, 2119000000000000011]
  publish:
    toutiao:
      enabled: ${HERON_PUBLISH_ENABLED:true}
      live-enabled: ${HERON_TOUTIAO_MANUAL_LIVE_ENABLED:false} # 手动出口开关
      allowed-accounts: [toutiao]
      browser-profile-config: /var/lib/toutiao/account.json
      lease-ttl-seconds: 300
      account-registry-enabled: true
      require-approval: true
      max-attempts: 3
      retry-base-minutes: 10
      retry-max-minutes: 120
      retry-jitter-seconds: 120
      session-verify-interval-minutes: 1440
      paused-after-need-reauth-minutes: 1440
      dispatch-batch-size: 1
      dispatch-cron: "0 */5 * * * *"
      auto-enqueue-jitter-minutes: 10
      bootstrap-timeout-seconds: 600
```

账号状态、审批、配额、最小间隔在 `heron_publish_account` / `heron_publish_approval` / `heron_publish_session`；YAML 只保留全局开关、profile 定位和 worker 脚本。

### 6.2 旧配置映射

| 旧配置 | 新配置 |
| --- | --- |
| `HERON_TOUTIAO_AUTO_ENABLED` | `heron.news.auto.enabled`（产稿） |
| `HERON_TOUTIAO_AUTO_LIVE_ENABLED` | `heron.publish.auto.enabled`（自动出口） |
| `HERON_TOUTIAO_MANUAL_LIVE_ENABLED` | `heron.publish.manual.enabled`（手动出口） |
| `heron.news.auto.live-sources` | `heron.publish.auto.live-sources` |
| `heron.news.auto.browser-profile-config` | `heron.publish.toutiao.browser-profile-config` |
| `heron.publish.toutiao.live-enabled` | `heron.publish.toutiao.live-enabled`（手动） |
| `heron.publish.toutiao.allowed-accounts` | 保留为手动白名单；账号状态在 `heron_publish_account` |
| `heron.publish.toutiao.browser-profile-config` | 保留；当前单账号仍用这一个绝对路径 |

当前未引入 `profile-root` / `profile-ref` 的路径拼接；账号表里的 `profile_ref` 只作资源标识，实际 profile 路径仍来自 `heron.publish.toutiao.browser-profile-config`。多账号前必须补 profile-root 解析，否则会共用同一个 profile。

旧键保留一个版作为别名，切换完成后删除。

### 6.3 账号文件

`account.json` 只保留：

```json
{
  "account": "toutiao-main",
  "profileRef": "toutiao-main",
  "expectedIdentity": "",
  "stop": false,
  "selectors": {}
}
```

删除 `approved`、`takedownVerified`、`authorizationRef`。审批以 DB 为准；worker 只检查 `stop` 和选择器完整性。

### 6.4 首次上线顺序

1. 先执行 Flyway 迁移；应用启动后 `PublishAccountBootstrap` 只会登记 `DRAFT` 账号和 `UNKNOWN` session，不会自动发布。
2. 用管理员账号调用 `POST /heron/article/publish/accounts/toutiao/approvals` 两次，`scope` 分别为 `PUBLISH` 和 `TAKEDOWN`；`expiresAt` 必须填未来时间。
3. 在带桌面的环境调用 `POST /heron/article/publish/accounts/toutiao/bootstrap`，完成头条扫码/短信；成功后 generation+1，但 `live-enabled` 仍为 false。
4. 调用 `POST /heron/article/publish/accounts/toutiao/activate`，body `{"liveEnabled":true}`；确认账号 `ACTIVE` 且审批未过期后再开自动线 live。
5. 先用一篇手动稿走 `prepare → submit`，确认回执和最小间隔；再开 `heron.news.auto.live-enabled`。

不要跳过第 2 步直接改 `account.json`：P2 之后 worker 不再认 `approved` 布尔值，dispatch 会在启动 Chromium 前拒绝。

## 7. 分阶段落地

### P1：并发与对账（2–3 天，必须做）

1. 合并 `ArticlePublishTransport` / `ToutiaoArticleWorker` 为 `ToutiaoPublisher`；一套超时、输出上限、脚本路径。
2. 一个 profile 配置：删除自动线和手动线两份 `browser-profile-config`。
3. `PublishLeaseService`：手动、自动、对账、bootstrap 共用一把账号租约。
4. `reconcile` 解绑 `live_enabled`，只读对账始终可用。
5. 启动自检：node、Playwright 模块、Chromium、profile 目录、选择器 JSON；health 暴露 `publisher=UP/DOWN`。
6. 容器加固：去 `privileged`、去 `network_mode: host`、非 root、`cap_drop: ALL`、`no-new-privileges`、独立 profile 卷。

验收：手动和自动同时 submit，只有一个能开 profile；关 live 仍能对账。

### P2：账号生命周期（已实现）

1. 建 `heron_publish_account`、`heron_publish_approval`、`heron_publish_session`。
2. 首次启动只登记 `DRAFT` 账号；不自动激活、不自动授予审批。
3. `account.json` 去掉审批布尔值；worker 只认 `stop`、身份和选择器。
4. 人工 bootstrap 登录；成功后 generation 递增，账号仍保持 live=false。
5. 不自动 verify；超过 24 小时未验证判 stale；`need_reauth` 置 `PAUSED` 并冷却 24 小时。
6. 审批过期/撤销在 dispatch 前拒绝，不启动 Chromium。

验收：审批或 session 过期不会启动 worker；登录到一半不会被发布任务撞；自动线不会为每个槽位额外开浏览器。

### P3：发布队列（已实现）

1. `attempt` 加 `channel`、`bundle_sha256`、`attempts`、`next_attempt_at`、`session_generation`。
2. 自动槽位只产稿、写 `PREPARED` attempt，不再直接调 worker。
3. `PublishDispatcher` 统一发送；手动 `submit` 调同一个 `dispatch`。
4. 自动 outbox 点击前失败按 10/20/40 分钟退避，最多 3 次；手动提交点击前失败直接 FAILED，由用户决定是否再 submit；点击后 `unknown` 不重试。
5. 每 5 分钟最多处理 1 条；自动入队随机延迟 0–10 分钟。
6. UI 按 attempt 展示状态；`auto_run` 只展示产稿状态并带 `publish_attempt_id`。

验收：session 过期时稿子留在队列，不浪费；手动和自动只有一条发布路径；没有“每个槽位开一次浏览器”的高频行为。

### 回滚

- P2 的表只新增；`account-registry-enabled=false` 时退回旧 account.json 路径。注意该回滚不做 DB 审批校验，只用于紧急恢复。
- P3 的 outbox 暂未提供 `outbox-enabled=false` 的旧 tick 直发回滚；如需回滚，先停 `heron.publish.toutiao.enabled`，把 `ready` 槽位人工处置，再回退代码。attempt 字段保留，旧数据仍可读。

## 8. 测试计划

### 8.1 单测

- 租约：获取、续租、过期、token 不匹配、Redis 不可用。
- 账号：非 ACTIVE、`live_enabled=0`、审批过期/撤销、配额超限、最小间隔。
- session：generation 不匹配、EXPIRED、verify 失败。
- dispatcher：`PREPARED → SUBMITTING → PUBLISHED/UNKNOWN/FAILED` 状态机；点击前重试最多 3 次；点击后不重试。
- publisher：回执字段与 attempt 不一致时拒绝；官方 URL 非法时拒绝。

### 8.2 集成

- 手动 + 自动并发：只有一个拿到租约，另一个 409。
- 自动槽位 session 过期：attempt 留在 `PREPARED`，不丢稿。
- 关 live 后 reconcile：仍能确认已发布/未发布。
- 审批过期：dispatch 前拒绝，不启动 Chromium。
- 迁移：现有账号回填成一条 `ACTIVE`；旧 attempt 仍可读。

### 8.3 故障注入

- worker 点击前退出 → `FAILED`，可重试。
- worker 点击后超时 → `UNKNOWN`，不重试。
- profile 缺失 / 浏览器版本不匹配 → `need_reauth`，账号暂停。
- 选择器缺字段 → 启动自检失败，不等到第一次发布。
- Redis 挂 → 租约失败关闭，返回 503。

### 8.4 安全

- 日志不出现 Cookie、profile 绝对路径、identity 原文。
- publisher 非 root、无 DB 凭据、无 host network；做不到独立容器时，至少去特权和独立 profile 卷，并记录残余风险。
- 每个账号一个 profile，不与任何其他账号共享。

### 8.5 当前结果

- `ruoyi-heron` 全量 1763 个测试通过（264 个测试类，0 failures / 0 errors）。
- Node `publish.test.mjs` 5 个用例通过；`publish.mjs` / `login.mjs` 语法检查通过。
- 未执行：Flyway 迁移（本机无 MySQL 客户端和 `HERON_DB_PASSWORD`）；Spring 上下文启动；真实头条 bootstrap/verify；生产容器部署。
- 未验证项不能写成“已验收”：需要部署到测试库后跑一次 Flyway，确认三张新表、attempt 新列和 `publish_attempt_id` 索引。

## 9. 风险与未决

1. **合并发布器有回归风险**：用开关和现有单测兜底，先跑沙箱，再开 live。
2. **Redis 成为强依赖**：租约不可用时失败关闭，这是有意的；需要监控 Redis。
3. **DB 审批不是防应用被攻破的边界**：它解决审计和过期，不解决“应用自己改库”。如果威胁模型包含应用被攻破，再加签名 job 或独立审批服务。
4. **容器网络隔离在 WSL 下可能受限**：最小方案是去掉特权和 host network；更彻底的做法是独立 publisher sidecar。
5. **账号别名**：建议从 `toutiao` 改为 `toutiao-main`，但会涉及历史数据；可以先用旧别名回填，再单独做重命名。
6. **单账号是否长期够用**：如果 6–12 个月内要开第二个号，P2 的账号表已经能承载；不需要 binding。但多账号前必须先补 `profile-root` 解析，不能让两个平台账号共用一个 profile。
7. **防封号不是“零风险”**：日配额 2、最小间隔 60 分钟、点击前最多 3 次退避是保守默认值，不等于平台不会风控。上线后先观察 1–2 周，出现验证码/异常登录就立即把 `live-enabled` 关掉并暂停账号，不要靠重试“顶过去”。
8. **headed bootstrap 的部署限制**：生产 Docker 容器默认没有显示服务；`login.mjs` 需要 WSLg、noVNC 或远程桌面。没有显示环境时只能在有桌面的机器登录后把 profile 卷同步过去，不能在容器里 headless 扫码。
9. **迁移未执行**：本次只写了 Flyway SQL，没有在真实 MySQL 跑过；`DROP CHECK` 和新增列的顺序需要在测试库先验证。

## 10. 验收清单

- [x] 只剩一个 `ToutiaoPublisher`，不再有第二份 worker 调用。
- [x] 自动和手动读同一个 `browser-profile-config`，没有两份 profile 配置。
- [x] 手动 + 自动并发 submit，只有一个拿到租约，另一个 409。
- [x] 关 live 后 `reconcile` 仍可执行，`UNKNOWN` 能闭环。
- [x] session 过期时自动槽位不丢稿，attempt 留在 `PREPARED`。
- [x] 审批过期/撤销在 dispatch 前拒绝，不启动 Chromium。
- [x] 启动自检能在 node/Playwright/Chromium/profile/登录脚本缺失时直接报 DOWN。
- [x] 自动线不在每个槽位额外 `verifySession`；need_reauth 冷却账号。
- [x] 点击后 `UNKNOWN` 不自动重试；点击前最多 3 次退避。
- [ ] Flyway 迁移在测试库执行通过。
- [ ] 生产 bootstrap 在 WSLg/noVNC 桌面完成一次真实登录。
- [ ] 生产容器去 `privileged` / host network / root 的加固验证。

## 参考

- [热点图文线：自动产出与头条出口](2026-12-03-hot-article-auto-toutiao-operations.md)
- [发布账号与多平台绑定设计](2026-12-11-publish-binding-multi-platform-design.md)（未来参考，不实施）
- 现有发布链路：`ArticlePublishService`、`ArticlePublishTransport`、`ToutiaoArticleWorker`、`data/tools/toutiao/publish.mjs`
- 现有账本：`V20261204181000000__article_v2_platform.sql`、`V20261203170000004__article_automatic_run.sql`
