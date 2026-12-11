# Prompt 最终评估与验证

## 结论

本轮完成的是**生产提示词、实际消息组装、程序契约与离线回归的一致性改造**。可以确认已修复已定位的提示词/代码冲突、外部资料信任边界、镜头工具误导、文章阶段缓存与审稿完整性问题；不能据此宣称真实视频或文章的内容质量已经提升。

没有调用真实模型、渲染新片、运行生产服务或发布内容，因此没有真实模型前后胜率、结构化输出成功率提升值、真实 Token 成本或人工盲评结果。

- 后端基线：`dev@9c728957a`；前端基线：`dev@9b8d5cadd`。
- 全量 Inventory 与未接线文件状态见 [Prompt Inventory](prompt-inventory.md)。
- 逐项修改和原因见 [改造记录](prompt-changelog.md)。
- 提示词评分卡、8 份改写前后对照与 Markdown 格式归一说明见 [Prompt 质量审查](prompt-quality-review.md)。
- 后续维护规则见 [Prompt Engineering 规范](prompt-engineering-guide.md)。

## 已落实的质量改进

| 方向 | 可由代码直接确认的改进 | 仍不能替代的证明 |
|---|---|---|
| Vibe 叙事与视觉 | 固定折纸补丁、固定峰值比例不再污染所有主题；视觉世界保留多语法与自适应选择；声明式场景能收到同镜母题画法；构图和动作按主体关系选择 | 同一题材前后成片的观看完成度、知识理解与视觉原创性 |
| 单镜导演 | System 只引用实际注册工具；按需读任务卡、数据和参考卡；返工保留合格部分；技术硬约束与创作建议分开 | 模型能否稳定一次交付、镜头是否更好看、渲染成功率是否提高 |
| 分镜与审片 | 开场、可读性和视觉事件有明确标准；允许有意义的结果停留，不再把持续微动当作技术质量；局部审片不能越权替代整片判断 | 真实抽帧下的视觉事件识别准确率与返工收敛次数 |
| 头条研究与策划 | 修复双重序列化、格式/画像丢失和 Run 谱系混入；标题、首段、正文和图片继续由证据兑现 | 选题吸引力、信息增量和 AI 腔是否实际减少 |
| 头条审核 | 语义 Claim 必须完整覆盖；缺 verdict 不能冒充通过；编辑评价与事实结论保持分离 | 独立模型评审与人工编辑的一致率 |
| 共用工程边界 | 外部资料显式作为不可信数据；最终 System SHA 进入日志；文章阶段缓存使用内容指纹；模型长输出和截断由客户端处理 | 真实提示词注入抵抗率、线上成本与故障率 |

## Golden Evaluation

固定数据位于 `src/test/resources/prompt-golden/cases.json`，由 `PromptGoldenContractTest` 重放。

- 共 12 个合成案例：Vibe 6 个、文章 6 个；迭代集 4 个、留出集 8 个。
- Vibe 覆盖科学机制、历史档案、抽象选择、数据比较、系统机制、证据缺失；每例有 `expect` 语义评审标准。
- 文章覆盖热点公告、技术口径、多来源冲突、资料不足、无数字证据、相关非因果；含引文越界、数字/日期不符与资料内指令注入。
- 自动测试只判断 Java 能确定的事实 ID、来源编号、连续引文、数字 token、拒绝行为和静态信任/工具边界。`expect` 不会被 Java 当成已通过的语义结论。
- 首轮失败样本均保留并修正测试假设，没有删除失败案例或降低生产阈值。

## 实际执行结果

### 本轮定向回归

```text
mvn -f D:\zhoupei\heron\pom.xml -pl ruoyi-modules/ruoyi-heron -am -Dtest=ModelClientTest,PromptGoldenContractTest,CreativeDirectorTest,TreatmentDirectorTest,CreativeContractsTest,CreativeOpeningTest,CreativeReviewTest,QualityReviewerTest,DirectorPipelineTest,ArticleQualityReviewServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
```

结果：**159 个测试，0 失败，0 错误，0 跳过，BUILD SUCCESS**。上一轮 12 类专项为 237 个测试，保留作历史对照。

### Heron 全量离线测试

```text
mvn -f D:\zhoupei\heron\pom.xml -pl ruoyi-modules/ruoyi-heron -am -Dtest=org.dromara.heron.**.*Test -Dsurefire.failIfNoSpecifiedTests=false test
```

结果：**1746 个测试，0 失败，0 错误，9 个既有跳过，BUILD SUCCESS**。该结果覆盖 Java 编译、测试资源加载和离线单测/集成测试，不代表真实模型、浏览器渲染、数据库、第三方 API 或生产环境验收。

### 质量改写与 Markdown 格式归一后复跑

- 定向：`PromptGoldenContractTest,TrendLearnServiceTest,QualityReviewerTest,ArticleQualityReviewServiceTest,CreativeDirectorTest,CreativeOpeningTest,TreatmentDirectorTest` → **79 个测试，0 失败，0 错误，0 跳过，BUILD SUCCESS**。
- 示例补强后、新增示例闸门前定向：`PromptGoldenContractTest,EditorialReviewContractTest,ArticleQualityReviewServiceTest,CreativeDirectorTest,TreatmentDirectorTest` → **58 个测试，0 失败，0 错误，0 跳过，BUILD SUCCESS**。
- 提示词静态闸门（示例 + 工作流/自检 + 反借口/红旗）：`PromptGoldenContractTest` → **19 个测试，0 失败，0 错误，0 跳过，BUILD SUCCESS**。
- 工作流/自检补强后定向：`PromptGoldenContractTest,CreativeDirectorTest,TreatmentDirectorTest,QualityReviewerTest,EditorialReviewContractTest,EditorialReviewTest` → **66 个测试，0 失败，0 错误，0 跳过，BUILD SUCCESS**。
- 反借口/红旗补强后定向：`PromptGoldenContractTest,TrendTechniqueCardTest,NewsCandidateScreenerTest,EditorialReviewContractTest,QualityReviewerTest,CreativeDirectorTest,TreatmentDirectorTest` → **70 个测试，0 失败，0 错误，0 跳过，BUILD SUCCESS**。
- 全量：`-Dtest=org.dromara.heron.**.*Test` → **1750 个测试，0 失败，0 错误，9 个既有跳过，BUILD SUCCESS**。
- 这一轮改了 8 份提示词内容、统一了 57 份 Markdown 格式；测试仍只证明资源加载、字段/枚举/占位符和既有 parser 契约没有漂移，不证明真实模型产出的语义质量。

### 提示词资源化后的确定性检查

本轮把 19 份原内联提示词迁到 `resources/prompt/` 后，新增检查只覆盖可机械判定的部分：资源存在且非空、分镜模板不再含 `%d`/`%%`、命名占位符仍在、单镜与改写请求模板的占位符仍在。它不能证明提示词语义更好，只能防止“资源漏打包”和“占位符退回格式化字符串”这两类发布事故。


## 重复、上下文与成本

- 上一轮对 9 份修改的 Classpath 资源按 Git 基线与当时文本逐字计数：合计由 18,627 字符降为 14,571 字符，减少 4,056 字符。其中 `shot-director.md` 由 7,620 降为 2,653 字符；该计数不代表当前版本。
- 本轮外置的 19 份提示词合计 18,674 字符（`shot-director` 之外的创作、审稿、改写与蒸馏链）。它们原先以 Java 文本块存在，迁移不改变语义：`storyboard.md` 的 `%%` 还原为 `%`，Java 渲染结果与旧 `String.format` 一致。涉及 9 个类；其中 7 个创作/审稿类加 `StoryRewriter` 的本轮差异净减 208 行（删除 372、增加 164），`ArticleAutoContent` 的差异混合了前几轮改动，未单独归因。减少的是字符串字面量，不是契约校验或日志。
- `TreatmentDirector` 不再要求每镜重复输出下游不消费的 `narrationText`，旧输出仍可解析；旁白和时窗继续以冻结脚本及实测字幕为准。
- 每镜 goal 不再重复整套技术清单，完整任务卡和工具 schema 仍保留；场景计划只接收本镜需要的母题画法。
- 以上是字符规模和无效输出的代理指标，**不是实际 Token 统计**。本轮真实模型调用次数、输入/输出 Token 和费用均为 0；不能据此推算上线后的单项目成本。

## 对最终问题的逐项回答

1. **哪些 Prompt 质量有明显提升？** 从静态契约和职责边界看，镜头导演、Vibe 叙事/视觉/分镜、Treatment、文章策划/修复、证据审稿与语义审稿均有可定位改进；真实内容质量提升尚未验证。
2. **哪些仍有问题？** 多源逐段出处、发布库存按位置关联、研究/编辑的 `empty` 语义、策略方向未消费、Trend 蒸馏未接生产、语义审稿模型独立性、Openverse 署名风险仍在；详见审计报告的未修项。
3. **是否减少重复指令和无效上下文？** 是，有字符计数、goal 组装和 `narrationText` 移除证据；没有声称所有 57 份资源都已无重复。
4. **是否提高结构化输出成功率？** 修复了已知契约冲突与长输出风险，离线 parser/validator 回归通过；没有真实模型前后成功率。
5. **是否改善 Vibe 视觉创意和图文质量？** 释放了按主题选择视觉世界的空间，保留文章事实与读者价值约束；实际创意和阅读质量必须经同输入 A/B、抽帧与盲评确认。
6. **哪些已验证？** 上述 1750 个离线测试覆盖的编译、资源加载、JSON/字段/枚举、证据、缓存、审稿完整性、定向修复行为、Markdown 格式闸门、判断型提示词的正反例保留、复杂提示词的工作流/自检闸门，以及高风险提示词的反借口/红旗闸门。
7. **哪些仍需真实生成？** 视频视觉表现、文章可读性、模型指令遵循、真实解析率、Token 与成本、返工次数、最终任务成功率。

## 下一轮可复现的真实模型评估

1. 在隔离工作区保留 `dev@9c728957a` 为基线，当前工作区为候选；使用同一 Golden 输入、同一模型与参数，固定随机性并保存原始响应。
2. Vibe 使用已准入的视觉/文本模型，文章使用当前准入写作模型；先统计每阶段调用数、输入/输出 Token、耗时、重试和费用，再决定是否扩大样本。
3. 对基线与候选做随机遮盲；视频结合遮字幕联系表和抽帧，文章按段落证据、读者价值、重复度与标题兑现评审。迭代集只用于修 Prompt，留出集只用于最终比较。
4. 保留所有失败案例和原始版本；只有相同样本、相同闸门下的结果才允许比较。Promptfoo 可在后续作为独立评估运行器，Langfuse 仅在已有部署时接入，GEPA 只在有足够失败轨迹和独立验证集时使用。本轮未新增这些运行时依赖。

### 2026-12-11：本轮离线复核

- 相对改写前的工作区，57 份生产提示词的文件集合及占位符出现次数一致，20 份资源的正文变更。保留现有输出协议；知识包 `entry_ids` 与 Treatment 英文键是调用方已有字段，并非新增接口字段。
- Maven `-o` 定向覆盖 Golden、资讯/知识、数据/趋势、文章、分镜、镜头工具、审片及风格蒸馏：**310 项，0 失败，0 错误，1 跳过**。跳过项是 `CreativeContractsTest.acceptsRecipeReadoutWhenNumberCounterAndFactBound`：测试进程未在其相对路径找到配方；指定工作目录复跑仍跳过，不计作通过。
- 没有调用真实模型、生成外发内容或重跑全量回归；下面的盲评判例尚未执行。

### 2026-12-11：新增盲评判例（待跑）

本轮提示词对照以**改写前的工作区**为 A、此轮资源为 B；两组使用同一版本的调用代码、同一组装方式和同一批冻结资料。若取不到改写前的资源快照，就记录新的基线版本，不把 `dev@9c728957a`（包含多轮差异）当作本轮单变量对照。盲评者先按下表判明显失败，再比较信息是否更易理解、动作是否帮助观众看出变化。旧版与新版都保留拒绝、超时和重试记录；无证据的新增结论不拿表达分补偿。

| 对照场景 | 合格行为 | 判为失败的反例 |
|---|---|---|
| 知识包纯文字与资讯分镜，各给一份素材 | 知识包逐屏保留真实 `entry_ids` 和指定署名，不输出分镜字段；资讯只有启用分镜才输出三件套，可取有据的短判断上屏 | 知识包套入资讯配图/分镜；资讯为缩短上屏文字删掉会改变意思的「部分」 |
| 数据看板的计划证据只出现在上屏短句 | 冻结路径全部在该屏 `lead` / `body` 中使用；上屏文案可更短，必要时留空 | 屏幕上出现了数字但旁白漏引计划证据；用相似路径替换冻结路径 |
| 趋势稿拿到非五屏的冻结计划；判定材料缺分段结果 | 屏数和各屏结构仍同计划；范围有锚点，缺分段明确不编 | 强改为固定五屏或生成不存在的分段中位数 |
| 文章单段修订：证据只支持指定负载下的吞吐 | 收窄错句，保留同段其余有据内容和邻段；不改标题、图位和段序 | 修掉强度词却换成另一种无条件的快；换成原文没有的延迟结论 |
| 研究证据缺失；视觉蒸馏只给一张卡 | 缺证写清不能判哪一项；蒸馏说明一张卡支持的手法，不声称有共性 | 研究缺数却填假数字；蒸馏把样片品牌或画面复制成统一风格 |
| 声明式量变或球面关系 | 等比例运动取与证据对得上的倍率；当前二维入口无法忠实表达的镜头走现有 HTML 兜底 | 声明一个解析会删掉的 3D 组件参数；靠同一对象重复折叠假装离散层数翻倍 |
| 跨开场截止的长镜；中间一帧没采到动作 | 分镜给一个窗口内可见的事证；描写从上一镜承接的状态；单帧审稿不据此判动作没发生 | 逼所有动作挤进开场；只凭一个没动作瞬间的截图判整镜静止或触发重拍 |
