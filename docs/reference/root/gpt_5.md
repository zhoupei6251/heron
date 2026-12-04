我的建议比较明确：**Heron 不应该在「AgentScope Agent」和「Prompt 直接调用模型」之间二选一。V1 应该以 Java 流程编排 + Prompt/LLM 调用为主，AgentScope 作为特定环节的可选执行引擎。**

而且，我不建议你现在把 Heron 整体改造成 AgentScope 多 Agent 系统。

这不是说 AgentScope 不够好。恰恰相反，它已经有不少很强的工程能力。问题在于：**Heron 最重要的竞争力是能不能自主发现值得讲的内容，并且做出真正好看的 Vibe 知识大赏视频，而不是能不能运行一群 Agent。**

## **一、两种方案本质上有什么区别？**

**方案 A：Java + Prompt 直接调用模型**

建议作为主架构

Java 项目编排器

总编辑 Prompt

内容研究 Prompt

叙事设计 Prompt

视觉设计 Prompt

Java 校验、执行、状态持久化

视频渲染引擎

模型负责判断、创意和生成结构化结果；Java 负责流程、状态、约束和执行。

**方案 B：AgentScope Agent**

适合局部自主探索

AgentScope Agent

模型推理 → 选择工具 → 执行工具

观察结果 → 再次推理 → 再次调用工具

满足完成条件后返回结果，或交给其他 Agent。

Agent 可以自主决定下一步做什么，适合步骤不固定、需要多轮探索的任务。

核心区别：

- Prompt 调用：你决定流程，模型决定每一步的内容。
- Agent：你给出目标和工具，模型还可以决定下一步调用什么工具、是否继续探索。

AgentScope Java 2.0 的 ReActAgent 就是这种推理与行动循环；HarnessAgent 则进一步提供工作区、记忆、子 Agent、技能、沙箱等能力。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+2



## **二、结合 Heron，哪些环节应该用 Agent，哪些应该直接调用模型？**

我按照你现在的目标来拆：真实数据 → 发现值得讲的变化 → 提炼观点 → 构建叙事 → 视觉设计 → 动画视频。

| Heron 环节    | 推荐方式                 | 原因                |
| ----------- | -------------------- | ----------------- |
| 总编辑：决定今天做什么 | Prompt 调用            | 输入候选池，输出选题决策      |
| 选择数据集 / 新闻  | Prompt 调用            | 有明确候选范围和选择条件      |
| 深度内容研究      | AgentScope Agent（可选） | 可能需要多轮搜索、查证、补充数据  |
| 提炼观点和叙事     | Prompt 调用            | 需要高质量创作，不需要自主工具循环 |
| 视觉总监        | Prompt 调用            | 决定视觉风格、镜头语言、构图策略  |
| 分镜和镜头设计     | Prompt 调用            | 输出结构化的镜头设计        |
| 图片素材探索      | AgentScope Agent（可选） | 可能需要多轮查找、筛选、替换素材  |
| 独立内容审核      | Prompt 调用            | 明确的审核标准和评分结构      |
| 视频渲染        | Java 执行              | 确定性工程任务           |
| 上传和自动发布     | Java 执行              | 需要可靠的状态和权限控制      |

这里有一个很重要的区别：

**模型决定创作什么，Agent 可以探索如何获得创作所需的信息，Java 决定如何可靠地执行。**

例如：

今天的模型发现一个值得讲的社会经济现象。

总编辑直接调用模型，决定：

- 选择 DataBoard 还是 NewsExplainer。
- 为什么值得讲。
- 有什么不同寻常的观点。
- 应该讲成什么故事。

接下来进入研究阶段。

研究 Agent 可以自主：

1. 搜索相关资料。
2. 查找原始数据。
3. 检查数据来源。
4. 发现证据不足。
5. 再次搜索和交叉验证。
6. 整理研究结果。

然后退出 Agent，将研究成果交给叙事模型。

这样既有自主探索能力，又不会让整个视频生产流程失去控制。

## **三、我为什么不建议整个 Heron 使用 AgentScope？**

我认为有四个问题值得特别注意。

**1. Agent 不等于更聪明的模型**

同一个模型，使用 Prompt 调用和 AgentScope 调用，并不会因为换了框架就自动提高创意能力。

AgentScope 增强的是工具使用、推理循环、上下文管理、任务执行等工程能力。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



**2. 可能增加视频生产时间和 Token 消耗**

假设：

- Prompt 方式：一次生成一个结构化结果。
- Agent 方式：模型思考 → 调用工具 → 观察结果 → 再思考 → 再调用工具。

Agent 多轮执行可能意味着更多模型调用、更多上下文和更长等待时间。

对于 Heron 这种需要持续批量生产视频的系统，不应该让每个环节都进行自主推理。

**3. 不利于生产流程的稳定性**

你现在非常重视：

- 每条视频都是一个 Project。
- 每次模型调用都是一个 Task。
- 每个步骤都能在前端查看。
- 失败可以重试。
- 能够从中间步骤恢复。
- 有完整的输入快照和执行记录。

这些应该由 Heron 自己的数据库和 Java 任务编排层掌控，而不是将 Project 生命周期交给 Agent 内部状态。

**4. 容易产生过度设计**

如果总编辑、编剧、视觉总监、审核员、素材搜索员全都变成独立 Agent，会产生大量 Agent 间上下文传递、任务协调和异常处理。

角色数量多，不代表视频质量高。

## **四、如果使用 AgentScope，我建议怎么引入？**

截至 2026 年 12 月 3 日，AgentScope Java 已经有稳定的 2.0.5 版本。2.0 提供了 ReActAgent 和 HarnessAgent 两层架构。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



两者不要混淆：

**ReActAgent**

Heron 优先考虑

专注于模型推理、工具调用和多轮执行。适合放进现有 Java Spring Boot 项目中，给特定研究任务使用。

**HarnessAgent**

暂时不引入

在 Agent 基础上增加工作区、记忆、子 Agent、技能、沙箱等能力。更适合需要长期运行、复杂工具环境的自主 Agent。

官方文档也明确区分了两者：不需要工作区、持久化和子 Agent 时，使用 agentscope-core 即可。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



我建议最终采用下面的架构：

## **Heron AI Production Architecture**

**Heron Project Orchestrator**

Java · 项目生命周期 · Task · 状态 · 重试 · 恢复

**LLM Gateway**

统一模型接口 · 模型路由 · Prompt 管理 · JSON Schema · Token 预算

**Prompt Executor**

总编辑、编剧、视觉总监、审核员

**Agent Executor**

深度研究、素材探索、参考片分析

**Heron Domain Tools**

数据查询 · 新闻检索 · 图片搜索 · 视频分析 · 素材管理

**Quality Gate + Java Execution**

内容验证 · 视觉约束 · 任务执行 · 资产持久化

**Video Renderer → Publish**

还有一个架构约束我特别建议你坚持：

AgentScope 只能获得当前阶段授权的工具。

例如，研究 Agent 可以搜索数据、获取文章、下载参考素材，但不能直接操作视频项目状态、认领候选内容、执行渲染或发布视频。它只返回研究结果和执行建议，由 Java 验证后决定是否采纳。

这样你未来可以替换 AgentScope，甚至换其他 Agent 框架，而不需要改动 Heron 的业务系统。

## **五、我认为 Heron 真正需要的是「动态创作决策」，而不是「多 Agent」**

这里是我最想强调的地方。

你之前一直在纠结固定模板、固定产线的问题。我认为这才是 Heron 应该重点投入的方向。

例如，同样是一个关于 AI 发展的选题：

- 模型可能认为适合做数据可视化。
- 也可能认为适合做知识科普。
- 可能需要人物动画。
- 可能需要 3D 场景。
- 可能需要地图、时间轴、排行榜。
- 也可能需要口播与动态图形结合。

这些决策应该由模型根据选题和叙事做出，而不是因为你预先配置了一个视频模板就只能套模板。

因此，我更希望 Heron 形成这样的设计：

**模型决定创作策略 → Java 提供可用的视觉能力 → 模型组合组件和镜头 → Java 执行渲染。**

这与是否使用 AgentScope 是两件事情。

AgentScope 不会直接让视频变得更漂亮。真正决定成片质量的是视觉组件库、动画能力、镜头编排、字体排版、音效、节奏以及创意设计。

## **六、最终技术决策**

| 决策项               | 我的建议                |
| ----------------- | ------------------- |
| Heron 主流程         | Java 自主编排           |
| 模型调用              | Prompt + 结构化输出      |
| Agent 框架          | AgentScope Java 2.x |
| Agent 类型          | 先只考虑 ReActAgent     |
| 多 Agent 协作        | 暂时不做                |
| HarnessAgent      | 暂时不做                |
| Skills            | 不作为当前必要依赖           |
| Project / Task 状态 | Heron 数据库自己管理       |
| Agent 工具权限        | 按生产阶段限制             |
| 视频渲染和发布           | Java 确定性执行          |

**我的最终判断：**

不要为了使用 AgentScope 而改造 Heron，也不要把 AgentScope 当成 Heron 的大脑。

Heron 的大脑应该是你设计的创作决策体系，底层通过统一 LLM Gateway 调度不同模型。AgentScope 只是其中一个可以被调用的自主执行组件。

我建议先把 Prompt Executor 和 Agent Executor 设计成两个独立接口。第一阶段只接入 Prompt Executor，把完整的视频生产流程跑稳；然后用一个真实的深度研究任务验证 ReActAgent 的价值。只有它确实比 Java + Prompt + 工具调用循环更好，再扩大使用范围。&#x20;

这条路线不会限制你以后做真正自主的 Vibe 知识大赏内容生产系统。