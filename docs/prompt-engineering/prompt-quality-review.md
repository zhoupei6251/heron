# Prompt 质量审查（2026-12-10）

## 这份文档回答什么

不是“提示词够不够长”，而是“模型拿到后有没有足够信息做对”。本轮对 `src/main/resources/prompt/` 下 57 份资源做了一次人工抽查，用同一张评分卡判断哪些提示词缺少可执行信息，并改写其中 8 份。评分是工程审查，不是模型跑分；真实产出质量仍未验证。

## 评分卡

每维 0–2 分，满分 14 分。

| 维度 | 0 分 | 1 分 | 2 分 |
|---|---|---|---|
| 角色与目标 | 没有角色，或角色与任务无关 | 有角色，但目标含糊 | 角色、服务对象、边界都明确 |
| 输入与信任边界 | 不知道输入是什么 | 提到输入，但没定优先级 | 输入字段、优先级、资料不执行指令都写清 |
| 完成标准 | 没有验收标准 | 有标准但不可判定 | 能逐条判断“做完没有” |
| 判断方法 | 只有结论要求 | 有步骤但缺取舍 | 有顺序、阈值、弱/强对照 |
| 输出契约 | 与程序解析不一致 | 结构对但边界不全 | 字段、枚举、长度、空结果都与程序一致 |
| 示例与自检 | 都没有 | 只有其一 | 有正反例和提交前自检 |
| 失败语义 | 不知道失败怎么办 | 提到失败但无动作 | 空结果、不合格、拒绝、回退都明确 |

等级：A ≥12，B 9–11，C ≤8。C 级优先改写；B 级只在有真实故障或高影响时动；A 级不为了“更长”重写。

## 抽查结果

本轮抽查 22 份“模型要做判断或生成”的提示词；栏目片段、请求模板、局部补丁不计入独立评分，另列在文末。

| 提示词 | 角色 | 输入 | 完成 | 方法 | 输出 | 示例 | 失败 | 总分 | 等级 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `shot-director/shot-director.md` | 2 | 2 | 2 | 2 | 2 | 1 | 2 | 13 | A |
| `creative/narrative.md` | 2 | 2 | 2 | 2 | 2 | 1 | 2 | 13 | A |
| `creative/visual.md` | 2 | 2 | 2 | 2 | 2 | 1 | 2 | 13 | A |
| `creative/storyboard.md` | 2 | 2 | 2 | 2 | 2 | 0 | 2 | 12 | A |
| `treatment/treatment.md` | 2 | 2 | 2 | 2 | 2 | 1 | 2 | 13 | A |
| `review/quality-review.md` | 2 | 2 | 2 | 2 | 2 | 0 | 2 | 12 | A |
| `review/creative-review.md` | 2 | 2 | 2 | 2 | 2 | 0 | 2 | 12 | A |
| `review/evidence-review.md` | 2 | 2 | 2 | 1 | 2 | 1 | 2 | 12 | A |
| `research/researcher.md` | 2 | 2 | 2 | 2 | 2 | 0 | 2 | 12 | A |
| `research/verifier.md` | 2 | 2 | 2 | 2 | 2 | 0 | 2 | 12 | A |
| `data-board/title-contract.md` | 2 | 2 | 2 | 2 | 2 | 1 | 2 | 13 | A |
| `toutiao-article/plan.md` | 2 | 2 | 2 | 2 | 2 | 0 | 2 | 12 | A |
| `toutiao-article/editorial-review.md` | 2 | 2 | 2 | 2 | 2 | 0 | 2 | 12 | A |
| `data-board/script-contract.md` | 2 | 2 | 2 | 1 | 2 | 0 | 2 | 11 | B |
| `data-board/story-contract.md` | 2 | 2 | 2 | 1 | 2 | 0 | 2 | 11 | B |
| `publish-curator/curator.md` | 2 | 2 | 2 | 1 | 2 | 0 | 2 | 11 | B |
| `strategy/hypothesis.md` | 2 | 2 | 2 | 1 | 2 | 0 | 2 | 11 | B |
| `news-explainer/selection.md` | 2 | 2 | 2 | 1 | 2 | 0 | 2 | 11 | B |
| `trend-learn/technique-card.md` | 2 | 2 | 2 | 1 | 2 | 0 | 2 | 11 | B |
| `news-explainer/writing-style.md` | 1 | 2 | 2 | 1 | 2 | 0 | 1 | 9 | B |
| `knowledge-explainer/writing-style.md` | 1 | 2 | 2 | 1 | 2 | 0 | 1 | 9 | B |
| `data-board/routing.md` | 2 | 2 | 1 | 2 | 2 | 0 | 2 | 11 | B |

B 级不等于差。它们多数已有完整输出契约和硬约束，缺的是示例或自检；在真实故障出现前不做“为整齐而重写”。

## 本轮改写的 8 份

| 提示词 | 改前 | 改后 | 主要补什么 |
|---|---:|---:|---|
| `creative/director-repair-select.md` | 2 | 13 | 补候选补丁字段、配方工具、选择顺序、只输出单数字的契约、自检 |
| `review/shot-visual-frame.md` | 2 | 12 | 补证据纪律、五问裁决、只看单帧、findings 上限、JSON 契约 |
| `creative/storyboard-repair.md` | 4 | 12 | 补修复流程、最小改动、字段保全、时间不变量、只输出点名镜头 |
| `trend-learn/selection.md` | 6 | 13 | 补四步筛选、`relevance` 分档、排重、空结果、理由写法、自检 |
| `creative/scene-plan.md` | 5 | 12 | 补母题查法、动作拆分、组件选择、布局阈值、时间校验、自检 |
| `knowledge-explainer/selection.md` | 7 | 14 | 补选题四步、候选差异、标题/钩子强弱例、空结果、自检 |
| `toutiao-article/semantic-review.md` | 8 | 14 | 补逐条判断顺序、三种状态边界、口径/范围/限定词对照、编辑结论、示例 |
| `research/data-summary-l1.md` | 6 | 14 | 补 OBSERVE/REJECT 判定顺序、来源与可验证性、反例、两行输出 |

### 改写的共同原则

1. **先保留程序契约，再谈表达。** 所有字段名、枚举、长度、空结果行为都以调用方解析为准，不新增 Java 不认识的字段。
2. **把“好”拆成可判断的动作。** 例如“相关”拆成题材匹配、可拆解性、证据密度、排重；“支持”拆成主体、口径、方向、限定词。
3. **给失败路径。** 空数组、`REJECT`、`INSUFFICIENT`、`needs_review`、回退规则方案都要写清楚，避免模型用凑数或含糊话绕过。
4. **示例只示范判断，不携带事实。** 避免模型把示例里的数字、ID 当输入事实。
5. **长度服从信息密度。** 8 份改写后为 413–1353 字符；没有一份为了“像爆款提示词”而灌水。

## Markdown 格式归一

内容之外，格式也做了一次统一，避免“有的像文档、有的像草稿”。

- **补一级标题与分节**：`creative/narrative`、`creative/visual`、`creative/storyboard`、`treatment/treatment`、`research/researcher`、`research/verifier`、`review/creative-review`、`review/repair-diagnosis`、`trend-learn/technique-card`、`trend-learn/visual-distill` 原先直接从正文开始；现统一为 `# 标题` + `## 角色/输入/标准/方法/输出/自检` 等实际分节。
- **片段不伪造标题**：`creative/scene-rules`、`editorial/story-rewrite-request`、`review/shot-visual-frame-request`、`toutiao-article/local-review-addendum` 是拼接片段或请求模板，统一用 `##`，不冒充独立 system。
- **空白与结尾**：所有 57 份资源统一标题前后空行、段落单空行、无连续空行、无行尾空格、文件末尾一个换行。
- **局部短文件补节**：`toutiao-article/local-editorial-repair`、`local-number-repair`、`account-profile` 补 `## 输入与边界`、`## 输出`、`## 硬约束`，让短文件也有可扫描结构。
- **不改语义**：这一轮格式归一没有增删规则、字段或阈值；`creative/storyboard` 的 `{{opening_ms}}` / `{{action_evidence_ms}}` 和 `scene-plan` 的变量都保留。
- **格式闸门**：`PromptGoldenContractTest.productionPromptsAreWellFormedMarkdown` 扫描 `resources/prompt` 下全部 Markdown，检查标题开头、标题前后空行、行尾空白、连续空行和文件末尾换行；以后新增提示词格式不合规会直接失败。

格式规则已写入 [`prompt-engineering-guide.md`](prompt-engineering-guide.md) 的“Markdown 文件规范”，后续新增资源按同一标准检查。

## 本轮借鉴的 Agent/Skill 模式

这轮不是照抄某个仓库的提示词，而是借它们的结构约束。公开项目里反复出现的原则是：一个 skill 只做一件有边界的事；先写清目标和完成标准；把判断步骤、示例和检查点写出来；缺证据时明确停手，不靠猜。

| 来源 | 借用的模式 | 落到 Heron 的改动 |
|---|---|---|
| [anthropics/skills](https://github.com/anthropics/skills) | 一个 skill 一个明确职责；说明何时适用；用示例和检查点验收；按需加载引用资料 | 复杂提示词补“工作流”和“交付前自检”，不把创作、审稿、发布混成一个角色 |
| [LangGPT](https://github.com/langgptai/LangGPT) | Role / Goal / Done Criteria / Non-Goals / Workflow / Rules 的结构化写法 | 把原有“合格标准”落成可逐条执行的交付前检查，减少“知道标准但交付时漏掉” |
| [12-factor-agents](https://github.com/humanlayer/12-factor-agents) | 拥有上下文窗口；小而专注的 agent；压缩错误；状态可复现 | 只给本阶段需要的证据；缺证据时给 `unknown`/`hold`，不把猜测写成结论 |
| [promptfoo](https://github.com/promptfoo/promptfoo) | 用 assertions 和固定测试用例做回归，而不是只靠读 prompt 感觉 | `PromptGoldenContractTest` 的 Golden 案例与静态闸门继续扩展 |
| [GitHub: Build once, run on any agent](https://github.blog/ai-and-ml/github-copilot/build-once-run-on-any-agent-a-practical-guide-to-agent-skills/) | 把检查和人工确认点放进工作流；审稿发现必须带证据 | `quality-review` 的判定顺序、`curator` 的评分证据、`editorial-review` 的分级顺序 |

这些模式只借“怎么组织判断”，不借具体业务措辞、模型设定或某个仓库的专有 prompt。

完整的 9 个仓库笔记见 [Agent Skills 与提示词工程学习索引](../learning/agent-skills/README.md)。本轮扩展阅读了 `mattpocock/skills`、`anthropics/skills`、`emilkowalski/skills`、`obra/superpowers`、`multica-ai/andrej-karpathy-skills`、`Leonxlnx/taste-skill`、`addyosmani/agent-skills`、`f/prompts.chat`、`dair-ai/Prompt-Engineering-Guide`，逐个记录“值得学 / 不要照搬 / 落到 Heron”。

## 结构与检查点补强

这轮没有重写所有提示词，只挑“模型知道标准但交付时容易漏”的环节，把标准变成顺序和检查点。

| 提示词 | 补的结构 | 防的具体问题 |
|---|---|---|
| `creative/narrative.md` | 五条交付前自检 | 变化句找不到证据、前 3 秒空转、叙事拍可删、揭示不回答开场、钩子分数不够 |
| `creative/visual.md` | 五步工作流 + 五条交付前自检 | 跳过事实直接选风格、母题不可画、世界一镜一换色、色板与底色不一致、装饰压过知识关系 |
| `treatment/treatment.md` | 五条交付前自检 | 体验弧说不清、`visualIntent` 不可拍、镜头可随意互换、母题不贯穿、镜数不对 |
| `review/editorial-review.md` | 三级判定顺序 | 先用“读起来不顺”挑刺，再倒推严重度，制造假阻断 |
| `review/quality-review.md` | 四步判定顺序 | 先有结论再补 locator、把主观意见写成 objective/blocker、`repairable` 越界 |
| `publish-curator/curator.md` | 评分证据 + keep/hold/reject 对照 | note 写空话、缺证据拿别的维度补、hold 时猜质量、reject 理由不可复盘 |

这些改动只把原有合格标准转成可执行检查，没有新增字段、阈值或业务规则。

## 反借口与红旗补强

模型最常见的失败不是“不会”，而是“知道规则后给自己找理由跳过”。这一轮把常见借口和交付前红旗写进 9 个高风险提示词：

| 提示词 | 补的段落 | 防的失败 |
|---|---|---|
| `creative/narrative.md` | 常见偏差与纠正 | 没证据先写抓人变化、开头空转、结尾回锅 |
| `creative/visual.md` | 常见偏差与纠正 | 光效替代母题、一镜一换色、堆参考卡 |
| `treatment/treatment.md` | 常见偏差与纠正 | 流程当体验弧、`visualIntent` 只有形容词、按素材方便排序 |
| `review/quality-review.md` | 常见借口与驳回 + 红旗 | 没 locator 先给结论、主观意见写 blocker、滥用 `repairable` |
| `research/verifier.md` | 常见借口与驳回 | 同源转载当多源、数字对上就 `AGREE`、相关当因果 |
| `publish-curator/curator.md` | 红旗 | 空泛 note、hold 不写缺口、reject 用“质量差” |
| `review/editorial-review.md` | 红旗 | 全标 BLOCKER、PASS/FAIL 结构错、`segmentId` 为空 |
| `trend-learn/technique-card.md` | 红旗 | 工具没成功就写、`reusablePoints` 空泛、编造 Profile id |
| `news-explainer/selection.md` | 红旗 | 凑数选通稿、旧闻放行、`reason` 没有具体事实 |

这些段落只复述已有规则，没有新增业务判断；`PromptGoldenContractTest.highRiskPromptsCarryRebuttalsOrRedFlags` 会检查它们没有被删掉。

## 示例补强

规则能防住“不知道要做什么”，示例才能防住“知道规则但判断偏了”。本轮给 7 份判断型提示词补了正例/反例，全部标注“只示范判断，不照抄”。

| 提示词 | 补的对照 | 防的具体错误 |
|---|---|---|
| `data-board/title-contract.md` | 合格标题 / 方向相反且含禁用词 / 无事实的标题党 | 标题为了戏剧性改涨跌方向、堆“必涨/抄底” |
| `review/editorial-review.md` | `BLOCKER` / `MAJOR` / `MINOR` / `PASS` 四档对照 | 把措辞问题报成阻断，或把口径错位降成小问题 |
| `strategy/hypothesis.md` | 无分组无证伪的弱假设 / 预测性表述 / 可证伪的强假设 | 把相关性写成预测，或 `falsifyIf` 写空话 |
| `news-explainer/selection.md` | 合格候选 / 通稿、旧闻、促销三类淘汰 / 全不合格 | 为了凑一条选中促销或厂商通稿 |
| `research/verifier.md` | `AGREE` / `DISAGREE` / `UNCERTAIN` 三种判定 | 样本不足却判 `AGREE`，或把推断越界当事实 |
| `creative/visual.md` | 叫不出、变不动、无几何的弱母题 / 可命名、可变化、可复用的强母题 | 用“能量场”“发光粒子”这类不可画、不可复用的母题 |
| `trend-learn/technique-card.md` | 空泛的 `reusablePoints` / 可执行的动作描述 / 无真实 Profile id 的匹配 | 写“节奏很好”“画面高级”，或编造 Profile id |

这些示例不改变输出字段，也不携带生产候选的事实；示例里的数字、分组名、Profile id 都明确标成结构示意或占位符。它们的作用是让模型看到“差在哪”，不是让模型照抄一段答案。

- **回归闸门**：`PromptGoldenContractTest.judgementPromptsCarryContrastExamples` 检查这 7 份仍然保留“只示范判断”标注和反例/失败判定；删掉示例会直接测试失败。

## 参考的公开范式

| 来源 | 借用的做法 | 落到哪里 |
|---|---|---|
| [LangGPT](https://github.com/langgptai/LangGPT) | Role / Profile / Goal / Skills / Rules / Workflow / Initialization 的分层；先定角色和完成标准，再写规则 | 8 份改写都按“角色—输入—完成标准—流程—输出—自检”组织 |
| [Anthropic Prompt Engineering Tutorial](https://github.com/anthropics/prompt-eng-interactive-tutorial) | 明确成功标准、给示例、让模型先分析再结论、用清晰分隔符 | 语义复核的“先定位再判定”、画面审稿的“先描述再裁决” |
| [OpenAI Cookbook](https://github.com/openai/openai-cookbook) | 结构化输出、明确字段、少用模糊形容词 | 所有 JSON 契约与枚举都逐字对应 Java parser |
| [promptfoo](https://github.com/promptfoo/promptfoo) | 把提示词当代码测：固定用例、断言、CI 回归 | `PromptGoldenContractTest` 与 `prompt-golden/cases.json` |
| [DSPy](https://github.com/stanfordnlp/dspy) | 用指标驱动提示词迭代，而不是只靠主观改写 | 先定确定性断言（ID、引文、数字、拒绝行为），再谈语义质量 |
| [awesome-chatgpt-prompts](https://github.com/f/awesome-chatgpt-prompts) | 角色设定能稳定口吻和关注点 | 只借“角色+任务+约束”的骨架，不照搬“Act as…”式空泛开头 |

这些项目解决的是不同问题：LangGPT 给结构，Anthropic/OpenAI 给消息与输出纪律，promptfoo/DSPy 给评测闭环。Heron 需要的是三者合起来，而不是抄某一份“万能提示词”。

## 没有改的

- **A 级提示词**：`shot-director.md`、`narrative.md`、`visual.md`、`treatment.md` 等已在上一阶段按“标准—方法—边界—自检”重写，本轮只复核，不再加长。
- **B 级提示词**：`curator.md`、`hypothesis.md`、`news-explainer/selection.md` 等契约完整，缺示例但不影响当前程序闸门；等真实模型跑出具体失败样本再改，避免凭空加规则。
- **片段型资源**：`data-board/columns/*` 是栏目片段，`shot-visual-frame-request.md`、`story-rewrite-request.md` 是请求模板，`local-*-repair.md` 是局部补丁；按“片段是否说清本段职责”判断，不按独立提示词评分。
- **`auto_review.md`**：未发现生产读取入口，仍只作为工程资料，不纳入生产提示词质量结论。

## 验证边界

- 本轮修改了 8 份提示词、统一了 57 份 Markdown 格式，并新增 1 个静态格式测试；没有改 Java DTO、Parser、Validator，输出契约按现有调用方核对。
- 没有调用真实模型，因此“改写后模型一定更好”不成立；能证明的是提示词信息更完整、契约未漂移、静态测试可回归。
- 下一步应把 8 份改写各配 2–3 个固定输入，跑同一模型对比：结构化输出成功率、字段完整率、空结果是否合理、人工盲评；没有这些数据前不报告胜率。
