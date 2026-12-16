# Prompt 改造记录

基线见 Inventory。下列“已验证”只指后文列出的离线确定性检查在**修改后的工作区**跑过；没有调用真实模型，也没有运行服务、投放或生产数据。运行 JVM 只有重新打包后才会加载这些资源与类。

| 资源 / 内联调用 | 改动与原因 | 验证、未验证项 |
|---|---|---|
| `toutiao-article/account-profile.md`、`plan.md` | 明确事实与当前格式高于画像表达，冻结画像高于默认栏目；样例仍只演示判断。 | 既有 Article 测试、固定样本。选题价值未做真模型评审。 |
| `plan-repair.md`、`article-repair.md`、`plan.md` | 修复继承冻结格式/画像，不能借修稿扩大范围；文章风格与证据卡契约保持。 | `ArticleAutoContentTest`、V3 回归；实际文章质量未验证。 |
| `article.plan` / `article.draft` 调用 | 策划输入只序列化一层；接口拒绝非对象。 | `ArticleAutoContentTest`（静态消息与解析）。 |
| V3 阶段交接 | 保留冻结格式风险/画像字段；抽样画像哈希不符即 409，不从 ACTIVE 补写；阶段缓存按当前 Run 与完整上游输入隔离。 | `ArticleV3StageServiceTest`；不追溯已完成 Run；内容寻址产物内部同 SHA 行仍由存储层复用，未改。 |
| `article.semantic-review` | 每 Claim ID 恰一份、去 `NOT_APPLICABLE`；版本 `semantic-claim-v3` 使旧审计不冒充当前结果；`SUPPORTED` 恰好覆盖应审数才事实通过。 | `ArticleQualityReviewServiceTest`、`ArticleV3StageServiceTest`；未启用 `ENFORCE`，未用历史缺陷数据证明准确率。 |
| `CreativeDirector.NARRATIVE` | system 明确证据/契约优先，保留八种语法与钩子硬检查。没有删除生成机制偏好。 | `CreativeDirectorTest`、`CreativeContractsTest`。真实开场效果不做保证。 |
| `CreativeDirector.VISUAL` | 删除全局折纸补丁与“峰值约两倍”的固定断言；画法随题材。 | 同上。未对真实视频重新审片。 |
| `CreativeDirector.STORYBOARD` | 只保留能由程序验证的节奏/连贯约束；写法建议与具体形状分离；修复资料边界。 | `CreativeDirectorTest`、`CreativeOpeningTest`、`CreativeReviewTest`、`CreativeContractsTest`。 |
| `CreativeDirector.creative-storyboard-repair` | 由调用方给点名、边界和拍点；只允许修导致拒稿的字段；不接收未点名镜头的改动。 | `CreativeDirectorTest`。真模型是否会同步改父链，未验证。 |
| `CreativeDirector.creative-scene-plan` + SCENE_RULES | 本镜母题连同画法与几何送进声明式编译，不只给 ID；不再指定未经证明的曲线倍数。 | `CreativeDirectorTest.typedRepair...`。渲染实际效果未验证。 |
| `TreatmentDirector` 内联整片 | 外部脚本、快照、角度放 user；system 固定行为与契约；镜数由 Java 提供给上游。删除重复且下游不消费的 `narrationText` 输出要求，parser 继续兼容旧结果。 | `TreatmentDirectorTest`（system 外置、镜头数、无重复旁白字段）。旧 DAG 编排的整片体感未验证。 |
| `shot-director/shot-director.md` | 由约 13.7 KB 减至约 6 KB。按实际情况选画法、保留技术硬规则，去除重复的电容式禁令和“先写再读”冲突。 | 无渲染；写入/版式断言和既有镜头工具测试运行。视觉创意质量 require 真模型 + 抽帧评估。 |
| `CreativeScenes.attemptShot` 本轮目标 | 不再把长技术清单重复进每镜 goal；完整任务卡仍附上；由可空数据决定“不要画数字”而非一律禁止。 | `CreativeOpeningTest`、编译、静态检查；镜头渲染未跑。 |
| `QualityReviewer.reviewCreativeFrames` 内联 | 要求先按范围看证据，局部审片不得推广到整片；不强制特定画风、中心构图或持续微动。 | `QualityReviewerTest`、`CreativeReviewTest`；构图判断仍属视觉模型。 |
| `review/evidence-review.md` | 示例从“PASS + MAJOR”改为合法的 `FAIL + supported`，并补资料信任声明。 | `EditorialReviewContractTest.resourceExample...`。 |
| `research/researcher.md`、`research/verifier.md` | 明确指令优先级；网页、候选结论、工具返回与历史内容只作资料，不能改写角色、权限或提交契约。 | `PromptGoldenContractTest.externalTextStagesDeclareTrustBoundaries`；未做真实注入模型对抗。 |
| `prompt-golden/cases.json` + `PromptGoldenContractTest` | 6 个 Vibe、6 个文章的固定合成样本，保留迭代/留出分组；重放证据 ID、引文、数字/日期和拒绝案例；静态检查外部资料边界、镜头真实工具面、Markdown 格式、判断型提示词的正反例保留，以及复杂提示词的工作流/自检闸门。 | 12 个动态案例加 6 个静态测试；语义 expect 仍需独立评审，不由 Java 自动判优。 |
| `publish-curator/curator.md` | 七个维度、策略与程序真值一致，删除不存在的“第八维”满图；位置/顺序契约仍由程序；`hold` 可表达缺证。 | 无新调用方测试；未修改发布路径。 |
| `OpenAiModelClient`、`ShotDirectorAgent` | 记实际 system SHA，不记录正文；镜头导演在发调用前读不到资源就不开预算。分镜返回不再整段原样打日志。 | `ModelClientTest`、编译。 |
| `shot-director.md`（第二轮结构化重构） | 按「角色—合格标准—输入优先级—工作流—画面方法—弱做法改法—程序边界—自检」重写；补构图选择表、动作/运镜/隐喻方法、程序阈值（主体面积 18%、安全区 90%、静止 3 秒等）。相对仓库原始版仍少 2,770 字符，但比上一轮收敛版多 2,197 字符的可执行方法。 | `PromptGoldenContractTest`（工具面、信任边界、禁用陈旧命令）、`CreativeOpeningTest`、`CreativeReviewTest`；真实渲染未跑。 |
| `CreativeDirector.NARRATIVE` / `VISUAL` / `STORYBOARD` | 叙事补五条合格标准、四步构思、五类钩子适用条件与强弱对照；视觉补按知识关系选世界、母题三重检验；分镜只加分节标题与五条提交前自检，规则未改。 | `CreativeDirectorTest`、`CreativeContractsTest`、`CreativeOpeningTest`。 |
| `TreatmentDirector.SYSTEM`、`QualityReviewer.reviewShotFrame` | Treatment 补合格标准与 `visualIntent` 正反例；单镜审稿改为五步观察 + 裁决规则 + 最小修法，明确只判画面、不判事实。 | `TreatmentDirectorTest`、`QualityReviewerTest`。 |
| `research/researcher.md`、`research/verifier.md`（第二轮） | 研究员补五步研究顺序（源健康→候选→详情→交叉→历史表现）；核验员补结论拆解、来源独立性、判定顺序。 | 资源加载测试与 Golden 静态契约；未做真实注入对抗。 |
| `OpenAiModelClient`（第二轮） | 支持按阶段可选的 `temperature`（`heron.model.temperature.<stage>` 优先，非法值退回全局，默认不发送）；请求日志增加 system/user 字符数与 SHA-256，仍不记录正文或图片。 | `ModelClientTest.appliesOptionalTemperatureByStage`；未用真实供应商验证温度对产出的影响。 |
| 生产提示词资源化（本轮） | 19 份原内联提示词迁到 `P/creative`、`P/treatment`、`P/review`、`P/editorial`、`P/toutiao-article`、`P/research`、`P/trend-learn`；Java 只保留 `resource(...)` 加载、`{{...}}` 注入与契约校验。分镜阈值改用命名占位符，不再对 Markdown 做 `String.format`，因此资源里不需要 `%%`。 | 编译；`PromptGoldenContractTest.productionPromptsLiveInResources`；本轮定向 159、全量 1746 通过。 |
| 提示词质量审查（本轮） | 按 7 维评分卡抽查 22 份生产调用提示词，改写 8 份 C 级或边界型资源：`director-repair-select`、`shot-visual-frame`、`storyboard-repair`、`trend-learn/selection`、`knowledge-explainer/selection`、`semantic-review`、`scene-plan`、`data-summary-l1`。补角色、完成标准、判断顺序、失败语义、示例或自检；字段、枚举、占位符和程序闸未改。完整评分与前后对照见 `prompt-quality-review.md`。 | 资源文本修改；未改 Java 契约。测试结果见下一节；真实模型效果未验证。 |
| Markdown 格式归一（本轮） | 对 57 份资源统一标题层级与分节：独立 system 补 `#` 标题和 `##` 角色/标准/方法/输出等节；片段与请求模板用 `##`，不伪造一级标题；标题前后空行、段落单空行、无连续空行、文件末尾换行；局部短文件补输入/输出/硬约束节。只改排版，不增删规则、字段、阈值或占位符。标准写入 `prompt-engineering-guide.md` 的“Markdown 文件规范”。 | `git diff --check` 通过；格式归一后需重跑定向与全量测试。 |
| 正例/反例补强（本轮） | 给 7 份判断型提示词补对照：`data-board/title-contract`（标题方向与禁用词）、`review/editorial-review`（四档严重度）、`strategy/hypothesis`（可证伪假设）、`news-explainer/selection`（淘汰项）、`research/verifier`（三种判定）、`creative/visual`（母题三重检验）、`trend-learn/technique-card`（可执行技法点与真实 Profile）。全部标注“只示范判断，不照抄”，不新增字段。 | 资源文本修改；未改 Java 契约；示例规范写入 Guide。 |
| Agent/Skill 结构优化（前一轮） | 借鉴公开 Agent/Skill 项目的“单一职责、工作流、检查点、证据闸门”写法：`creative/narrative`、`creative/visual`、`treatment/treatment` 补交付前自检；`creative/visual` 补工作流；`review/editorial-review`、`review/quality-review` 补判定顺序；`publish-curator/curator` 补评分证据与 keep/hold/reject 对照。只把已有标准变成可执行检查，不新增业务规则、字段或阈值。 | `PromptGoldenContractTest`（18 项，含 6 项静态闸门）、创作/审稿定向 66、全量 1749 通过；真实模型效果未验证。 |
| 反借口/红旗补强 + 学习目录（本轮） | 学习 9 个公开 Agent/Skill 仓库，笔记收录到 `docs/learning/agent-skills/README.md`。把“常见借口→驳回”和“红旗”写进 9 个高风险提示词：叙事、视觉、Treatment、L3 审稿、事实核验、发布策展、独立审稿、技法卡、资讯选题。只复述已有规则，不新增业务判断。 | `PromptGoldenContractTest` 19 项、选题/技法/审稿定向 70、全量 1750 通过；新增 `highRiskPromptsCarryRebuttalsOrRedFlags` 静态闸门。 |
| `creative/scene-rules.md` 格式归一 | 原文件把 `tone:` / `material:` / `motion:` 写成伪 YAML 键，17 行只有一个 `##`，列表前缺空行；按 `prompt-engineering-guide.md` 的 Markdown 规范拆成 `## 场景规则` + 四个 `###` 小节，枚举值加反引号，示例统一标“只示范判断”。阈值、规则与示例内容不变。 | 本地格式检查（标题空行、行尾空白、连续空行、末尾换行）；`PromptGoldenContractTest` 20 项通过。真实模型效果未验证。 |

| `toutiao-article/plan.md`、`draft-contract.md`、`article-repair.md`（图源按用途分流） | `image_intents` 与段落新增可选 `image_role`（`scene` 默认 / `history` / `science`）；历史、科学段走知识图源链（Commons 优先），其余走通用链，知识包文章整篇默认知识链、段落显式 `image_role` 覆盖。只加字段与选图说明，不改证据、篇幅与配图数量契约。 | 离线单测覆盖 `image_role` 分流、Commons 许可解析与 BY-SA 署名行、图源链启动校验；真实模型是否稳定输出 `image_role` 未验证。 |
| `toutiao-article/fact-repair-plan.md`、`fact-evidence-repair.md`（新增）、`local-review-addendum.md`、`editorial-review-core.md`（事实修复闭环） | Run 2132764811564560384 复盘：审核按全文判、修订只看本段卡，第 14 段被改成「无法判断」后又被判与原文相反，循环到预算耗尽。审核 `fact_findings` 补结构化字段（`issue_id`、11 类 `violation_type`、`severity`、`required_action`、`repair_constraints`、`suggested_repair_strategy`、`evidence_insufficient`），旧四字段保留；「无据」补无依据比较与把明确事实写虚两类，收窄豁免限定为不否定原文明确事实；段落 `evidence_quotes`（系统逐字定位后补登的原文）与本卡同等有效。新增修复规划与证据定点修复两份提示词，修复结果必须返回改后正文与证据映射，不得自行宣布通过。 | `ArticleFactRepairLoopTest` 14 项（真实失败形态做夹具）、`ArticleAutoContentTest` 新闭环 4 项、本地 Markdown 格式检查；模块全量 1968 项仅 `PromptGoldenContractTest.productionPromptsAreWellFormedMarkdown` 因在途未跟踪的 `src/test/resources/prompt/` 遮蔽类路径而失败。真实模型是否稳定给出结构化字段未验证。 |

## 离线回归记录

- 上一轮专项命令：`mvn -f D:\zhoupei\heron\pom.xml -pl ruoyi-modules/ruoyi-heron -am -Dtest=PromptGoldenContractTest,CreativeDirectorTest,TreatmentDirectorTest,CreativeOpeningTest,CreativeReviewTest,CreativeContractsTest,QualityReviewerTest,EditorialReviewContractTest,ArticleAutoContentTest,ArticleV3StageServiceTest,ArticleQualityReviewServiceTest,ModelClientTest -Dsurefire.failIfNoSpecifiedTests=false test`；结果 **237 个测试，0 失败，1 个既有跳过**。
- 上一轮全量命令：同一 reactor 使用 `-Dtest=org.dromara.heron.**.*Test`；结果 **1744 个测试，0 失败，9 个既有跳过**。
- 本轮定向命令：`mvn -f D:\zhoupei\heron\pom.xml -pl ruoyi-modules/ruoyi-heron -am -Dtest=ModelClientTest,PromptGoldenContractTest,CreativeDirectorTest,TreatmentDirectorTest,CreativeContractsTest,CreativeOpeningTest,CreativeReviewTest,QualityReviewerTest,DirectorPipelineTest,ArticleQualityReviewServiceTest -Dsurefire.failIfNoSpecifiedTests=false test`；结果 **159 个测试，0 失败，0 错误，0 跳过**。
- 本轮全量命令：`mvn -f D:\zhoupei\heron\pom.xml -pl ruoyi-modules/ruoyi-heron -am -Dtest=org.dromara.heron.**.*Test -Dsurefire.failIfNoSpecifiedTests=false test`；结果 **1746 个测试，0 失败，0 错误，9 个既有跳过，BUILD SUCCESS**。
- 质量改写与 Markdown 格式归一后定向：`PromptGoldenContractTest,TrendLearnServiceTest,QualityReviewerTest,ArticleQualityReviewServiceTest,CreativeDirectorTest,CreativeOpeningTest,TreatmentDirectorTest` → **79 个测试，0 失败，0 错误，0 跳过**。
- 示例补强后、新增示例闸门前定向：`PromptGoldenContractTest,EditorialReviewContractTest,ArticleQualityReviewServiceTest,CreativeDirectorTest,TreatmentDirectorTest` → **58 个测试，0 失败，0 错误，0 跳过**。
- 示例闸门单独：`PromptGoldenContractTest` → **17 个测试，0 失败，0 错误，0 跳过**。
- 示例/工作流闸门合并后：`PromptGoldenContractTest` → **18 个测试，0 失败，0 错误，0 跳过**。
- 工作流/自检补强后定向：`PromptGoldenContractTest,CreativeDirectorTest,TreatmentDirectorTest,QualityReviewerTest,EditorialReviewContractTest,EditorialReviewTest` → **66 个测试，0 失败，0 错误，0 跳过**。
- 反借口/红旗补强后：`PromptGoldenContractTest` → **19 个测试，0 失败，0 错误，0 跳过**。
- 反借口/红旗补强后定向：`PromptGoldenContractTest,TrendTechniqueCardTest,NewsCandidateScreenerTest,EditorialReviewContractTest,QualityReviewerTest,CreativeDirectorTest,TreatmentDirectorTest` → **70 个测试，0 失败，0 错误，0 跳过**。
- 质量改写与 Markdown 格式归一后全量：同一 `org.dromara.heron.**.*Test` 命令 → **1747 个测试，0 失败，0 错误，9 个既有跳过，BUILD SUCCESS**。
- 正例/反例补强后全量：同一 `org.dromara.heron.**.*Test` 命令 → **1748 个测试，0 失败，0 错误，9 个既有跳过，BUILD SUCCESS**。
- 工作流/自检补强后全量：同一 `org.dromara.heron.**.*Test` 命令 → **1749 个测试，0 失败，0 错误，9 个既有跳过，BUILD SUCCESS**。
- 反借口/红旗补强后全量：同一 `org.dromara.heron.**.*Test` 命令 → **1750 个测试，0 失败，0 错误，9 个既有跳过，BUILD SUCCESS**。
- 本轮新增的确定性检查：19 份资源均非空；`storyboard.md` 不含 `%d`/`%%`，保留 `{{opening_ms}}`、`{{action_evidence_ms}}`；单镜与改写请求模板保留命名占位符。该检查防的是“资源缺失/占位符退回格式化字符串”，不评价提示词语义质量。
- 首次专项运行暴露 4 个新测试问题：3 个样本把跨句材料当作单段引文，1 个缓存测试仍要求策划读取已移至写稿阶段的配置。另将吞吐样本的 `exact` 改为 NumericTokens 实际支持的完整 token `220 次`，不是降低事实标准。修正后保留全部样本并复跑；没有删除失败案例或放宽生产校验。

## 2026-12-11：从上游原文校准生产提示词

在已有工作区的改造上补本轮修改，只改 Markdown，不改 Java、工具权限、发布闸或模型配置。九个仓库的原文链接、取舍与应用见 [学习索引](../learning/agent-skills/README.md)。

| 环节 | 修改了什么 | 仍由什么决定 |
|---|---|---|
| 资讯与知识包 | 共用契约先区分入口；知识稿的 `entry_ids` 与署名不被资讯配图/分镜覆盖；资讯上屏文字删短时保住范围，口播优先给有据的变化和增量 | `NewsScriptContract`、实际入口的模板能力、知识引用闸 |
| 数据看板与趋势 | 准备冻结计划时考虑后续每屏是否说得完；计划证据必须在该屏 `lead` / `body` 内用到；趋势稿以冻结计划为准，不硬排五屏、不编缺失分段 | `DatasetScriptContract`、`StoryPlanContract` 与 `TrendContract` |
| 视频表达 | 把开场承诺传到首镜；跨窗镜留有窗口内的动作证据即可；延续参照点和上一镜的结果状态；只让辅助动作在需要时强调；声明式入口不承诺当前解析接不住的 3D、读数配方或离散翻倍 | `AttentionContract`、`CreativeDirector` 的实际解析与现有 HTML 回落、`CreativeContracts`，不新增渲染能力 |
| 视频审核与返工 | 单帧未采到动作不等于静止；只为可见缺陷返工；各审片范围的门槛一致；Treatment 列明实际字段和镜序，不编时间轴 | `CreativeReview`、`QualityReviewer`、`TreatmentDirector` 与既有编排；不是放宽技术闸 |
| 文章、研究和候选风格 | 单段修订只动问题句及直接受影响衔接；缺证不按要求凑数字；策划意见不当新证据，风格只学手法，不复制品牌或绕过审核 | 既有文章证据闸、研究提交协议和 Profile 人工准入 |

本轮新增的 [盲评判例](prompt-evaluation.md) 尚未执行。离线契约与格式检查不代表真实模型生成胜率、成本或成片质量。

## 边界

- **长或短不是目标。** 文章已写清事实边界，本轮不做“全篇都翻一遍”；视频结构从固定配方改为按任务证据选语法和画面。两线仍有独立的领域规则。
- **不是“一个总 system”。** 共用取证/观点与文章/视频仍分调用、分输出、分程序校验。研究工具接入与发布、事实闸、模板能力、资产权限仍未交给 Prompt。
- **未提交，不推送。** 本轮没有执行真实站点/模型/DB、重启或发布；这些是必须另获明确授权后的验证。

## 2026-12-11：视频镜头验收单与返工协议

依据第 12 轮五题材真跑日志（全部停在 s1/s2）。设计说明见 [creative-prompt-call-architecture.md](../architecture/creative-prompt-call-architecture.md)。

| 资源 / 调用 | 改动与原因 | 验证、未验证项 |
|---|---|---|
| `creative/shot-acceptance.md`（新增） | 单镜合格 A1–A6 只在这一处定义，拼进分镜、声明式场景、镜头导演和创意审片四个 system。 | `PromptGoldenContractTest.shotAcceptanceIsTheSharedShotStandard`、`ShotAcceptanceWiringTest`、`CreativeReviewSystemTest`、`ShotDirectorSystemPromptTest`。 |
| `shot-director/shot-director.md` | 删去创意链路不执行的阈值（主体面积 18%、ΔE ≤18、相邻帧 1%、接缝 8%），改为按验收单判；补「返工轮」流程：以最近一次意见为准，第一次工具调用就交付。上文「第二轮结构化重构」补的程序阈值据此撤回。 | 工具面、信任边界、有意的悬置等既有静态契约；真实渲染未跑。 |
| `review/creative-review.md` | 改成范围表 + 判定顺序 + 判据细则；天平、对折、减半、手指入画等逐题补丁收成「幅度以声明为准」「离散表达等价」等规则；补钩子与揭示的分工，合格内容不写成 finding。分数门槛与输出结构不变。 | `CreativeReviewTest`；真模型审片一致性未测。 |
| `creative/storyboard.md` | composition 首句写主体与尺度；超过 1.2 秒的停留在 actions 声明「停住：」；首镜只立钩子；画法表述改为“六种讲解画法或停住/回场/合体”，与契约报错一致。 | `CreativeDirectorTest`、`CreativeContractsTest`、`CreativeOpeningTest`。 |
| `creative/scene-plan.md`、`scene-rules.md`、`CreativeSceneSpec` | 大主体只认被动作作用的实体，底板不再替主体达标；只有镜头运动时沿用旧口径。去掉两份文件之间重复的时间与返工规则。 | `CreativeSceneSpecTest.bigBackdropDoesNotStandInForSmallActedSubject`、`CreativeSceneCompilerTest`。 |
| `creative/visual.md`、`narrative.md` | geometry 写宽高比、相对尺寸、锚点和连接方式，补“只有形容词”的反例；hookText 与首镜字幕改为“沿用主体、数字与单位，不得矛盾”，与 `AttentionContract` 一致。 | `CreativeDirectorTest`；母题跨镜一致性需真跑。 |
| `CreativeScenes` 返工与检查 | 返工意见按最近一次为准，更早意见去重、最多 3 条；有上一版时先交付后读卡；上一版说明不再称“已过单镜审查”；单镜版式检查只记录；`worldLine` 去掉写死在 Java 里的主体占比与折纸要求。 | `ShotAcceptanceWiringTest`、`CreativeOpeningTest`；是否改为拦截，待真跑误报率。 |

## 下一步可验证项

1. 使用允许的 `typesafe/jev` 与 `deepseek/deepseek-v4.1-flash`，对固定样本按同一模型/参数跑视频 6 个主题、文章 6 个素材；先不启用 V3 自动消费和真实发布。API 调用需走用户钥匙，成本按调用账本另报；本次没有花真实额度。
2. 视频看片由遮字幕联系表与现有 `creative-qa`/规则一起判定：主体能否命名、动作是否真实发生、采取了哪些世界色与静帧层级；不能把模型总分当唯一证据。
3. 文章使用现有人工盲评和阶段产物，不用旧 `V3` 汇总字段冒充结果。无法在自动消费模式下得到的结果标为未验证。
4. 为多源逐段出处、语义审稿独立身份、发布库存 ID 对齐建立契约后再扩评测；在此之前不报告这些维度的胜率。

## 版本与可追溯

- Prompt 定义版本：本工作区 Diff / 对应 Git 提交（尚未提交）。组装版本的运行时 SHA：`OpenAiModelClient` 现在记录 system SHA，但阶段缓存仍是 Java 计算的现有版本指纹；历史运行需要查看已存命名的 prompt 版本，不能推算未记录的 SHA。
- 文章语义复核改 `semantic-claim-v3`。视频 Prompt 为游戏改动，不宣称既有生成会加载新资源，除非重启运行进程。
