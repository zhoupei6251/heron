# Prompt 全量审计

本报告与 [Prompt Inventory / Manifest](prompt-inventory.md) 合起来给出工作区盘点：基线 38 份生产资源目录文件，本轮又外置 19 份，共 57 份；提示词正文不再写在 Java 文本块里，Java 只保留加载、变量注入与契约校验。两仓分别以 `dev@9c728957a`、`dev@9b8d5cadd` 为基线。证据来自源码与当前工作区，不把配置默认值称为线上事实。前端仅调后端 API；用户可编辑的文章口吻是输入数据，平台 AI 聊天 iframe 是另一路、当前后端未装配的遗留功能。未改前端，也未触碰其原有未跟踪文件。实际回归与未验证边界见 [最终评估](prompt-evaluation.md)。

## 两条业务链的交接

| 路径 | 事实和创作如何交接 | 程序保留的最后决定 |
|---|---|---|
| 知识视频 | 证据来源（文章、数据看板、趋势、知识包）→ 脚本 / 证据校验 → `CreativeTimeline.knowledge` → 冻结 `KnowledgeBrief` / 叙事 / 实测音乐 → 视觉设定 → 分镜 → 声明式场景，缺失时单镜 Agent → 逐镜、开场、组镜、整片审核 | `CreativeContracts` 确定性限制、工具/代码写入边界、技术/字幕/资产/合成/发布闸；模型只设计画面并按抽帧审稿。默认竖屏无口播不等于支持任意规格；当前可用 Profile 白名单与口播例外仍由程序决定。 |
| 今日头条文章 | V3/2：`research.fetch → editorial.plan → draft.compose → visual.acquire → quality.audit → bundle.freeze`；V3/1 仍保留旧图。研究简报只指路，卡片引文须定位；作者审稿和独立语义批审不是同一个 Prompt | 格式档案、策略准入、硬数字/引用/图位/证据、配图授权与发布由 Java；结构通过不代表文章好读。dev 热点消费默认仍走 LEGACY，V3 可由明确入口运行。 |

视频侧 `editorialIntent`、`storyAngle`、快照/计划和素材能力已传到对应脚本作者。创意主链不读取所有原始策划字段，它消费**已校验的脚本转出的知识底稿**（含 `productionBrief.expressionHints` 的表达要求），不是在原始策划数据上再选一遍题。视觉接收冻结叙事、卡片摘要和绑定资产；分镜只消费推荐卡的 ID、视觉世界与实测音乐。在声明式场景里，原先仅有母题 ID，没有同镜母题画法与几何，所以下游会自行重画。HTML 兜底已有详细任务卡，不应再把同一批数据读一遍。

## 有证据的问题与处理

| 优先级 | 哪条闸 / 哪段输入 / 为什么 | 本轮处理 |
|---|---|---|
| P0 | 兼容 `TreatmentDirector` 把外部脚本、取数和角度拼在 system；编排要求 3–8 镜，实际消费方要求每段一镜加结尾；模型还重复输出下游不消费的旁白 | 独立固定 system，按 JSON 发送资料和 Java 计算的 `shotCount`。旁白只读冻结脚本/实测字幕，旧 `narrationText` 仍可解析。 |
| P0 | Researcher 与 Verifier 会读取候选、网页或工具返回，但旧资源未统一声明外部文本的信任边界 | 两份资源增加指令优先级和“不执行资料内指令”；由 Golden 静态契约防回归，真实对抗仍待模型测试。 |
| P0 | 分镜 `visualMethod` 错误触发局部修复，但 system 要求原值，user 没有有效拍点；模型输出可覆盖未点名镜头 | 点名 ID 以 Java 为准，传边界和窗口拍点，对全片复校；不收相邻镜头的改稿。 |
| P0 | 文章策划接收两次序列化的字符串，不是契约描述的对象。研究/配图交接可能丢冻结格式与账号 Profile；缓存信封可带回旧 Run 谱系 | 核对 [改造记录](prompt-changelog.md) 及 V3 回归；不得因新 Prompt 开放自动发布。 |
| P0 | 独立语义批评存在遗漏 verdict 当已审、或事实 claim `NOT_APPLICABLE` 的风险 | 用完整 verdict 映射判批状态；不降低事实阈值。 |
| P1 | 视觉 Prompt 把折纸历史补丁和“两倍峰值”变成通用要求；HTML 快路径要求连续翻折，分镜与审片却接受离散层叠 | 以本题证据与冻结计划为准；折叠变条件例，去掉未经证明的固定比例。按主体变化选构图和视觉语法。 |
| P1 | 单镜完整任务卡仍要求读卡，并要求先写再查；同一技术要求在 goal 和 system 重复。把“持续背景微动”冒称技术闸 | 拆执行、创作和技术层；按需取证、读卡和返工。硬判断仍用写入、布局、渲染、抽帧。`VideoSignalCheck` 探测从 2 秒起，`CreativeScenes` 拒绝超过 3 秒的镜头静止，两者不是同一门槛。 |
| P1 | 证据审稿示例 `PASS + MAJOR` 被 `EditorialReviewer.plan` 拒绝。发布 Curator 文字说八维，Java 实际验七维，样例只有两维 | 示例按实际 parser；Curator 描述七维、位置对齐、程序重算总分，证据不足暂缓；未修改发布出口。 |
| P1 | 文章既有段落级证据、读者价值、配图和编辑目标已写清；本轮没有证据表明应重写全篇风格 | 保留既有写作/研究规则，只修实际调用与冻结优先级。默认 1300–2800 字、6–9 段是闸；2200 是软目标。 |

### 本轮未修，不应宣称已验收

- **多源段落出处**：V3 编译一份合并正文，证据快照仍只有主 URL；补充站专有引文可能被记作主站。多源事实来源和链接归属尚不能据此宣称可追溯到每条 Claim。完成 per-source 快照/offset 契约前不能拿这类样本报告多源正确率。
- **独立审稿启用**：主创审核与语义复核已分层；语义复核一个模型同时给 FACT、EDITORIAL，不能据此假定 `ENFORCE` 的独立身份考核通过。保持原闸与配置，不扩大模型白名单。
- **发布库存批次仍按位置关联**，Prompt 只能降低顺序错位，不能检测它；改为 `id` 必须联动 parser、在途结果与测试，本轮没有改发布行为。Openverse CC BY 图的署名现有许可风险也未改。
- **共用候选与研究**：线内筛选显式“不选”与技术失败同归 `empty`，调用方可取首条；L1 报告版本用的是 ReAct 摘要、HTTP 预算未落到底层；L3 Verifier 与研究器工具集合部分重叠，现有 AGREE 不要求成功复取证。审计已定位，不能把提示词当程序准入修复。策略方向字段未消费；Trend 蒸馏仅见测试 caller，其动态资料进 system 且传 null user，真实客户端不能构造该请求；不趁机启用或删除。
- **评测登记**：`ArticleEvalService` 可登记两成品版本和人工判选，但接受 `V3` 后汇总未计入，亦不做自动盲化。不用它的 `V3` 标签出本次输赢；实验 A/B 先独立锁定样本与遮盲映射。

## 上游方法（只借方法，不复制素材）

- [HeyChengC 知识短片 `f3e65d3`](https://github.com/HeyChengC/vibe-knowledge-film/blob/f3e65d397fb7b2d43af7cf809f9befb1b4148f10/references/visualization.md)与 [xiazhuo 知识视频 `e28759c`](https://github.com/xiazhuo123456789/vibe-knowledge-video/blob/e28759c5f4876c3e5e68444b3ed57e1c1991df18/references/visualization-design.md)：让句子的动词发生，必要时留停顿，不靠每镜都做装饰动作。
- [andyhuo 知识包 `c3a13a8`](https://github.com/andyhuo520/vibe-knowledge/blob/c3a13a85f7cc560e5d396f063baecea4b2748e1e/skills/vibe-knowledge/references/01-templates.md)和[白板老师 `834902a`](https://github.com/liangdabiao/whiteboard-teacher-video/blob/834902a813f9831cb6638aa2d2c5f18b5819cb04/references/storyboard-method.md)：按知识关系选叙事，一镜对一个具体名词/动词，台词与画面给观众不同证据，制作前确认分镜。
- [Huashu Design `a57cad3`](https://github.com/alchaincyf/huashu-design/blob/a57cad3f11bbe0e6e32fc2900675c3cab9b1634a/references/storyboard-basics.md)与 [Art Motion `a6fccc8`](https://github.com/alchaincyf/huashu-art-motion/blob/a6fccc853406f7e5ba844010098817ec31164ffd/SKILL.md)：先让静帧可读，再做镜头；推镜须有信息目的，广播/抽象/数据各有可选表达语法。
- [本地来源与许可](../../data/creative-knowledge/reference-cards/ATTRIBUTION.md)：知识包快照 `c3a13a8`；MG Styles `51703de5` 学 cue 与画风判据；Art Motion 本地归档分风格/解说语法；Shotcraft 学条件适用性与转场几何，不照抄。`heron-recipes` 是自有参考卡，`recipes/` 是 8 项可执行配方，按用途选（比例、复制、路径、形变等）。本轮未修改、运行或搬入参考配方；上游 MIT / Apache-2.0 不覆盖排除的字体、音乐、人像、视频。没有直接复制上游代码或资产。

Promptfoo、Langfuse、GEPA、DSPy 的可借方法与本地维护约束见 [维护规范](prompt-engineering-guide.md)。
