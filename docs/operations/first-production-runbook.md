# Heron 首次真实生产手册（图文 / Vibe 视频）

> 2026-12-17。面向首次在本地或生产环境把两条线真正跑起来的人：先配环境，再看开关，最后按入口启动并核对闸与产物。
> 架构与题材规则见 [双生产线架构](../architecture/dual-line-production-architecture.md)；业务规则以 [业务规格](../plans/2026-10-29-heron-business-spec.md) 为准。

## 1. 环境准备

### 1.1 必须齐备

| 依赖 | 用途 | 检查 |
| --- | --- | --- |
| JDK 21、Maven 3.9+ | 后端构建与启动 | `mvn -v` |
| MySQL 8（开发 `3307`，库 `heron_dev`；生产 `3307`，库 `heron_prod`） | 业务与 Run/Task/产物元数据 | `mysql -h 127.0.0.1 -P 3307 -u root -p -e "select 1"` |
| Redis（`application-dev.yml` 端口 `6380`；生产 db 1，继承同端口） | Sa-Token / Redisson / 发布租约 / 配置缓存 | `redis-cli -p 6380 -a $HERON_PASSWORD ping` |
| Node ≥ 22、FFmpeg、FFprobe | 新闻图文渲染、Vibe 视频渲染 | `node -v`、`ffmpeg -version` |
| `data/tools` 依赖 | HyperFrames 等本地渲染工具 | `npm --prefix data/tools ci` |
| `heron-ui` 依赖 | 前端开发与类型检查 | `cd ../heron-ui && pnpm install` |

### 1.2 密钥与模型（写入仓库根 `.env`，已在 `.gitignore`，不要提交）

复制 `.env.example` 填写。**图文最小可用集**：

- `HERON_PASSWORD`（开发库/Redis 口令）、`HERON_DB_PASSWORD`（不同再填）。
- `HERON_REAL_MODEL_KEY` / `HERON_REAL_MODEL_BASE` / `HERON_REAL_MODEL`：作者模型（默认 `deepseek/deepseek-v4.1-flash`）。
- `HERON_REVIEW_MODEL`：独立语义审稿模型，**必须与作者模型不同厂商或型号**（默认 `z-ai/glm-5.3-flash`）；未配或与作者相同会得到 `reviewer_model_not_configured` / `reviewer_model_not_independent`，审核终态只能 `NEEDS_REVIEW`。
- 图源：`PIXABAY_API_KEY`、`ARTICLE_IMAGE_CONTACT`（Wikimedia User-Agent）；出网代理 `HERON_NETWORK_PROXY` 与 `heron.network.proxy-hosts`。
- 可选：`HERON_FIRECRAWL_API_KEY`、`HERON_CRAWL4AI_API_KEY`（正文抓取兜底）；`HERON_JEV_API_KEY` / `HERON_JEV_MODEL`（结构判断，停用时启动加 `--heron.jev.enabled=false`）。
- AI 插画（可缺省，缺省该段降级检索链）：`ZHIPU_API_KEY`、`MODELSCOPE_API_KEY`、`AGNES_API_KEY`、`CF_ACCOUNT_ID` + `CF_AI_TOKEN`、`MAGPIE_BASE_URL` + `MAGPIE_API_KEY`。

**Vibe 最小可用集**：上述模型与 `HERON_REAL_MODEL_*` 必填；Node/FFmpeg/FFprobe + `data/tools`；`HERON_HYPERFRAMES` 默认 `./data/tools/node_modules/hyperframes/bin/hyperframes.mjs`（以 `heron.production.hyperframes` 为准）。开发机 Windows 直跑时 `heron.production.guard-enabled=false` 已设；生产 Linux 保持 `true`。**镜头生产还需启动加 `--heron.agent.enabled=true`**（装配 AgentScope 镜头 Agent，使用 `heron.model.*` 即作者模型）；创意视觉审稿另需系统配置 `heron.model.quality-vision-name` 指向**已获用户白名单授权的视觉模型**，否则 `creative_review_unavailable`；不要使用未授权模型，也不要重启带活跃 Run 的服务（会落 `external_outcome_unknown`）。

**真实发布最小可用集**（今日头条图文）：`SA_TOKEN_JWT_SECRET`（生产必填）；发布账号在系统内 `bootstrap` + 人工审批 + 激活登录态；`heron.publish.toutiao.enabled=true`、`live-enabled` 与 `HERON_TOUTIAO_MANUAL_LIVE_ENABLED` / 自动线 `HERON_TOUTIAO_AUTO_ENABLED` 按需显式开启；`heron.article.quality.publish-gate-mode=ENFORCE`（生产已设）。

## 2. 开关与实际生效值（先核对，再启动）

`ruoyi-modules/ruoyi-heron/src/main/resources/heron-production.yml` 只是**基线默认**（Worker/Vibe/自动线全关）。`application-dev.yml` 覆盖本机开发值，`application-prod.yml` 先 `spring.config.import` 开发配置再叠加生产差异。**不要只看 `heron-production.yml` 判断开关。**

| 开关 | `heron-production.yml` 基线 | 开发 `dev`（Windows） | 生产 `prod` | 说明 |
| --- | --- | --- | --- | --- |
| `heron.production.worker-enabled` | `false` | `true` | 继承 `dev`=`true` | DAG/生产 Worker |
| `heron.production.dag-enabled` | 跟随 worker | `true` | 继承 `true` | DAG 调度 |
| `heron.production.creative-engine-enabled` | `false` | `true` | 继承 `true` | 视频新任务入 `vibe_video` |
| `heron.vibe.pipeline-enabled` | `false` | `true` | 继承 `true` | 视频流水线与 5 个 pipeline bean |
| `heron.agent.enabled` | 无（`AgentRuntimeConfig` 条件装配，默认不装配） | 未设（默认 `false`；跑视频镜头需启动加 `--heron.agent.enabled=true`） | 按需显式开启 | 开启后装配 AgentScope `Model`（读 `heron.model.*`）；未开时 `opening.render` 报 `creative_scene_unavailable` |
| `heron.model.quality-vision-name`（`sys_config`） | 无默认 | 开发库有旧值（`deepseek/deepseek-v4-flash-vision-exp`，**不在已批准模型白名单内，需用户授权后才能用**） | 以部署配置为准 | 创意审稿视觉模型；缓存是 Redis 哈希 `sys_config` 的 field，改库后须同步清该 field |
| `heron.vibe.auto.enabled` | `false` | `false` | 继承 `false` | Vibe 自动槽位（需 cron 列表） |
| `heron.vibe.knowledge-sources[].auto` | 全 `false` | `how-to-live-better=true` | 继承 `false`？见下 | 逐源准入，仍受 `auto.enabled` 控制 |
| `heron.news.auto.enabled` | 无 | `false` | `${HERON_TOUTIAO_AUTO_ENABLED:false}` + cron 11/17 点 | 图文自动线 |
| `heron.news.auto.live-enabled` | 无 | `${HERON_TOUTIAO_AUTO_LIVE_ENABLED:false}` | 同左（默认 false） | 自动线真实发布 |
| `heron.topic.engine.*-consumer-mode` | 无 | `LEGACY`（图文/视频） | 继承 `LEGACY` | `TOPIC` + 对应 allowlist 才从 Decision 自动启动 |
| `heron.publish.adapter` | `sandbox` | `sandbox` | 继承 `sandbox`（真实发布需显式改） | 发布出口 |
| `heron.publish.toutiao.enabled` | 无 | 默认 | `${HERON_PUBLISH_ENABLED:true}` | 头条发布适配器总开关 |
| `heron.publish.toutiao.live-enabled` | 无 | 默认 | `${HERON_TOUTIAO_MANUAL_LIVE_ENABLED:false}` | 真实当前头条出口 |
| `heron.publish.toutiao.require-approval` | 无 | 默认 | `${HERON_PUBLISH_REQUIRE_APPROVAL:true}` | 账号审批 |
| `heron.article.quality.publish-gate-mode` | 无（Java 默认 `SHADOW`） | 未覆盖 | `ENFORCE` | 自动真实发布必为 `ENFORCE` + 独立审稿 |

> 生产 `application-prod.yml` 的 `heron:` 块只覆盖了上述部分键，其余 `dev` 键（含 `vibe.knowledge-sources`、`topic.engine`、`production.*`）按导入继承。上线前请以实际进程 `/actuator`/配置导出或启动日志核对；需要生产独立值时在 `application-prod.yml` 显式写出，不依赖导入顺序。

## 3. 启动

### 3.1 本地开发

```powershell
# 仓库根：后端构建（jar 被本机正在运行的进程占用时先停掉旧进程，否则 repackage 会报 heron.jar 重命名失败）
mvn -Pdev -pl ruoyi-admin -am package
java -jar ruoyi-admin/target/heron.jar
```

后端监听 `http://localhost:8085`，数据源指向 `heron_dev`（3307），Flyway 启动时自动执行未应用的迁移（不要手改已应用迁移）。前端 `cd ../heron-ui && pnpm dev`，`/dev-api` 代理到 8085；登录 `admin` 凭据见本机 `.env`/开发记录。

- 跑 Vibe 视频镜头阶段时加 `--heron.agent.enabled=true`（见 §1.2/§4.2）。
- **有活跃 Run 时不要停服/重启**：中断中的调用会被记为未知，任务按 `external_outcome_unknown` 失败且不可重试。

### 3.2 生产（WSL2 + Cloudflare 隧道，当前部署约定）

- 切到 `prod` profile；`heron_prod` 库、Redis db 1，`SA_TOKEN_JWT_SECRET` 由部署注入，`spring.servlet.multipart.location` 指向 `/heron/server/temp`，渲染相对路径以 `/heron` 目录为工作目录。
- WSL 不自启，需手动拉起；公网隧道回源必须是 `http://127.0.0.1:80`（不能写 container 名）。
- 容器/环境变量模板见 `script/docker/prod/.env.example`；不要提交真实密钥。生产真发前先确认 `HERON_PUBLISH_REQUIRE_APPROVAL=true`、账号已 bootstrap/审批/激活、`HERON_PUBLISH_ENABLED` 与实际出口一致。

## 4. 两条线如何真正启用

### 4.1 图文线

1. **人工选题（最快验证）**：登录前端 → 选题雷达/图文工作台 → 填标题、证据来源（新闻 URL+CSS 选择器；数据集/趋势填数据集键；知识包填包 id + 选定条目 ID 与版本）→「题材策略」可留空自动或人工选（弹窗展示读者、角度、行文、证据、配图、适用格式、避坑）→「文章格式」可留空（后端按题材推荐）→ 启动。对应 API：`POST /heron/article/projects/{id}/production-runs`（或 Decision：`POST /heron/topics/decisions/{id}/article-runs`，可传 `topic`）。
2. **选题池自动**：把 `heron.topic.engine.article-consumer-mode` 设为 `TOPIC` 并把账号加入 `article-account-allowlist`；先产出 `ELIGIBLE` 的 ARTICLE Decision。传统自动线另开 `heron.news.auto.enabled=true`（`HERON_TOUTIAO_AUTO_ENABLED=true`）与 cron。
3. **观察**：运行详情看 6 阶段状态、耗时、模型调用账本（输入/输出 Token、耗时）；阶段重试弹窗中 `quality.audit` 输出会带 `verdict`（READY / READY_WITH_WARNINGS / NEEDS_REVIEW / BLOCKED）、原因、阻断/警告计数与下一步动作。
4. **发布**：默认 `sandbox`（`ArticleSandboxPublisher` 校验 ZIP 指纹、文件集合、图位字节与许可清单，回执不是平台成功）。真实发布：配置头条账号审批/登录态 → 设置真实出口与 `live-enabled` → 走 `ArticlePublishAdmissionService`（内容 SHA、最新版本、视觉授权、FACT/EDITORIAL 独立审稿；自动还需 `ENFORCE`）。

### 4.2 Vibe 视频线

0. **启动前提**：进程以 `--heron.agent.enabled=true` 启动；创意视觉审稿需要 `heron.model.quality-vision-name` 指向**用户已批准的视觉模型**（调用前先核对白名单，未授权立即停下并说明）。真实验证走项目化入口 `POST /heron/projects/{id}/runs`；旧 `POST /heron/auto/run` 不建项目，只留作历史入口。
1. **人工**：视频工作台/项目页创建题目并运行（按当前版本 `kind` 选证据来源）；或选题雷达对 `VIDEO` Decision 点「启动 Vibe」→ 弹窗可选视频题材（留空按冻结来源类型路由；来源：NEWS→NEWS_EXPLAINER、DATASET→DATA_BOARD、TREND→TREND_INSIGHT、KNOWLEDGE_PACK→KNOWLEDGE_EXPLAINER）。
2. **选题池自动**：`heron.topic.engine.vibe-consumer-mode=TOPIC` + `vibe-account-allowlist`。
3. **槽位自动**：`heron.vibe.auto.enabled=true` + `slots`（cron，秒开头 6 段）+ 需要的 `heron.vibe.knowledge-sources[].auto=true`；`confirm-enabled=false` 保持在待确认，人工审片后发布。
4. **证据前提**：
   - 新闻：冻结 HTTPS 正文且 `bodyStatus=FETCHED`，否则 `topic_source_url_missing` / `topic_vibe_evidence_body_pending`。
   - 趋势：冻结 `trend` 来源条目（数据集键），不要求新闻 URL。
   - 知识包：必须已选定条目（`topic_source_entries_missing`）。
   - 数据集看板：Decision `reasonJson.videoSelection` 需冻结 `story`（story/1）；否则 `topic_vibe_story_missing`（不会误走新闻路径）。
5. **发布**：视频保留现有发布适配器（沙箱/抖音 CLI 等），沙箱同样不代表平台成功；真实出口需账号与审批。

## 5. 常见具名闸与处理

| 错误码 | 含义 | 处理 |
| --- | --- | --- |
| `topic_source_url_missing` / `topic_vibe_evidence_body_pending` | 新闻图文或视频缺冻结 HTTPS 正文/正文未抓取 | 补来源条目并抓取正文到 `FETCHED` |
| `topic_source_evidence_missing` | 非新闻来源缺冻结条目 | 补齐 dataset/trend/knowledge 来源条目 |
| `topic_source_entries_missing` | 知识包没有冻结条目 | 解析来源时选定条目，不把整包当证据 |
| `topic_vibe_story_missing` | 数据集看板缺冻结故事 | 先冻结 `videoSelection.story`（或走项目页确认故事） |
| `topic_vibe_genre_mismatch` / `topic_vibe_genre_invalid` | 人工题材与来源类型不冲/未登记 | 按来源类型选择对应题材或留空自动 |
| `article_semantic_retry_required` (503) | 独立复核批次失败/未完成 | `quality.audit` 可重试；成功批次结论与内容检查点保留，未改动主张增量复用 |
| `article_auto_quality` / `article_auto_claim_gate` | 质量闸或证据闸未过 | 看运行详情 `verdict` 与 QUALITY/REPAIR_TRACE 产物结构化问题，定位段落修复 |
| `article_image_rights` / `article_image_changed` | 图片授权不明或审核→组包指纹漂移 | 换有明确许可的图源或重跑对应阶段 |
| `article_publish_quality_not_ready` / `article_publish_review_not_independent` | 发布准入未过 | 补齐独立审稿模型/人工审稿与质量决策 |
| `brief_evidence_pending` / `news_script_source` | 视频制作单证据未齐或选中的正文定位不到 | 按视频工作台「待补证」提示补来源或正文 |
| `duplicate_topic` | 与近期已发布作品重复 | 换选题或按策略窗口处理 |
| `article_auto_plan` | 策划输出不合规（`cover_brief.promise/visual/avoid` 等） | 不合规字段已先归一化；仍报错时看逐字段原因（长度 8–60、`visual` 须 2–5 个英文/数字检索词）重跑 `editorial.plan` |
| `article_auto_visual_gate_failed` | 程序化视觉含未绑定数字、排版溢出/裁切或渲染质量未过 | 数字须显式出现在标题/标注或与证据同量纲（正号 `+` 容差）；仅显示元素进数字闸；`textKind` 只排 `labels`；溢出来自 `visual_title`/标签长度 |
| `article_auto_image_missing` | 某段候选图不可读或与已选图重复 | 程序化配图（`provider=programmatic`）免感知 dHash 去重、封面可复用唯一候选；正文槽位仍须互异，其余图源按 dHash ≤6 判重 |
| `creative_scene_unavailable` (503) | 镜头生产需要的镜头 Agent / `Model` Bean 未装配 | 启动加 `--heron.agent.enabled=true` 后重试 `opening.render`（保持 `heron.model.*` 在白名单内） |
| `creative_review_unavailable` (503) | 缺视觉审稿模型（或审稿图缺失） | 配置已获授权的 `heron.model.quality-vision-name`；未授权时不要绕过闸门 |
| `creative_review_invalid` | 视觉评委结论多次解析不合格 | 按 `review_parse_failure` 失败关闭处理，重试/换授权模型；不烧镜头返工预算 |
| `creative_contract_invalid`（`EvidenceLedger: 列表为空`） | 旧手工证据缺 `contentSha256` 等现行冻结契约字段 | 使用带正文的候选/冻结证据；旧 2026-12-03 夹具需补数据后才可用 |
| `news_audio_failed`（拼轨实测与逐句累加偏差超 200ms） | 讲解音轨补窗/拼接不正确 | 已按逐句窗口 `endMs-startMs` 补窗后再 `concat`；重试 `director.main` |
| `run_task_missing` | 旧 `POST /heron/auto/run` 入口没有项目，`projectId` 为空 | 改用项目化入口 `POST /heron/projects/{id}/runs` |

## 6. 验证命令（交付前必跑）

```powershell
# 后端：编译全仓（jar 正被运行时只做 compile）
mvn -o -q -pl ruoyi-admin -am -DskipTests compile
# 后端回归门禁（*GuardTest / *RegressionTest）
bash script/bin/guard-tests.sh
# 本轮关键测试
mvn -o -q -pl ruoyi-modules/ruoyi-heron -am -Dtest="ArticleTopicStrategyTest,ArticleGateVerdictTest,TopicVibeLaunchServiceTest,ArticleQualityReviewServiceTest,ArticleStageServiceTest,ArticleLaunchServiceTest" -Dsurefire.failIfNoSpecifiedTests=false test
# 迁移编号
bash script/bin/check-migration-versions.sh
# 前端
cd ../heron-ui; pnpm exec vue-tsc --noEmit
pnpm exec oxlint src
pnpm exec vitest run src/views/heron/article/work/launch.test.ts src/views/heron/article/studio/review-notes.test.ts
```

## 7. 首次真实产出的验收清单

- [ ] 一篇文章：人工/选题池启动 → 6 阶段 `succeeded` → `quality.audit` 输出 `verdict` 为 `READY` 或 `READY_WITH_WARNINGS` → 冻结版本 → Sandbox 发布回执 → 打开预览确认封面/配图/信息图与图注可显示。
- [ ] 再两篇不同题材（如 `PRACTICAL_GUIDE` 与 `DATA_STORY`）确认格式/段数/配图/阈值随题材不同。
- [ ] 同篇修订一次：仅改一段 → `SEMANTIC` 输出 `reusedClaims > 0` 且 `complete=true`。
- [ ] 一条 Vibe 视频：四类路径各起一个 Run（至少一条完整渲染到 `finalize.main`）；审片能定位具体镜头与问题；成片可播放；Sandbox/发布适配器有回执。
- [ ] 运行详情核对模型调用账本、耗时、失败节点原因；记录到交付报告，不以单测替代真实产出。
