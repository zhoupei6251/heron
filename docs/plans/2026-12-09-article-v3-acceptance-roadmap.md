# Heron 图文线验收路线

> 2026-12-09 · 接手入口 · 范围：今日头条图文 `article-v3/2`。本文是验收路线，不是已通过记录，不授权变更配置、登录平台或真实发布。

**顺序：先验证现有链路能冻结、能拒绝、能续做，再对照成稿质量；只有失败证据指向特定缺口，才考虑引入工具。** 执行会话先盘点已有 Run、版本、冻结包和回执；能用已有证据的，不重复跑。需要补跑时以实际工作树、运行环境和已加载的提示词为准，区分「源码存在」「本地/沙箱通过」「真实平台通过」。

## 1. 基线与边界

- [V3 六阶段](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ArticleV3StageService.java:64)：`research.fetch → editorial.plan → draft.compose → visual.acquire → quality.audit → bundle.freeze`。已有[图文编辑台](../../../heron-ui/src/views/heron/article/studio/index.vue:6)可按版本查证据、Claim、审稿和视觉。代码存在不证明当前样本已跑通。
- **保持一个可追溯的稿件版本。** 内部以冻结的结构化稿件为准；[组包](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ArticleBundleService.java:112)导出 `article.md`，由 Markdown 渲染 `article.html` 预览，`assets.json` 绑定图位、来源、作者、许可和图片指纹。HTML 不作为另一个可独立编辑的正文源；[受控发布 Worker](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ToutiaoArticleWorker.java:47)使用结构化正文和素材清单，不直接提交预览 HTML。
- **首轮终点是本地冻结包及沙箱回执。** [沙箱](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ArticleSandboxPublisher.java:30)校验包和图片指纹、图位与文件，不接触今日头条。使用现有开发环境、模型白名单和图源授权规则；不放松事实、版权、独立审稿或发布闸。不因本文启动线上部署或真实账号操作。
- [已有开发库案例](2026-12-09-article-v3-local-repair-design.md:5)：一次约 22 分钟的复跑约有 17 分钟花在审核和修订，最后被事实闸拒绝。这个样本帮助定位优先检查项，不能推成整体失败率或稳定性结论。

## 2. 第一轮：三个样本验证出包、拒绝和恢复

| 样本 | 要验证什么 | 通过证据 |
| --- | --- | --- |
| T01 正常稿：来源正文完整、事实和图源可核验 | 从现有热点候选走完 V3 六阶段并完成本地沙箱校验 | 有相互对应的 Run、版本和冻结包；核对 `article.md`、`article.html`、`assets.json` 与实际图片，版本和包指纹与回执一致。人工核对标题兑现、正文图片位置、图注和许可。 |
| T02 来源冲突或证据不足 | 冲突可追溯，未证实说法不写成确定事实 | 记录相互冲突的来源及承诺。可以在证据内收窄后出包；若关键结论仍撑不住，须指出哪道闸、哪个主张、为什么拒，不能生成可发布回执。 |
| T03 授权失败并恢复 | 未知许可不能放行；用同一 Run 验证恢复边界 | 注入或复用一条可稳定复现的授权失败样本，记录图位和失败码；换成可核验的合规素材后，检查不受影响阶段是否复用、被换图影响的阶段是否重做。冻结重试不重复建版本，且产物仍指向同一任务。 |

每条样本都记录六阶段状态、首个阻断位置、耗时；**主动核对 `quality.audit` 的修订轮数、事实问题是否收敛、纯文字修订是否触发不必要的重搜**。恢复验证从真实的已有失败或可控用例开始，不靠改闸或伪造回执制造通过。

### 六阶段取证清单

| 阶段 | 最小证据 |
| --- | --- |
| `research.fetch` | 来源或快照标识、正文是否完整；原始来源、转载与冲突能否区分。 |
| `editorial.plan` | 读者问题、标题承诺、内容增量；计划中的关键主张有依据。 |
| `draft.compose` | 版本/初稿指纹；标题与开头承诺能在正文落点兑现，稿件不只是同义改写。 |
| `visual.acquire` | 图片回答哪个段落问题；图位、来源页、作者、许可、图注和字节指纹是否能回查。 |
| `quality.audit` | 事实、编辑、视觉问题分开；报出原句或图位、对应证据及修订/拒绝原因，记修订次数、重搜与否、阶段耗时。 |
| `bundle.freeze` | 版本、包指纹、产物和审稿结论相互绑定；[冻结恢复路径](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ArticleV3StageService.java:522)应复用原版本，必须核对实物存在，不能只看成功状态。 |

记录格式：`样本 / 项目、Run、任务、版本标识 / 提交与工作树状态 / 输入与包指纹 / 六阶段证据及耗时 / 修订轮数 / 首个失败「闸＋输入＋原因」 / 恢复结果 / 沙箱回执 / 结论`。结论注明「有代码未验」「通过」「未通过」「未运行/缺证据」。失败样本也计入；三个样本只证明这些路径的行为，不证明稳定产能。不在路线或共享报告里贴密钥、会话数据或完整私有稿件。

### 首轮盘点结果（2026-12-09，本机 `heron_dev`，只读）

盘点时工作树基线为 `954e78dcd`，有未提交改动；历史 Run 未绑定构建提交或 JAR 指纹，不能把当前源码当成历史运行版本。已核对 `heron_production_task`、`heron_run_task`、`heron_task_attempt`、正式版本、产物、沙箱及发布记录，并检查本地包实物。盘点范围内 **16 条 `article-v3/2` Run 均失败，无正式版本、冻结包或沙箱回执**；Run 行中与 Run ID 相同的 `version_id` 未关联到正式版本，不能算已冻结。未触发任何新 Run、重试、沙箱提交或真实发布。

| 样本 | 已有证据与结论 | 缺口与下一步最小验证（未执行） |
| --- | --- | --- |
| **T01 正常稿** | **未通过。** 苹果自助维修样本已有完整来源、策划、初稿和视觉候选；最新六阶段 Run 在 `quality.audit` 被数字闸拒绝，未冻结、未到沙箱。另有 `article-v3/1` 历史包实物通过离线指纹核对，但不能替代六阶段出包或沙箱回执。 | 缺 `quality.audit` 通过、同 Run 的正式版本/包与本地沙箱回执。先用冻结输入在离线用例中重现审后第 2 段跨卡数字；输入不变且可重试时，只补 `quality.audit` 及后续冻结。若出包，再核对标题兑现、图位、图注及许可；仅通过本地沙箱取得回执，分别校验登记的包与回执 SHA。 |
| **T02 来源冲突或证据不足** | **证据不足的拒绝分支有实跑证据。** 苹果维修样本把耳罩折算价从原文 `460.9 元` 写成 `461 元`，质审明确拒绝，冻结未执行、未产生回执。此例只有一个来源，**不证明多来源冲突处理通过**。 | 多来源分支首先缺 `research.fetch` 的两份原文及同一主张的冲突位置。用两份固定正文构造一个相互矛盾的价格主张，先核对语料/简报是否保留双方来源与限定词，再只验证该主张在审核中被收窄或拒绝；不用重新跑已证实的单来源退稿。 |
| **T03 授权失败并恢复** | **未运行完整样本，只有分段回归证据。** 历史 V3/2 Run 有配图拒绝，但报的是封面/数量契约，不是许可拒绝；不能算本样本通过。已有 Mockito 报告分别覆盖许可拒绝、未知权利阻断与冻结幂等。 | 缺同一 Run 的确切失败图位、版权错误码、合规替换后的重做/复用和实际版本/包。用固定审核稿与图候选，先在本地注入一个确定失败的图位（如让组包加载该图返回 `article_image_license`）；记录失败后持久化状态。只替换该图，再走现有受支持的阶段入口：无改图能力就记录阻断点，不改库伪造同 Run 恢复。成功时核对上游哈希不变、受影响输出重算；再验证一次冻结恢复是否复用同版本且包实物可读。 |

#### 可追溯记录

六阶段按 `research.fetch / editorial.plan / draft.compose / visual.acquire / quality.audit / bundle.freeze` 顺序记录。成功状态仅表示阶段完成，不能代替人工内容判断。SHA 前缀仅用于定位；旧包的正文和包指纹另列全值。

- **T01 · 最新 V3/2**：项目 `2130572900711948288`，决策 `2130572900342849536`，Run `2130572900858748928`，质审任务 `2130572901131378688`；输入 SHA `69ccc866e186…`。取证为 [IT之家正文](https://www.ithome.com/1/038/963.htm)，冻结语料 `2130572917015207936`（正文 1132 字符，1 来源、无补充来源）；策划 `2130573422441422848` 以换屏价格、旧屏抵扣为读者判断落点；初稿 `2130575717400993792`（`7c634d9ae8d3…`）；视觉候选 `2130575745251172352`（`74fc279569a5…`，4 个候选图位，不是最终图位及许可验收）。本机已校验上述本地产物字节哈希。阶段 **成功 19.3 秒 / 成功 1 分 41.8 秒 / 成功 9 分 7.1 秒 / 成功 6.6 秒 / 失败 3 分 26.9 秒 / 阻塞未运行**，Run 共约 **14 分 42 秒**。首个可见闸为初稿的第 1 段 `6460` 在本段引文中找不到匹配，初稿定向修复后过关；终止闸为质审候选触发 `article_auto_contract`，第 2 段数字 token `6`、`460` 不在本段证据卡。**冻结初稿的第 2 段没有 `6,460`**，不可把日志里的审后候选与冻结初稿混为一稿；失败候选无落库实物。质审第 1 轮停止，未提交修订候选复审，无重搜或独立语义复核完成记录。无正式版本、冻结包和回执。
- **T01 · 历史对照，不计 V3/2 通过**：特斯拉排队样本项目 `2129768748624789504`，`article-v3/1` Run `2129768748691898368`，正式版本 `2129770124595576832`（审稿 `pending`），`RENDER` `2129770391982456832`。实物是 ZIP（存储键以 `.json` 结尾），SHA-256 `6661d4e26b95f25a7cfab1626360679cfb47e2057efa3549a2431d744b15a80b` 与产物记录一致；清单正文 SHA-256 `3a8d0188241e43cdd9ed8a52b764afe1caf10501498d35b320530bc6958d3a3c` 与版本一致。ZIP 含 `article.md`、`article.html`、`assets.json`、质量报告及第 1、3、4 段三张图；第 3 段兼封面，三个文件引用和图片 SHA 均匹配，清单有作者、来源页、图注、许可与授权证据字段，许可标为 `CC-BY`。未人工复核效果或外部许可，未找到与此版本匹配的沙箱登记包或回执。历史单测 `ArticleBundleServiceTest.generatedArchiveIsStableAndAcceptedByTheLocalPublisher` 通过不能替代真实样本回执。
- **T02 · 单来源拒绝**：项目 `2130556832538943488`，Run `2130556832668966912`，质审任务 `2130556832908042240`；输入 SHA `01a66090887c…`；冻结语料 `2130556851434283008`、初稿 SHA `f44991b4f0ab…`、视觉 SHA `04545e8320cb…`。阶段 **成功 25.5 秒 / 成功 1 分 33.2 秒 / 成功 2 分 44.3 秒 / 成功 6.3 秒 / 失败 / 阻塞未运行**。质审两次模型超时（9 分 35 秒、9 分 26 秒），第三次约 **22 分 57 秒**后拒绝；第三次 3 轮修订分别为 `NUMBER` 第 1 段、`FACT` 第 2 段、`NUMBER` 第 4 段，三轮均记录 `visualResearched=false`。预算耗尽时，新发现的第 5 段 `461 元` 因原文只支持 `460.9 元` 被 `article_auto_review_rejected` 拒绝。无正式版本、冻结包和回执。多来源冲突仅有 [研究简报固定输入回归](../../ruoyi-modules/ruoyi-heron/src/test/java/org/dromara/heron/content/research/ArticleResearchBriefTest.java:16)，不计入实跑。
- **T03 · 不等价的历史配图拒绝**：项目 `2130220469922713600`，Run `2130220470497333248`，质审任务 `2130220471193587712`；输入 SHA `495245e0af15…`，视觉 SHA `8f56552c1768…`。阶段 **成功 0.5 秒 / 成功 1 分 33.9 秒 / 成功 2 分 8 秒 / 成功 29.1 秒 / 失败 / 阻塞未运行**。质审首次 `model_failed`（15 分 19 秒），第二次 `article_auto_image_review`（21 分 10 秒），没有可核验的许可失败图位、修订轮数、重搜或恢复证据，也无正式版本、包或回执。保存的单测结果： [组包许可拒绝](../../ruoyi-modules/ruoyi-heron/src/test/java/org/dromara/heron/content/article/ArticleBundleServiceTest.java:129) 返回 `article_image_license`；[发布准入样例](../../ruoyi-modules/ruoyi-heron/src/test/java/org/dromara/heron/content/article/application/ArticlePublishAdmissionServiceTest.java:71) 的 `p1` 为 `UNKNOWN` 时拒绝，`LICENSED` 正例另测；[冻结重试样例](../../ruoyi-modules/ruoyi-heron/src/test/java/org/dromara/heron/content/article/ArticleV3StageServiceTest.java:85) 复用模拟版本 `77` 且不再插入版本，不证明同 Run 实物恢复。

## 3. 内容质量：成稿到手后再比增量

1. **编辑对照**：沿用[局部修订验收设计](2026-12-09-article-v3-local-repair-design.md:36)与[现有盲评入口](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/application/ArticleEvalService.java:33)。若验证 Nuwa 式审稿改动，固定语料、初稿、图源、模型和阈值，只换新旧审稿提示词；记录冻结包产出数、硬闸漏放、误退稿、耗时和修订轮数。只对两边都有正式版本的稿件盲评标题兑现、段间推进和事实保真，不为失败样本伪造正式稿。
2. **配图对照**：选同一篇已审稿，保留封面、正文和其他图；仅将一张没有信息增量的正文图替换成可核对的对比图、流程图或时间线。对照两版问「哪张图更快回答本段的问题？」同时查图注、来源、许可及手机端可读性。参考[宝玉配图工作流](https://github.com/JimLiu/baoyu-skills/blob/main/skills/baoyu-article-illustrator/references/workflow.md)定图的用途，[AntV 画廊](https://infographic.antv.vision/gallery)选表达形式；数值和限定词从冻结证据取得，不让渲染工具补事实。
3. **按失败原因选工具**：正文反复缺段或混进导航，才拿同一批失败网页对照 [Firecrawl](https://github.com/firecrawl/firecrawl) 或 [Crawl4AI](https://github.com/unclecode/crawl4ai)；正文完整但报道高度同质，先借 [STORM](https://github.com/stanford-oval/storm) 或 [DeerFlow](https://github.com/bytedance/deer-flow) 的问题拆解。已有 [TrendRadar 评估](../../2026-11-20/trendradar-analysis/outputs/trendradar-analysis.md:10)，不默认增加热榜入口。工具参考不是接入决定；实际复用前核对许可、外发边界和增益。

内容复盘把**选题价值、信息增量、叙事质量、视觉质量**分开，不拿字数、图片数、总分或一次沙箱通过当作内容竞争力。编辑主观分与事实硬闸的判断分别记录。

## 4. 平台边界与效果回看

- 平台验收独立于本路线首轮。若另行授权，先确认[真实出口的准入条件](2026-12-03-hot-article-auto-toutiao-operations.md:33)，再做经批准的平台验证。只有可核对的实际文章页及与冻结版本相符的正式回执才记为真实发布；`submitted`、`unknown` 和沙箱回执都不计为 `published`，不对未知状态盲目重提。
- 真实效果须绑定文章版本、发布记录、渠道和观测时间窗。只统计平台实际提供的阅读、完读或互动指标；没有可用分母或样本不足时明确标记，不拿离线盲评替代线上表现。
- 接手时先交付三样东西：**三条样本结果、首个可复现阻断、下一项最小验证**。仅对有证据的缺口列改进任务，不用这份路线触发全仓重构。
