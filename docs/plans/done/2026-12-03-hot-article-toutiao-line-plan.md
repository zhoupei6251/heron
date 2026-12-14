# 热点图文线（今日头条） Implementation Plan

> **For Claude:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 从已有热点证据生产可审、可追溯的配图文章；验证发布出口后，再按来源灰度开启头条自动发布。

**Architecture:** 图文和 Vibe 视频是独立产出，共享热榜证据、OSS 和模型基建。文章有自己的成稿快照和稿件指纹；图源、内容审核与不可逆的发布操作分别设闸。现有视频发布接口、配置和历史数据保持兼容。

**Tech Stack:** Java 21、Spring Boot、Jackson 3、MyBatis-Plus、Flyway、基座 OSS、Node/Playwright、JUnit 5。

---

依据：[确认版设计](../2026-12-03-hot-article-toutiao-line-design.md)、[图源和发布参考](../../reference/root/gpt_4.md)。以下里程碑按依赖顺序交付；每段先写失败测试，默认不调用真实模型、不操作头条账号。提交只在显式授权后执行。

### Task 1: 成稿结构闸（本次起步）

- 新建 `ruoyi-modules/ruoyi-heron/src/test/java/org/dromara/heron/service/ToutiaoArticleContractTest.java`。按 `title`、`paragraphs[{text,image?}]`、`cover_asset_id` 造一份样稿；`image` 为 `{asset_id,caption}`，ID 用十进制字符串，避免 Node/浏览器把雪花 ID 转成浮点数。验证合法稿、长度边界、缺图/重复图、非法 ID 和未知字段。
- 跑 `mvn -pl ruoyi-modules/ruoyi-heron -am "-Dtest=ToutiaoArticleContractTest" "-Dsurefire.failIfNoSpecifiedTests=false" test`；首次预期只有新契约缺失。
- 新建 `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/service/contract/ToutiaoArticleContract.java`。跟随 `NewsScriptContract.violations` 的纯校验形状，给出字段路径与失败原因，不改稿、不写文件。标题 1–30、正文 800–1,500 Unicode 码点；正文 3–6 张不同图片，个别段可无图，封面不计正文图数，可使用正文图。图片真实性、授权、署名、审核和发布均不在结构闸的结论内。
- 重跑定向测试；再和 `NewsScriptContractTest` 一起跑，确认没有改变视频稿件契约。

### Task 2: 候选 → 图文工作单 → 沙箱审稿

- 先查 `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/mapper/HeronNewsCandidateMapper.java` 的认领、在制和已发语义。复用候选证据读取，不复用视频工作的 `active_task_id` / `published_at` 写入；同一候选是否适合跨渠道产出由各自产线判定，不能因图文失败锁死视频。
- 写工作单持久化测试：候选重复创建幂等；审批与快照 SHA-256 对应；编辑形成新版本，旧审批不能给新版本放行。相关实现落 `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/domain/HeronArticleWork.java`、`domain/HeronArticleVersion.java`、对应 `mapper/*Mapper.java`，及同模块 `service/impl/`。SQL 单独走 `ruoyi-admin/src/main/resources/db/migration/`，生成 17 位 UTC 毫秒版本，不动既有迁移。
- 优先以人工提交样稿贯通沙箱审稿。实际写稿和内容审核接入时复用 `service/impl/shared/support/OpenAiModelClient.java`，从已冻结的出处取证，不把热榜摘要当正文，也不把模型自审当事实来源。

**已实现的沙箱接口（`/heron/articleWork`）：**

| 方法与路径 | 请求与结果 |
| --- | --- |
| `POST /from-candidate/{candidateId}` | 无请求体。同一候选重复建单返回同一工作单，冻结建单时的候选线索，不更新视频认领。 |
| `GET /{id}` | 工作单详情、候选线索和 `latestVersionId`。 |
| `POST /{id}/versions` | `{ "expectedLatestVersionId": null, "article": {...} }`；首版传 `null`，后续填读到的最新版本 ID。返回冻结内容、版本 ID 和 `contentSha256`。缺图草稿可存。 |
| `GET /{id}/versions`、`GET /{id}/versions/{versionId}` | 分页版本元数据、单版冻结内容和审稿结果。 |
| `POST /{id}/versions/{versionId}/sandbox-review` | `{ "contentSha256": "…", "decision": "approved", "reason": null }`；`rejected` 必须填理由。通过须满足成稿结构；结论仅对当前指纹有效。 |

权限由基座分配 `heron:articleWork:query/add/edit/review`，不默认授予任何角色；可操作范围限工作单所有者或超管。新版本从 `pending` 开始；`sandbox_approved` 不是事实核验、图片授权或真实发布的批准。接口不调用真实模型或平台。需由 Flyway 先安装图文表及权限迁移。

### Task 3: 搜图、版权与文章组装

- 搜图结果是候选，不等于授权。Openverse 首版只接受可回查 Wikimedia Commons 的 CC0 或 CC BY 图，核对原文件、许可证据与署名；有额外限制或复杂自定义署名时拒绝。Pexels 按图片 ID 回查原页和摄影师，`PEXELS_API_KEY` 只送 Pexels API。两边都只走受控 HTTPS，拒绝私网、重定向、超限和坏图；不需要凭据的 Openverse 可匿名查询。
- 复用 `ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/service/impl/shared/media/MediaAssetStorage.java` 的真图校验，不修改视频素材许可白名单或把 Pexels 伪装为 `OWNED`。文章版权凭据与归属先冻结在 `assets.json`，本阶段 ZIP 不登记到 OSS；接真实发布前再持久化并绑定整个文章包指纹。
- 用 SHA-256 和 64 位 dHash 拦截完全相同与常见缩放变体；将来源、许可、署名、段落位置、尺寸和字节指纹写入清单。不能满足成稿结构或任意一项版权闸时，不返回半套文章包。图库图只作「资料图」，不充当事件证据。

**接口（`/heron/articleWork`，要求查询和编辑权限）：**

| 方法与路径 | 请求与结果 |
| --- | --- |
| `GET /{id}/image-search?provider=openverse&query=solar` | `provider` 为 `openverse` 或 `pexels`，返回最多 12 条候选；结果本身不作为许可证明。 |
| `POST /{id}/versions/{versionId}/bundle` | 发送 `{ "picks": { "1": {"provider":"pexels","id":"2014422"}, "2": {...}, "3": {...} } }`，键必须覆盖稿件的封面和正文所有引用 ID（封面复用正文只填一次）。返回 ZIP。 |

数据库仍保存稿件版本 JSON。导出时生成 `article.md` 作为可编辑的中间稿，`assets.json` 记录版权和图片放置关系（单独封面在清单中标记）；HTML 从同一份 Markdown 渲染，图片在 ZIP 内使用相对路径。下载包不覆盖已有稿件、不表示批准发布。中间稿可经 `POST /heron/articleWork/{id}/versions/import-markdown` 导回为新版本（导出与解析同一编解码器，往返测试保证不改稿；封面留空沿用上一版）。冻结包在配置对象存储时另存一份并绑定 `bundle_sha256`，库内副本仍是读取源。

### Task 4: 发布沙箱、回执与账号灰度

- 本地沙箱独立于 `PublishRequest` 和视频发布尝试。冻结成功的 ZIP 以内容 SHA-256 和包 SHA-256 双绑定保存在 `heron_article_sandbox_bundle`（不超过 8 MiB）。提交只读取冻结包，未再向图库请求。当前稿件须处于 `sandbox_approved` 且仍是工作单最新版本。
- 首版用确定性的 Java 本地模拟器验证 Markdown、HTML、封面标记、正文配图顺序及图片清单指纹，不启动浏览器或网络客户端。声明仅演练 `aiGenerated=true`、`original=false`；`publishSource=sandbox`、`platformPublished=false`，不写作品 ID、链接或真实发布事实。
- `started` 已持久化才执行；执行和回执提交之间发生异常则保留 `unknown`（进程中止可能保留 `started`），不会自动重试。同账号同槽位重放返回原尝试；不同输入用同槽位会被拒。数据库唯一键限制一账号一个未决尝试，工作单尚有未决或已完成时不可再次提交。人工核对解除必须确认执行停止、匹配包指纹、有理由且至少等 120 秒；`not_submitted` 释放账号/工作单，但旧槽位永久保留。没有自动补发。

**启用方式（默认关闭，沙箱账号别名不是平台账号）：**

```yaml
heron:
  article:
    sandbox:
      enabled: true
      accounts:
        sandbox-one: [123] # 存在于工作单冻结线索中的候选来源 ID
```

权限须经基座显式分配 `heron:articleWork:query` 和 `heron:articleWork:publishSandbox`，仍受工作单所有者/超管范围限制。关闭后不接受新冻结或提交；历史读取和未决核对仍可用。`sourceId` 既要在账号允许清单里，也要存在于工作单冻结线索；无可核验来源的手录候选不会自动放行。

**接口**（前缀 `/heron/articleWork/{id}/versions/{versionId}/sandbox`）：

| 方法与路径 | 请求与结果 |
| --- | --- |
| `POST /bundles` | 传 `{ "picks": {...} }`，返回冻结包 ID 与两种 SHA-256。此步会调用配置过的图库；不连接头条。 |
| `GET /bundles/{bundleId}` | 下载冻结的原始 ZIP 供核对。 |
| `POST /attempts` | `{ "bundleId": "…", "bundleSha256": "…", "account": "sandbox-one", "sourceId": 123, "slotKey": "2026-12-03-am" }`，返回账本状态。`slotKey` 为调用方提供的演练标识，不是已启用的定时调度。 |
| `GET /attempts`、`GET /attempts/{attemptId}` | 查询版本下的尝试、回执和核对记录。 |
| `POST /attempts/{attemptId}/resolve-not-submitted` | `{ "bundleSha256": "…", "stopped": true, "reason": "…" }`，只核对未决尝试，不让其变成真实发布。 |

**自动链路与真实 worker**：见[运维和验证说明](../2026-12-03-hot-article-auto-toutiao-operations.md)。已接入自动写作、配图、灰度和 Playwright 官方后台出口；仍未连接真实头条账号，未验证实际生产页面，也未自动下架。真实接入前须确认平台授权和账号主体；即使只在真实后台填表也可能生成草稿。沙箱 ZIP 以 MySQL 为读取源，配置对象存储时另存一份作审计取证，仍不是生产资产仓库。

**本地迁移验证（2026-12-03）**：`heron_dev` 原停在 `20261203170000000`，三条未应用的图文迁移顺延为 `20261203170000001`–`20261203170000003`。首次执行发现版本审核 `CHECK` 缺右括号；修正后，经确认清理失败留下的空表和失败记录，用项目 Flyway 配置重跑，3 条全部成功，校验通过，再跑应用 0 条，未改成功迁移校验和。确认 4 张 InnoDB 表、5 项权限且未自动授权；本地事务验证稿件/包指纹回读、重复建单、账号串行锁、未决工作单保护、槽位幂等和回执约束，测试数据已全部回滚。未启动应用或调用外部平台。
