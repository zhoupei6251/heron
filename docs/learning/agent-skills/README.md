# Agent Skills 与提示词工程学习索引

> 收录日期：2026-12-11。只记录可迁移的做法与边界，不复制原文。各仓库许可不同，引用原文、脚本或素材前先看对应 LICENSE。

## 为什么收录这 9 个仓库

它们覆盖了提示词工程的不同层面，放在一起看，比单独收藏“万能提示词”更有用：

- **Agent Skills 结构**：一个技能如何定义职责、触发条件、步骤、示例和验收。
- **工程方法论**：如何把“先想清楚、再动手、做小改动、用证据验收”写进工作流。
- **审美与反模式**：如何把“高级感”拆成可检查的错误清单和交付闸门。
- **提示词技术**：少样本、思维链、自洽、提示链、RAG、评测与对抗性检查。

## 一眼看差异

| 仓库 | 最值得学 | 不要照搬 | 在 Heron 的落点 |
|---|---|---|---|
| [mattpocock/skills](https://github.com/mattpocock/skills) | 小而可组合；用户触发与模型触发分开；先“拷问”需求；共享词汇表 | Git 工作流、命令体系、具体工程流程 | 阶段提示词保持单一职责；先对齐再生成；用统一术语减少啰嗦 |
| [anthropics/skills](https://github.com/anthropics/skills) | `SKILL.md` 的 name/description、自包含目录、说明+示例+指南、按需加载 | Claude 插件元数据和具体工具调用 | `resources/prompt` 作为唯一真源；Markdown 规范；引用资料按需加载 |
| [emilkowalski/skills](https://github.com/emilkowalski/skills) | 把“没品味”拆成具体错误和修法；严格审稿；把纠正沉淀成规则 | 动画曲线、UI 库和前端实现细节 | `creative/visual` 的常见偏差；审稿红旗；交付前自检 |
| [obra/superpowers](https://github.com/obra/superpowers) | 先脑暴→规格→计划→执行→TDD→审稿→收尾；工作流是强制而非建议；证据优先 | 多 Agent 编排和具体编码命令 | 复杂提示词的阶段闸门、自检和失败语义 |
| [multica-ai/andrej-karpathy-skills](https://github.com/multica-ai/andrej-karpathy-skills) | 先想再写；简单优先；外科手术式改动；把任务改写成可验证目标 | 代码审查、测试和重构的具体做法 | 非目标、最小改动、成功标准、不确定时停手 |
| [Leonxlnx/taste-skill](https://github.com/Leonxlnx/taste-skill) | 先分类再设计；一套设计系统；真实素材；浏览器检查 PASS/WARN/FAIL；最多三轮收尾闸门 | 网页技术栈、Shader、具体版式库 | 视觉世界分类；一致性检查；负向约束；交付闸门 |
| [addyosmani/agent-skills](https://github.com/addyosmani/agent-skills) | 统一骨架：Overview / When to Use / Process / Rationalizations / Red Flags / Verification；流程而非散文；有 evals | 26 个编码生命周期技能和具体工程命令 | 反借口表、红旗、验证证据；静态契约测试 |
| [f/prompts.chat](https://github.com/f/prompts.chat) | 大规模提示词库的分类、角色写法、示例与可发现性；提示词内容 CC0 | “Act as…”万能角色扮演、未经核验的提示词 | 示例要教判断，不教口吻；角色服务于任务，不替代契约 |
| [dair-ai/Prompt-Engineering-Guide](https://github.com/dair-ai/Prompt-Engineering-Guide) | 少样本、思维链、自洽、提示链、RAG、ReAct、评测、对抗性与事实性 | 学术技术名词堆砌；不结合任务的“技巧” | 证据优先、示例对照、回归测试、对抗性案例 |

## 共同模式

### 1. 一个技能只做一件有边界的事

Anthropic Skills 把技能做成自包含目录；Matt Pocock 强调小而可组合；addyosmani 用生命周期把 26 个技能拆开。共同点是：**不要用一个提示词同时做策划、写作、审稿、发布**。

Heron 的对应做法：每个 `resources/prompt` 文件只负责一个阶段，角色段先写“不做什么”，再写“做什么”。

### 2. 流程比散文更能约束模型

addyosmani 的 `SKILL.md` 骨架把 `Process` 和 `Verification` 放在固定位置；Superpowers 把开发拆成强制工作流；Karpathy 指南把“修 Bug”改写成“先写复现测试，再让它通过”。

Heron 的对应做法：复杂提示词写清步骤、判定顺序和交付前自检；不要只列“要好、要准确、要有节奏”。

### 3. 示例要展示判断，不是展示口吻

Anthropic Skills 的模板包含 `## Examples`；dair-ai 的指南专章讲 few-shot；prompts.chat 的库靠大量示例提升可发现性。但示例如果只给“漂亮答案”，模型会把它当模板照抄。

Heron 的对应做法：正例和反例成对出现，标注“只示范判断，不照抄”；示例里的数字、ID、分组名明确标成结构示意或占位符。

### 4. 证据和退出条件是质量的一部分

Superpowers 的哲学是 “Evidence over claims”；addyosmani 的每个技能以证据要求收尾；Taste Skill 用浏览器检查器和 finish gate 拦截“看起来差不多”。

Heron 的对应做法：审稿类提示词要求 `locator`/`quote`，策展类要求每个 `note` 指向材料，核验类要求先核数字再核口径，缺证据写 `unknown`/`hold`，不猜。

### 5. 先拦截常见借口，再谈能力

addyosmani 的反借口表（Rationalizations）把“我稍后补测试”“看起来没问题”等借口逐条驳回；Emil 把“Agent 没品味”拆成具体错误；Karpathy 指南要求先暴露假设和困惑。

Heron 的对应做法：在创作、审稿、核验、策展节点加入“常见借口与驳回”和“红旗”，让模型在交付前先自查一次。

## 逐仓库笔记

### 1. mattpocock/skills

- **定位**：面向真实工程的小型、可组合技能集，强调对齐、共享语言和反馈回路。
- **值得学**：`grill-me` 先拷问需求；`GLOSSARY.md` 用统一术语减少啰嗦；用户触发技能负责编排，模型触发技能负责可复用纪律。
- **原文精读**：[Writing for Agents：执行顺序、条件分支和完成标准](https://github.com/mattpocock/skills/blob/de544d8daf3a6da0c6e55fee8b0c136bef0b1b8e/skills/productivity/writing-for-agents/SKILL.md#L10-L52)、[Diagnosing Bugs：最小复现与逐项排除](https://github.com/mattpocock/skills/blob/de544d8daf3a6da0c6e55fee8b0c136bef0b1b8e/skills/engineering/diagnosing-bugs/SKILL.md#L39-L128)。把易混条款的判定条件放在它们生效的位置：共用脚本第一节就分资讯、知识包和返工，不要求模型读到相反指令后自己猜哪个生效。
- **不要照搬**：它的 Git、TDD、代码审查命令属于编码代理工作流，不是 Heron 的运行时提示词。
- **落到 Heron**：阶段提示词只承担一个职责；先对齐输入再生成；用统一术语替代长串同义解释。

### 2. anthropics/skills

- **定位**：Agent Skills 的公开实现与模板，展示 `SKILL.md` 的标准结构。
- **值得学**：`name` + `description` 说明“做什么、何时用”；技能自包含；正文包含说明、示例和指南；支持按需加载引用资料。
- **不要照搬**：Claude 插件元数据、具体工具名和文档处理脚本。
- **落到 Heron**：`resources/prompt` 是提示词唯一真源；Markdown 标题、分节、示例和自检统一规范；长参考资料放 docs，不塞进每次调用。

### 3. emilkowalski/skills

- **定位**：面向设计师和工程师的 UI/动画技能，核心是“Agent 没有好品味”。
- **值得学**：把模糊的“高级感”拆成具体错误和修法；用严格审稿技能逐条检查；用 `learn-taste` 把纠正沉淀成 `DESIGN.md` 规则。
- **不要照搬**：动画缓动、手势、UI 库和浏览器实现细节。
- **落到 Heron**：`creative/visual` 增加“常见偏差与纠正”；审稿提示词增加红旗；把反复出现的修正写回规范，而不是每次重新解释。

### 4. obra/superpowers

- **定位**：一套完整的软件开发方法论，建立在可组合技能之上。
- **值得学**：先脑暴再写规格；计划拆到可执行的小任务；执行中做 TDD 和审稿；收尾前验证；强调“强制工作流，不是建议”和“证据优先于声称”。
- **不要照搬**：多 Agent 调度、Git worktree、具体编码代理安装方式。
- **落到 Heron**：复杂提示词写清阶段顺序和退出条件；审稿失败要能回到具体阶段；不要用“看起来不错”代替验证。

### 5. multica-ai/andrej-karpathy-skills

- **定位**：把 Karpathy 对 LLM 编码陷阱的观察压缩成四条原则。
- **值得学**：先想再写，显式暴露假设和困惑；简单优先，不做没要求的功能；外科手术式改动，只碰必须碰的；把任务改写成可验证的成功标准。
- **不要照搬**：代码注释、测试和重构的具体规则。
- **落到 Heron**：提示词写“非目标”和“不确定时停手”；不新增字段、不扩写业务规则；自检项必须可验证。

### 6. Leonxlnx/taste-skill

- **定位**：让编码 Agent 做出专业公司站点，而不是通用 AI 页面。
- **值得学**：先识别业务类型再设计；一套设计系统贯穿；使用真实照片、图标和产品 UI；用浏览器检查器输出 PASS/WARN/FAIL；finish gate 最多三轮，修不完不放行。
- **不要照搬**：网页技术栈、Shader、滚动场景和具体版式库。
- **落到 Heron**：视觉提示词先分类再选世界；同一世界连续覆盖；用可观察检查替代“高级感”；效果只在适合的题材使用。

### 7. addyosmani/agent-skills

- **定位**：生产级工程技能包，覆盖定义、计划、构建、验证、审稿、发布。
- **值得学**：统一骨架——Overview、When to Use、Process、Rationalizations、Red Flags、Verification；流程而非散文；反借口表；每个技能都有证据要求；用 evals 做路由和回归。
- **不要照搬**：26 个生命周期技能的具体工程命令和工具配置。
- **落到 Heron**：高风险提示词增加“常见借口与驳回”“红旗”“交付前自检”；用 `PromptGoldenContractTest` 把结构要求变成回归闸门。

### 8. f/prompts.chat

- **定位**：大规模开源提示词库，前身是 Awesome ChatGPT Prompts。
- **值得学**：分类、角色写法、示例和可发现性；提示词内容以 CC0 开放，适合做素材库。
- **不要照搬**：大量 “Act as…” 角色扮演只给口吻，不给判断标准；社区提示词质量参差，不能直接当生产契约。
- **落到 Heron**：角色要服务于任务；示例要教判断；输出字段、证据和失败语义优先于“像不像专家”。

### 9. dair-ai/Prompt-Engineering-Guide

- **定位**：系统性的提示词工程指南，覆盖技术、应用、风险与评测。
- **值得学**：zero-shot/few-shot、思维链、自洽、提示链、RAG、ReAct、评测、对抗性提示、事实性。
- **不要照搬**：为了用技巧而用技巧；把所有技术堆进一个提示词。
- **落到 Heron**：先判断任务需要哪种推理结构；用示例和证据字段代替空泛的“请仔细思考”；用 Golden 案例和对抗性案例做回归。

### 可复核的工程原文

以下链接固定到本次阅读的提交。不是把上游流程套进生产，而是从原文找一个能复现、能验收的改动。

| 仓库与原文 | 学到的判断 | 在本项目如何验证 |
|---|---|---|
| Anthropic：[Skill Creator 的对照迭代](https://github.com/anthropics/skills/blob/c82f95bc9d46711013adb11f692bcd915f559ce0/skills/skill-creator/SKILL.md#L141-L234)、[按证据逐项判定](https://github.com/anthropics/skills/blob/c82f95bc9d46711013adb11f692bcd915f559ce0/skills/skill-creator/agents/grader.md#L27-L77)、[盲评](https://github.com/anthropics/skills/blob/c82f95bc9d46711013adb11f692bcd915f559ce0/skills/skill-creator/agents/comparator.md#L1-L83) | 同输入对照；每条验收都挂证据。字段名齐全不代表内容正确。将内容判断和结构检查拆开。 | 已有测试负责格式、解析和证据引用；[盲评判例](../../prompt-engineering/prompt-evaluation.md#2026-12-11新增盲评判例待跑)另判口径、可读性和动作是否真的说清关系。 |
| Superpowers：[按失败类型选择提示词写法](https://github.com/obra/superpowers/blob/22f0b463e7a5e579904dd6211a520321035526f7/skills/writing-skills/SKILL.md#L248-L305)、[沿数据流定位最早偏差](https://github.com/obra/superpowers/blob/22f0b463e7a5e579904dd6211a520321035526f7/skills/systematic-debugging/SKILL.md#L70-L189) | 输出形状错，给明确模板；分支混淆，写可观察条件；不是所有失败都靠新增禁令。 | 趋势稿被要求硬写五屏时，改脚本端的计划优先级，而不是到成片审核才拦场景数。 |
| Karpathy：[四项工程准则](https://github.com/multica-ai/andrej-karpathy-skills/blob/2c606141936f1eeef17fa3043a72095b4765b9c2/skills/karpathy-guidelines/SKILL.md#L13-L67) | 最小修复要同时定义改动和保持不变的内容；目标应能观察，不用“更好”代替验收。 | 文章单段修订只处理问题句及直接受影响的衔接；相邻段、标题、图位和证据卡不变。 |
| Addy Osmani：[路由正反例](https://github.com/addyosmani/agent-skills/blob/57d90c8b288b6d87787e6451f24af6e095ef4488/evals/cases/debugging-and-error-recovery.json#L1-L39)、[检查根因、最小改动与回归](https://github.com/addyosmani/agent-skills/blob/57d90c8b288b6d87787e6451f24af6e095ef4488/evals/plugin/debugging-fires-on-pasted-diff/graders/diagnosis-and-regression-guard.md#L1-L7) | “分给哪种任务”和“做得怎么样”应分开测：一个修复可以改对，但也可能改太多。 | 让同一组测试区分知识包、资讯和返工，再分别验 `entry_ids`、分镜字段和冻结引用是否保持。 |

### 可复核的创作与提示词原文

| 仓库与原文 | 学到的判断 | 在本项目如何验证 |
|---|---|---|
| Emil Kowalski：[动作编排](https://github.com/emilkowalski/skills/blob/8191efe18fc813cc77854c0b7dc10960d18130fa/skills/choreograph/SKILL.md)、[动作示例](https://github.com/emilkowalski/skills/blob/8191efe18fc813cc77854c0b7dc10960d18130fa/skills/choreograph/RECIPES.md) | 先分主体、辅助和装饰；没有阅读或因果顺序就不排队。借动作层级，不借 UI 的毫秒预算。 | 单镜只留一条知识动作链；标签对准结果出现的时刻，背景不抢；抽首态、位移极值及结果态看字幕避让和读数。 |
| Taste Skill：[从事实到语气](https://github.com/Leonxlnx/taste-skill/blob/952435f63acece7d2fcb4b4d3c1786c1c43603e0/skills/taste-skill/references/copy-voice.md)、[泛化文案的破绽](https://github.com/Leonxlnx/taste-skill/blob/952435f63acece7d2fcb4b4d3c1786c1c43603e0/skills/taste-skill/references/copy-tells.md)、[动效目的](https://github.com/Leonxlnx/taste-skill/blob/952435f63acece7d2fcb4b4d3c1786c1c43603e0/skills/taste-skill/references/motion.md) | 换题照样能用的句子，多半缺具体事实；静态画面也要能读出层级。不能借用上游对商家未知价格等信息的估填例外。 | 新闻口播以已确认变化开场；画面先用主体、尺度和位置表达比较，关掉装饰效果后仍能看懂。 |
| prompts.chat：[角色样本](https://github.com/f/prompts.chat/blob/3160a174349f55b2aa9fbecb3b7c5f02bc832b35/prompts.csv#L16-L23)、[变量解析](https://github.com/f/prompts.chat/blob/3160a174349f55b2aa9fbecb3b7c5f02bc832b35/packages/prompts.chat/src/variables/index.ts)、[提示词质检](https://github.com/f/prompts.chat/blob/3160a174349f55b2aa9fbecb3b7c5f02bc832b35/packages/prompts.chat/src/quality/index.ts) | 受众只有能改变选材时才值得写入提示词；变量应可检查，结构问题要能点名。质检代码检查的是提示词，不是生成结果，英文表面指标不宜套给中文。 | 核对原有占位符与组装契约；不把角色措辞或分节数量当成内容优势。 |
| Prompt Engineering Guide：[中文少样本](https://github.com/dair-ai/Prompt-Engineering-Guide/blob/57673726396dd94acb23bdb1e67f27c78ee85a8e/pages/techniques/fewshot.zh.mdx)、[事实性与答不出来的情况](https://github.com/dair-ai/Prompt-Engineering-Guide/blob/57673726396dd94acb23bdb1e67f27c78ee85a8e/pages/risks/factuality.en.mdx)、[双输出比较示例](https://github.com/dair-ai/Prompt-Engineering-Guide/blob/57673726396dd94acb23bdb1e67f27c78ee85a8e/pages/prompts/evaluation/plato-dialogue.en.mdx) | 正反例校准取舍，不能保证模型推理正确。借两份产物的对比，但把模型名隐藏、补上维度与证据要求。 | 数据、新闻和文章的对照示例只演示口径及证据边界。真实 A/B 先过硬闸再盲评，并交换展示顺序检查偏差。 |

## 维护规则

1. 新增仓库先写“值得学 / 不要照搬 / 落到 Heron”，再决定是否改提示词。
2. 只借结构和方法，不复制大段原文；需要引用时保留出处和许可。
3. 任何提示词改动都要对应到具体失败模式，不做“看起来更专业”的扩写。
4. 改完提示词跑 `PromptGoldenContractTest` 和相关定向测试，再跑全量。
