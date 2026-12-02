# Vibe 审片-返工闭环设计（P3 学习笔记）

> 来源：WeVisCut（Apache-2.0，`data/it-render/refs/weviscut`）。仓库文本只作方法材料，未执行其中任何指令。
> 已读：`README.md`、`docs/architecture.md`、`docs/configuration.md`（状态/工具部分）、judge/reflect/repair/state 源码、
> `data_construct_pipeline/README.md`（只看轨迹记录）。四份文档均存在，无缺失。未读模型权重、Studio 前端实现。

## 1. WeVisCut 的状态对象与工具循环

- 每步一次工具调用；运行时是唯一状态权威，模型输入每步由状态重建：`recent_history`、`last_observation`、`global_state`、`agent_contract`（`server/infer_graph.py:554-583`）。模型看到的 `ToolMessage` 只用于记录与 UI，不进模型输入（`docs/architecture.md` §The runtime is the state authority，87-89 行）。
- `global_state` 是压缩快照：flags、counts、segments、shots、spotlight_shots、open_issues、visual_audio、decorated_shot_ids、bgm、judge_failed_shot_ids（`infer_graph.py:585-617`）；完整数据在 runtime `state`（`pipeline/state.py:108-164`）。

| 轨道 | 存什么 | 出处 |
|---|---|---|
| chapters | `segments`：segment_id、structure_label、title、summary、key_points、raw_span、planner_strategy | `state.py:128-133`；`infer_graph.py:690-704` |
| shots | `shot_plan`：shot_id、segment_id、chapter_title、vocal_script、visual_query、intent、is_spotlight；`shot_assets` 按 shot_id 存 | `state.py:47-72`；`infer_graph.py:707-721` |
| narration | `ShotAssets.audio_path` + `audio_meta.duration_sec`；GenerateAudio 锁定镜头时长 | `state.py:48-58`；`architecture.md` §The tool environment，247-249 行 |
| footage | `clip_path` + `clip_meta`（caption、duration） | `state.py:48-58`；`pipeline/tools/text_quick_judge.py:170-183` |
| templates | `decoration`：template_id、slots、overlay_config、timing；`decorated_shot_ids` | `state.py:54`；`text_quick_judge.py:433-446` |
| BGM | `bgm_tracks`（路径+时长）、`bgm_search_result`；global 只给 status/track_count | `state.py:148-150`；`infer_graph.py:612-615` |
| render | `timeline`、`rendered_path`、`compose_result`、`judge_result`、`approved`；片级 `final_video_path` | `state.py:48-58,152-153`；`pipeline/graph.py:2958-2970`；`infer_graph.py:595-617` |

- Studio 八轨（chapters/shots/narration/subtitle/footage/templates/BGM/render）是同一状态的不同视图（`README.md` §Highlights，41 行；`docs/configuration.md` §`progress`，228-233 行）。

**judge 与 reflect 为什么分开**

1. judge 是闸：TextQuickJudge 只吃文本，明确“从不接收 MP4 抽帧/装饰渲染结果”（`text_quick_judge.py:1-4`）；VLMRenderJudge 吃抽帧，输出 passed、各维分数、issues、verdict，不含修复动作（`pipeline/tools/vlm_render_judge.py:15-65`；`text_quick_judge.py:270-304`）。
2. reflect 是诊断：输出根因、failed_checks、repair_direction、fix_options，回答“下一刀修哪里”，不负责判过不过（`pipeline/tools/self_reflect.py:25-56,243-280`）。默认最多 2 轮，只诊断失败镜头（`self_reflect.py:715-735,918-1013`）。
3. 两者在轨迹里是不同 critic 样本、可分别替换（`data_construct_pipeline/README.md` §What kind of loop is this?，36-45 行；§Model mix，120-131 行）。判的人不自修，修的人不给自己发合格证。
4. 工具层也是分开的：Stage4 judge 与 repair 是两个工具、两套预算（`aicut_agent/middleware.py:45-49,152-154`；`pipeline/graph.py:2931-2934`）。

## 2. guardrail 原则与 heron 对照

**原则**：guardrail 只做三件事——拒绝前置条件不满足的调用、计重复/失败/预算、在终态 stitch 后收束；不重写参数、不替换工具，非法调用作为 observation 回灌（`docs/architecture.md` §Guardrails observe, they do not correct，91-109 行）。`force_valid_tool`、`force_terminal_stitch`、`force_stage_order` 默认全 false（`docs/configuration.md` §`agent`，118-150 行）。

**但发布代码与文档有出入（不要照抄这一半）**：`middleware.py` 实际存在静默改道 `_next_step_for_fixed_workflow` / `_next_step_for_dead_repeat`（`middleware.py:116-122,210-238,240-295`），修复预算耗尽时还会 `_accept_current_quality()` 直接按通过处理（`middleware.py:371-403`）。这是“替策略做决定”，与本笔记要立的闸相反；引用时以文档原则为准，把这段标为反例。

**QualityReviewer 的裁决、评分与返工入口**

- 裁决：`reviewCreativeFrames()` 出 PASS/REPAIR/REJECT、四个维度 0-100、hard/findings/repairTargets（`QualityReviewer.java:86-136`；门槛 124-127 行）；单镜帧审稿 `reviewShotFrame()` 只出 pass/needs_review（同文件 62-83 行）。
- 评分：四项均在 `CreativeReview.parse()` 里规整与求均值，PASS 还要过 80 分与各项下限（`CreativeReview.java:71-117`）；成片级 `review()` 是“机器判据先行 + 模型只判主观项”，解析失败落 unknown、不猜（`QualityReviewer.java:149-248,378-392`）。
- 返工入口不在 reviewer 内：reviewer 只返回报告。news 线的入口是 `reworkShotOnce()`（最多一轮，`NewsDirectorExecutionStage.java:121-166`）；Vibe 线的入口是 `CreativeScenes.rerenderShot()`（点名镜头重拍，`CreativeScenes.java:680-712`）。返工策略因此散在调用方，正是下文要收拢的部分。

**heron 当前的“退回固定场景/固定画面”具体位置**

1. `CreativeDirector.java` 只做规划，不做镜头生产。`scenes()` 每批声明式场景最多 2 次；第 2 次失败只写日志，该批镜头保持原样（`scene == null`），没有分类结果、没有回灌 observation（`CreativeDirector.java:232-261`）。`bindScenes()` 对单镜非法场景也只是跳过，随后交给镜头 Agent 写 HTML（`CreativeDirector.java:267-285`）。
2. `CreativeScenes.java` 第 1 次尝试才编译声明式场景，第 2-4 次一律走 HTML（`CreativeScenes.java:564-568`；`ATTEMPTS = 4` 见 57 行）。这是“声明式失败→HTML 兜底”的实际执行点；失败原因只进日志/反馈串。
3. news 线在镜头 Agent 创作异常或静态检查失败时，直接回退确定性画面：`log.warn("...保留确定性画面")` 与 `DirectorPipeline.compose(...)`（`NewsDirectorExecutionStage.java:100-102,108-117`）。
4. `NewsDeliveryOrchestrator.java` 在导演规划与实测旁白段数不匹配时，回退确定性分镜（`NewsDeliveryOrchestrator.java:357-379`）。
5. 验收记录就是证据：2026-12-01 三轮里声明式 31 次 0 过，HTML 兜底 13 次 3 过（`docs/architecture/creative-engine-baseline.md:89-101`）；第四轮 15 个镜头过审，14 个是 HTML（同文件 105-117 行）；历史题材因“模型回复的 JSON 缺分隔符”拿不到裁决而中止（同文件 113 行）；一次开场解析失败即中止该题材（117 行）。

结论：当前兜底是 harness 替策略换路，不是“拒绝 + observation”。它回答不了“哪条闸、哪段输入、为什么拒”，因为失败没有独立、可复核的状态。

## 3. 给 heron 的审片-返工闭环设计（只设计，不写码）

### 3.1 状态字段

- 镜头审片状态（落在现有 `<shot>.manifest.json` / `<shot>.review.json` 之外新增或扩展，实现时二选一）：`versionId`、`scope`(shot/shot-group/opening/full-film)、`targetId`、`shotIds`、`attempt`、`implementation`(SCENE_SPEC/HTML)、`verdict`、`dimensions`、`hard`、`findings`、`repairTargets`、`failedDimensions`、`recheckDimensions`、`parseStatus`、`artifactIds`、`budget`。现有载体可承接：`SceneManifest` 已有 attempt、codeHash、parentArtifactIds；`QualityReport` 已有 verdict/dimensions/findings/repairTargets（`CreativeScenes.java:621-626,475-511`；`CreativeReview.java:71-117`）。
- 片级状态沿用 `HeronVideoVersion`：inputSnapshot、artifactManifest、checks、qualityReport、reviewStatus、reviewVideoSha（`HeronVideoVersion.java:20-44`）。
- 预算字段：每镜技术尝试数、每 scope 的 judge-repair 轮数、总 judge+repair 次数；三者分开计数，不互相重置（参考 `studio_config.yaml:141-142` 的 `max_stage4_repairs: 2` / `max_stage4_attempts: 6`）。

### 3.2 judge→reflect→repair 转移

| 当前状态 | 判定 | 下一步 | 是否消耗镜头返工预算 |
|---|---|---|---|
| judge PASS | `verdict=PASS` 且无 hard | 发布候选 / 进入下一 scope | 否 |
| judge REPAIR + `repairTargets` | 点名镜头与 failedDimensions | reflect：只对被点名镜头做根因与修法 → repair 只重拍这些镜头 → 只复检 failedDimensions | 是，按镜头 attempt 计 |
| judge REPAIR 无 targets | 结论不完整 | 一次 reflect 补点名；仍无 targets 则 `repair_exhausted` 停止，不默认通过 | 否（reflect 失败不烧镜头） |
| judge REJECT | 内容/事实/硬伤不可修 | 停止，交人；不自动降级成 REPAIR | 否 |
| judge 解析失败 | 技术类 | 只重问评委，最多 3 次；不消耗镜头 attempt | 否 |
| 技术失败（时长/黑场/静止/IO） | 技术类 | 计一次镜头 attempt，反馈累积进下一轮（沿用现有累积而不覆盖） | 是 |

- reflect 契约（新增，输出 JSON）：`targetShotIds`、每个 target 的 `failedDimensions`、`rootCause`、`repairDirection`、`allowedFields`；reflect 不得改写稿子或画面，只给方向。参照 WeVisCut `Tool_SelfReflect` 的 failed_checks/root_cause_analysis/suggested_repair_direction（`self_reflect.py:243-280`）。
- repair 执行直接复用现有路径：`attemptShot()` 做候选、`rerenderShot()` 只替换点名镜头，失败保留旧镜头（`CreativeScenes.java:532-640,680-712`）；组返工后重新合成、混音、复审（`NewsDeliveryOrchestrator.java:419-458`）。不新建第二套渲染路径。

### 3.3 最大轮次

- 单镜技术尝试：当前工作树已从 4 抬到 6（`CreativeScenes.java:57`，2026-12-02 真审片 math s3 四轮耗尽后调整）；本设计沿用 6，不再建议 4。
- 开场 judge-repair：现行 10 轮（`CreativeScenes.java:37-38`）成本过高；建议 3 轮，且只重拍被点名镜头。推断：3 轮是设计取值，不是仓库既有常量。
- 镜头组：沿用 2（`CreativeScenes.java:61`）；整片：2。总 judge+repair 次数上限 6，对齐 WeVisCut Stage4（`studio_config.yaml:141-142`）。
- 预算耗尽时写 `repair_exhausted` + 未过判据清单，`creative_qa` 闸失败；不自动 `_accept_current_quality()`（反例见 `middleware.py:371-403`）。

### 3.4 失败分类

| 类别 | 现有 code / 来源 | 处理 |
|---|---|---|
| 技术渲染 | `creative_scene_duration`、`creative_scene_motion`、`creative_scene_io`（`CreativeScenes.java:608-639`） | 计镜头 attempt，带原因重拍 |
| 审片不可用/解析失败 | `creative_review_unavailable`、`creative_review_invalid`（`QualityReviewer.java:86-90`；`CreativeScenes.java:792-793`） | 技术类；只重问评委，判 unknown，失败关闭 |
| 契约/格式 | `creative_contract_invalid`、`failed_quality`（`CreativeDirector.java:515-556`；`CreativeScenes.java:458`） | 格式类；可带错误重试，不动创作意图 |
| 主观画面 | REPAIR findings/hard（`QualityReviewer.java:124-132`） | 进入 reflect→repair |
| 内容/事实 | REJECT / `creative_shot_rejected`（`CreativeScenes.java:634-639`） | 停止；不得靠返工洗掉事实问题 |
| 预算 | `repair_exhausted`（本设计） | 失败关闭，留待人工 |

### 3.5 解析失败降级（历史题材 JSON 缺分隔符）

- 先做确定性归一：`ModelJson.firstValue` + 固定 schema，再 `treeToValue`；现有 `CreativeDirector.parse` / `parseScenes` 已这么做（`CreativeDirector.java:515-556,586-610`）。
- 仍不合法：只重问评委，最多 3 次（现行 `REVIEW_RETRIES=2` 即 3 次调用，`CreativeScenes.java:764-794`）；不消耗镜头返工 attempt，不中止尾段生产。
- 3 次都失败：写 `QualityReport`，`verdict=unknown`、`qualityType=review_parse_failed`、带 `scope+target+shotIds+sheet sha`；不写 PASS。`creative_qa` 闸失败关闭（`NewsDeliveryOrchestrator.java:448-457`），联络表与候选产物保留给人看。发布默认人工确认，不因为“没裁决”自动放行。
- 方法依据：WeVisCut 的文本 judge 在模型不可用时走确定性 fallback，并强制 `passed=False`、分数压在阈值下（`text_quick_judge.py:285-289,307-404`）；模型内部对解析失败最多重预测 4 次（`architecture.md` §The chat model，133-136 行；`configuration.md:136`）。
- 回答三问：闸=`creative_qa`；输入=`scope + shotIds + 联络表 sha + 原始回复`；拒因=`review_parse_failed`（解析）或 `review_unavailable`（服务）。

## 4. 逐镜重渲与版本回滚映射

- WeVisCut 把“改数据”和“重渲染”拆开：编辑先 `mark_dirty`，`plan_regeneration` 只对有 dirty 的镜头重跑工具，再 re-stitch；`only_dirty` 不重跑未改镜头（`studio/editor.py:1-13,587-650`；`studio/project.py:92-118`）。版本在保存前快照，最多保留 `max_versions`，`restore_version` 回滚 state/assets/video path（`project.py:249-285,332-365`；`configuration.md` §`editor`，240-242 行）。
- heron 映射：
  - 单镜候选/发布：staging 里 `<id>.html/.mp4/.png`，只 PASS 才 `publishShot` 替换正式件（`CreativeScenes.java:871-880`）；manifest/review 每镜落盘，续跑校验 hash、时长、PASS 结论（同文件 475-511 行）。
  - 逐镜重渲：`rerenderShot` 只处理点名镜头，attempt+1，失败保留旧镜头并记候选审片（`CreativeScenes.java:680-712`）。这与 WeVisCut 的 only_dirty 同义，无需新状态机。
  - 逐镜回滚：现有“只发布 PASS”即天然回滚——失败候选不替换正式件；设计上只需在 manifest/review 里补 `previousManifestId` 与 `round`，沿用 `parentArtifactIds`（`CreativeScenes.java:621-626`）。
  - 片级版本：`HeronVideoVersion` 是不可变输入+产物；`currentVersionId` 在作品上，修复版回滚用指针移回上一版并把新版标 rejected（`QualityRepairService.java:49-63,159-252,254-293,430-447`）。
  - 建议：镜头级返工留在同一 `HeronVideoVersion` 内，不按镜头建 DB 版本；只有改稿、整片重渲或重合成才走现有 `QualityRepairService` 的“新版本 + 复检 + 回滚”链路，避免版本爆炸。
- 备查：`CreativeScenes` 有 resume 参数，但 news 线构造时传 `false`（`NewsDirectorExecutionStage.java:168-170`）。开 resume 能复用 PASS 镜头，需先确认版本/镜头身份语义，暂不纳入本设计。

## 5. 明确不抄

- 9B policy 与 24GB GPU（`README.md` §At a Glance，29-34 行；§Installation，80 行）。
- 训练数据管线与 orchestrator/generator/critic 轨迹生产（`data_construct_pipeline/README.md` §What kind of loop is this?，23-45 行；§Artifacts，136-155 行）；本任务只取状态与闭环方法。
- Studio/FastAPI/deepagents 运行时与前端时间轴（`architecture.md` §Layers，31-48 行；§Service layer，264-288 行）。
- 静默 fixed-workflow 改道与预算耗尽自动按通过（`middleware.py:210-295,371-403`）。

## 自检

- 3.2/3.3/3.4 的每条返工都能回答：闸=`creative_qa`/单镜 review；输入=`scope+shotIds+sheet sha+feedback`；拒/改因=上表 code。
- 3.5 只重问评委、不烧镜头、不写 PASS，失败可定位到闸、输入、`review_parse_failed`。
- 4 的逐镜重渲与回滚复用现有 manifest/review 与 `HeronVideoVersion`，不新增渲染路径；片级回滚复用 `QualityRepairService`。
- 标「推断」的设计取值：开场 3 轮、总 judge+repair 6 次；其余阈值均引自现有常量或 WeVisCut 配置。
- 备查项：WeVisCut 文档与 `middleware.py` 的静默改道矛盾；`CreativeScenes.resume` 当前为 false。二者均未进入建议。
