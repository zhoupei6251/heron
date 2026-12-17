# Heron 2026-12-17/18 真实产出链路验证报告

> 本轮在开发环境（`8085` / `heron_dev`）用真实模型跑通「热点图文」与「Vibe 知识视频」的新 DAG 入口，记录每一道闸的实测结果、已修复的阻塞缺陷与仍然阻塞的外部条件。
> 相关文档：[首次真实生产手册](../operations/first-production-runbook.md)、[双生产线架构](../architecture/dual-line-production-architecture.md)、[交付架构](../architecture/2026-12-16-article-video-delivery-architecture.md)。

## 0. 结论摘要

| 事项 | 状态 | 事实 |
| --- | --- | --- |
| 图文真实 Run 前置 5 阶段（研究→策划→写作→配图） | 已完成 | 2026-12-17 20:06–20:31 全部 `succeeded`，真实产物已落盘 |
| 图文真实 Run 质量终态 | 未完成（闸门诚实拒绝） | `quality.audit` 3 次尝试均未过编辑线（82/73、81/74，阈值均为 78），`bundle.freeze` 被阻断；未发布 |
| 图文链路阻塞缺陷修复 | 已完成并提交 | 8 个真实 run 依次暴露 5 处代码缺陷（覆盖策划封面、视觉数字闸、程序化绘图排版、程序化配图去重），全部修复并带回归测试；剩余失败均为模型输出/质量闸 |
| Vibe 视频真实 Run 规划链路（brief→evidence→director→voiceover→visual→storyboard） | 已完成 | 2026-12-17 22:56–2026-12-18 00:09 全部 `succeeded`；配音音轨 15 句逐句补窗通过、15 镜分镜与声明式场景规划完成 |
| Vibe 视频开场渲染 `opening.render` | 部分完成 | 开启 `--heron.agent.enabled=true` 后第一个镜头（s1）声明式渲染成功（12.2 秒、766,013 字节）；随后在创意视觉审稿处停止 |
| Vibe 视频创意视觉审稿 | **被外部环境阻塞** | 审稿需要 `heron.model.quality-vision-name` 指向的视觉模型；开发库现值为 `deepseek/deepseek-v4-flash-vision-exp`，不在用户 2026-12-09 批准的白名单内，未获授权，停止继续调用（详见 §3.4 合规披露） |
| 真实发布（今日头条） | 暂缓 | 没有走完质量终态的图文与成片视频，未触碰头条真实发布出口 |
| 自动化回归 | 已完成 | `guard-tests.sh` 127 个测试 0 失败；迁移编号检查通过（62 个脚本） |

## 1. 环境与版本

- 后端：`ruoyi-admin/target/heron.jar`，`--spring.profiles.active=dev --server.port=8085 --captcha.enable=false`（`-Pdev` 构建）。
- 数据库：MySQL `127.0.0.1:3307` / `heron_dev`；Redis `127.0.0.1:6380`（`application-dev.yml` `spring.data.redis.port`）。
- 业务模块提交：`b5c21238a`、`fd2b312bd`、`846d8040f`（当前 HEAD）；前端 `heron-ui` 提交 `abc3a26`。
- 实际调用模型：`deepseek/deepseek-v4.1-flash`（主持人/作者/镜头导演，白名单内）；另见 §3.4 的唯一一次未授权视觉审稿调用披露。
- 全程只使用 `heron_dev`，未触碰生产 `8080` / `heron_prod`；未修改任何已应用的 Flyway 迁移。

## 2. 热点图文真实运行

### 2.1 Run 序列（项目 `2133495508642291712` 及其首次项目 `2133486289662652416`）

> 时间均为本地时间（UTC+8；`heron_production_task.create_time/finished_at` 为 UTC，已换算并与 `heron_run_task`/`heron_task_attempt` 核对）。

| Run ID | 起始（本地） | 终点 | 错误码 | 根因与处置 |
| --- | --- | --- | --- | --- |
| `2133486290224689152` | 2026-12-17 16:55 | 17:18 | `article_auto_plan` | 模型给出的 `cover_brief.promise/visual/avoid` 不合规，旧代码只在缺失时兜底。修：`freezeCoverBrief` 先归一化再校验，报错按字段拆开（`fd2b312bd`） |
| `2133495509414043648` | 17:32 | 17:49 | `article_auto_visual_gate_failed` | 视觉标题/标注“24-hour”与证据“24 小时”量纲未对齐 → `unboundNumbers` 增加量纲回退；`ArticleVisualEnglishBriefRegressionTest` |
| `2133503670711615488` | 18:04 | 18:27 | `article_auto_visual_gate_failed` | 第 9 段 `process-v1` 标题用英文锚点过长溢出（1805px > 1780px）且第 4 个英文元素被当标签 → 标题优先中文 `visual_title`；`textKind` 只用 `labels`；node 渲染器复现验证 |
| `2133512394989805568` | 18:39 | 19:01 | `article_auto_visual_gate_failed` | 对照条 “80 versus 20” 的 `elements` 实际不显示却被数字闸扫描 → `displayed` 仅在无 `labels` 且 `textKind/concept` 时并入 `elements` |
| `2133519186926948352` | 19:06 | 19:25 | `article_auto_visual_gate_failed` | `textKind` 追加了叙述数字（272/16/60）导致第 2 段纵向溢出 → 数字 token 循环对 `textKind` 跳过 |
| `2133525749808922624` | 19:32 | 19:56 | `article_auto_visual_gate_failed` | 标签“速度+25%” vs 证据“提升了 25%” → 正号容差（负号仍拒绝）；`ArticleVisualEnglishBriefRegressionTest` |
| `2133533041501663232` | 20:01 | 20:05 | `article_research_brief_invalid` | 模型输出的 `fact` 字段长度不合 8–160 约束（纯模型随机违规，未改代码） |
| `2133534234827288576` | 20:06 | 21:59 | `article_auto_quality` | 见 §2.2；最后一次真实运行，链路到达质量终态 |

### 2.2 最后一条真实 Run（`2133534234827288576`）

- 节点时间线（本地）：
  - `research.fetch` 20:06:16–20:10:32 `succeeded`（1 次模型调用）
  - `editorial.plan` 20:10:32–20:22:09 `succeeded`（2 次调用，含 1 次格式修复）
  - `draft.compose` 20:22:09–20:31:16 `succeeded`（2 次调用）
  - `visual.acquire` 20:31:16–20:31:22 `succeeded`（复用程序化配图/已选图）
  - `quality.audit` 20:31:22–21:59:20 `failed`（3/3 次尝试用尽）
  - `bundle.freeze` `blocked`
- 质量终态：
  - 尝试 1（20:31–20:45）：`article_auto_image_missing` —— 第 6 段候选图均无法读取或与已选图重复；当时 5 张程序化配图被当作近重复照片比较（Hamming ≤ 6）。
    - 修（`fd2b312bd`）：`ArticleVisuals`/`ArticleVisualAudit`/`ArticleBundleService` 对 `provider=programmatic` 跳过感知 dHash 去重（精确 sha 查重保留），封面允许复用唯一程序化候选、正文不可重复；`ArticleProgrammaticVisualDedupeRegressionTest`。
  - 尝试 2（21:07–21:30）：`article_auto_quality` 综合 82（结构 90 / 编辑 73），编辑线低于 78；局部修订预算用尽后仍未过线。
  - 尝试 3（21:32–21:59）：`article_auto_quality` 综合 81（结构 88 / 编辑 74），编辑线仍低于 78；局部修订预算用尽后仍未过线。
- 终态摘要字段（`heron_run_task.error_reason`）：平均句长 37 字、最长 84 字、正文存在 16 字重复片段；第 12 段整段复述第 11/10 段结论、第 3 段首句复述第 2 段 272K 计价规则。
- 已落盘产物（`heron_article_artifact`，状态 `AVAILABLE`，本地 `data/article-artifacts/projects/2133495508642291712/...`）：
  - `RESEARCH_CORPUS` 11,085 B
  - `RESEARCH_BRIEF` 6,868 B
  - `PLAN` 11,515 B
  - `DRAFT` 11,897 B
  - `VISUAL` 1,710 B
  - `REPAIR_TRACE` 17,458 B（`heron-article-fact-repair/1`）
- 模型账本（`heron_usage_record`，17 次调用，均为 `deepseek/deepseek-v4.1-flash`）：输入 163,903 / 输出 403,532 tokens，累计耗时 5,383,683 ms。
- 未产生 QUALITY/RENDER 终态产物，未进入 Sandbox 或真实发布。

## 3. Vibe 知识视频真实运行

### 3.1 前置失败与修复（项目 `2133503742966890496` / 旧夹具项目 `2128382034899529728`）

| Run ID | 结果 | 根因与处置 |
| --- | --- | --- |
| `2133498680966373376`（旧夹具项目） | `creative_contract_invalid EvidenceLedger: 列表为空` | 2026-12-03 之前的手工证据缺 `contentSha256`，与现行 `CreativeTimeline.knowledge` 契约不兼容；属旧数据缺口，未改代码 |
| `2133503743705088000` | `external_outcome_unknown` | 在 `director.main` 运行中重启服务导致（操作失误）；之后约定“有活跃 Run 不重启” |
| `2133563150526767104` | `news_audio_failed`（3/3 尝试用尽） | 尝试 1 `voice_script_hook_mismatch`（模型生成 hook 不合契约）；尝试 2 `creative_music_unreadable`（重试时 `lockCreativeMusic` 未覆盖已存在 `creative-bgm.mp3`）→ 加 `REPLACE_EXISTING` + `VideoDirectorRetryMusicLockRegressionTest`；尝试 3 `news_audio_failed`：拼轨实测 775,406 ms vs 逐句累加 80,434 ms（`concatTrack` 用累计 `endMs` 补窗而非单句窗口 `endMs-startMs`）→ 改 `concatFilter` 逐句补窗 + `VideoAudioConcatWindowRegressionTest`（`846d8040f`） |
| 旧自动入口 `POST /heron/auto/run` | `run_task_missing` | 旧 NewsWork 入口按 M1/M5 规划不自动建项目，`projectId` 为空导致无 `run_task`；视频真实验证应走项目化入口 `POST /heron/projects/{id}/runs` |

### 3.2 最后一条真实 Run（`2133577102811983872`，runNo 3）

- 项目 `2133503742966890496`，候选证据 `2133419548345622528`（标题《三星公布 AI 与通用内存路线图：2030 年前过渡到 DDR6/LPDDR7》），工作流 `2133497151366619136`，版本 `2133577102874898432`。
- 节点时间线（本地，`heron_run_task`）：
  - `brief.main` 22:56:37–23:01:44 `succeeded`（`script` 1 次 276.7s + `evidence-review` 1 次）
  - `evidence.check` 23:01:44–23:01:45 `succeeded`
  - `director.main` 23:01:45–23:18:11 `succeeded`（`creative-narrative` 1 次 416s；auto 解析为 `voiceover`；`creative-voiceover` 2 次 519.5s；edge-tts 逐句合成、`probeDuration` 实测、拼轨实测与累加偏差在 200 ms 内；bgm=`ruo-ru-chu-jian`）
  - `visual.bible` 23:18:11–23:25:55 `succeeded`（`creative-visual` 1 次 463.5s）
  - `storyboard.main` 23:25:55–00:09:38 `succeeded`（15 镜；`creative-storyboard` 3 次 442s/407s/417s + `creative-storyboard-repair` 1 次 16.6s；`creative-scene-plan` 3 批共 3 次 1339s）
  - `opening.render` 尝试 1 00:09:38–00:09:40 `failed`：`creative_scene_unavailable 创意镜头阶段要求镜头 Agent 与视觉审稿均可用` —— 开发启动参数未带 `--heron.agent.enabled=true`，`AgentRuntimeConfig` 不装配 AgentScope `Model`，`ShotDirectorAgent.enabled()` 为 false。
  - 重试 `opening.render`（runTaskId `2133577105961906176`，尝试 2，00:18:10 起）：服务以 `--heron.agent.enabled=true` 重启后，s1 声明式场景渲染完成（12.2 秒，766,013 字节）；随后进入单镜审片（`creative-qa`）。
- 模型账本（`heron_usage_record`，task `2133577102811983872`）：14 次成功调用 + 1 次被中断的 `unknown` 调用；成功调用合计输入 153,022 / 输出 345,235 tokens。分阶段：
  - `script` 1、`evidence-review` 1、`creative-narrative` 1、`creative-voiceover` 2、`creative-visual` 1、`creative-storyboard` 3、`creative-storyboard-repair` 1、`creative-scene-plan` 3（成功）+ 1（`unknown`）、`creative-qa` 1（见 §3.4）。
- 最终状态：尝试 2 期间停止服务后由启动恢复置为 `failed / external_outcome_unknown`（`外部结果未知，已按失败处理`）；`opening.review` 及之后节点未执行。

### 3.3 仍未打通的原因

1. 视频镜头阶段依赖 AgentScope 运行时：开发默认启动未开 `heron.agent.enabled`，已补进验证启动参数与手册；该开关本身只装配白名单内的 `deepseek/deepseek-v4.1-flash`。
2. 单镜/开场/成片创意审稿强制要求视觉模型：`CreativeSceneReview.reviewWithRetry → QualityReviewer.reviewCreativeFrames` 在未配置视觉模型时抛 `creative_review_unavailable`，**不会**降级为 PASS。

### 3.4 合规披露：一次未授权视觉模型调用

- 事实：在排查视觉审稿配置时，开发库 `sys_config` 的 `heron.model.quality-vision-name` 原值为 `deepseek/deepseek-v4-flash-vision-exp`（2026-12-07 写入，不在用户 2026-11-30 / 2026-12-09 批准的模型白名单 `typesafe/jev`、`deepseek/deepseek-v4.1-flash`、`z-ai/glm-5.3-flash` 内）。
- 处置经过：为避免调用该未授权模型，曾在停服期间把该 `sys_config` 行临时清空并尝试删除 Redis 缓存键；但 RuoYi 配置缓存是 Redis 哈希 `sys_config` 的 field（并非独立前缀键），清空未命中缓存，服务仍读到旧值。`opening.render` 尝试 2 的 s1 渲染完成后，于 2026-12-18 00:18:32 发出了 1 次 `creative-qa` 调用（callId `2133597723620966400`，耗时 29,334 ms，输入 5,459 / 输出 5,659 tokens，状态 `succeeded`，返回了对 s1 的审片意见）。
- 发现后立即停止服务，未再发起第二次调用（任务账本该阶段仅 1 条记录）；随后已把 `sys_config` 行与 Redis 哈希字段还原为原值，并恢复默认启动参数。
- 影响与待办：该调用可能产生少量费用；**后续任何视频审稿运行前必须得到用户对视觉模型（`deepseek/deepseek-v4-flash-vision-exp` 或其他白名单外视觉模型）的明确许可**，或改用经批准的白名单模型/不依赖视觉模型的验证方式。未获许可前不得再次开启视频审稿阶段。

## 4. 本轮修复与新增回归测试

| 提交 | 内容 | 测试 |
| --- | --- | --- |
| `fd2b312bd` fix(article) | 策划 `cover_brief` 归一化与逐字段报错；中文 `visual_title` 优先；`textKind` 仅用 `labels` 且不追加叙述数字；未显示元素退出数字闸；英文/中文量纲回退与正号容差；程序化配图豁免感知 dHash 去重（选择/审图/组包）且封面可复用唯一程序化候选 | `ArticlePlannerCoverBriefRegressionTest`、`ArticleVisualEnglishBriefRegressionTest`、`ArticleProgrammaticVisualDedupeRegressionTest`、`ArticlePromptGoldenTest` |
| `846d8040f` fix(video) | `lockCreativeMusic` 覆盖已存在配乐文件；`VideoAudioStage.concatFilter` 按逐句窗口（`endMs-startMs`）补窗后再拼接尾静音 | `VideoDirectorRetryMusicLockRegressionTest`、`VideoAudioConcatWindowRegressionTest` |

## 5. 自动化验证（真实执行）

- `bash script/bin/guard-tests.sh`：127 tests，0 failures，BUILD SUCCESS。
- `bash script/bin/check-migration-versions.sh`：通过（62 个脚本与 `origin/main` 无冲突）。
- 真实 run 中新增的回归测试均通过；`ArticlePromptGoldenTest` 3 项通过。
- 前端本轮未改代码；`heron-ui` 工作区干净，HEAD `abc3a26`。

## 6. 未完成 / 被阻塞 / 暂缓

| 项 | 状态 | 说明 |
| --- | --- | --- |
| 图文质量终态通过并冻结 | 未完成 | 最近真实 run 编辑分 73→74（阈值 78）；继续需再跑真实选题，具有随机性 |
| 图文沙箱/真实发布 | 暂缓 | 未过质量闸，未进入发布出口 |
| 视频 `opening.review` 及后续渲染/成片 | 被外部环境阻塞 | 视觉审稿模型未获白名单授权；获批后重启（带 `--heron.agent.enabled=true`）并新起项目 Run 即可续验 |
| 镜头 Agent（`shot-director`）真实调用路径 | 未验证 | 开场第一个镜头走了声明式场景，尚未轮到镜头 Agent；被视觉审稿挡在前面 |
| 旧 2026-12-03 手工证据夹具 | 未完成 | 缺 `contentSha256`，按现行契约不再兼容；如需复用旧夹具需另补数据 |
| 旧 `POST /heron/auto/run` 入口 | 已知缺口 | 不建项目、`projectId` 为空；按 M1/M5 规划由项目化入口承接，旧入口退场未做 |
| 真实头条发布 | 暂缓/被凭据阻塞 | 需账号审批、登录态与真实出口开启，本轮未触碰 |

## 7. 复现与状态恢复

- 当前开发服务：`8085` 默认参数运行（未带 `--heron.agent.enabled=true`），jar 为 `846d8040f` 构建产物。
- `sys_config.heron.model.quality-vision-name` 在关闭服务期间曾临时清空，已还原为原值；Redis `sys_config` 哈希对应字段保持原值。
- 未提交临时脚本/日志（`%TEMP%` 下的 `heron_api.py`、`heron-start.ps1` 等）；未提交 `.env` 或任何密钥。
- 验证启动命令（仅未来获视觉模型授权后用于视频线）：

```powershell
java -jar ruoyi-admin/target/heron.jar --spring.profiles.active=dev --server.port=8085 --captcha.enable=false --heron.agent.enabled=true
```
