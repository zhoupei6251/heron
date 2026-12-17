# 设计文档入口（docs/plans）

> 本文件是 `docs/plans/` 的**唯一入口**。目录内只放**现行**设计文档；
> 已实现、只作历史参考的移到 [`done/`](done/)，被后续设计取代或方向已放弃的移到 [`obsolete/`](obsolete/)。
> 现行文档的状态以文档自身的「状态」行为准，本文件只负责索引，不改写原文。
>
> 目标架构（不是计划）：[两条业务线目标架构与迁移方案](../architecture/2026-12-11-two-line-architecture.md)。

## 1. heron 单线与术语

**主入口**

- [`2026-12-02-vibe-single-line-business-design.md`](2026-12-02-vibe-single-line-business-design.md) —— Vibe 单线业务设计：对外只有一条知识视频产品线，证据来源分四类 `kind`，看板/动画是表达方式。
- [`2026-12-02-vibe-terminology-and-model-alignment.md`](2026-12-02-vibe-terminology-and-model-alignment.md) —— 术语与模型对齐：`kind` / `biz_type` / 栏目 / 表达方式的词义边界。

**补充**

- [`2026-10-29-heron-business-spec.md`](2026-10-29-heron-business-spec.md) —— 业务规格与闸的角色分工（状态机语义、闸的判定纪律、确认三样、失败分类、保留与鉴权）；12-02 系列按单线口径细化，本文仍是业务规则 oracle。
- [`2026-12-02-vibe-six-step-flow-gap-analysis.md`](2026-12-02-vibe-six-step-flow-gap-analysis.md) —— 外部「Vibe 六步流」与现有核心流程的差距分析（已覆盖 / 按需能力 / 真缺口）。

> 合并建议：`2026-11-02` 的两线需求文档与 `2026-11-03` 的实现设计已被单线口径整体取代，已归档到 `done/`，不再需要合并。

## 2. 热点图文线（article）

**主入口**

- [`2026-12-03-hot-article-toutiao-line-design.md`](2026-12-03-hot-article-toutiao-line-design.md) —— 热点图文线的完整设计：取材 → 质量闸 → 冻结稿件包 → 头条出口。
- [`2026-12-14-article-line-reader-value-plan.md`](2026-12-14-article-line-reader-value-plan.md) —— 改造计划：从「合规能发」到「读者愿意读完」（P0 评测基线 → 入口 → 篇幅 → 信息增量 → 质量分校准 → 闭环 → 信息图）；计划，未开工。

**补充**

- [`2026-12-03-hot-article-auto-toutiao-operations.md`](2026-12-03-hot-article-auto-toutiao-operations.md) —— 自动产出与头条出口的运营口径（默认全关、账号与下架前提）。
- [`2026-12-04-article-viral-quality-layer-design.md`](2026-12-04-article-viral-quality-layer-design.md) —— 图文爆款质量层：选题吸引力与成稿质量的分层判据。
- [`2026-12-11-article-format-gate-architecture.md`](2026-12-11-article-format-gate-architecture.md) —— 格式闸架构（排版档位与判定路径）；设计提案，不授权实施。
- [`2026-12-15-article-image-source-provider.md`](2026-12-15-article-image-source-provider.md) —— 文章线图源插件机制与授权闸：Pixabay / Commons / Openverse / Pexels 四个 provider，通用链与知识链按 `image_role` 分流，BY-SA 放开并保留许可署名；已实现。
- [`2026-12-15-ai-illustration-source.md`](2026-12-15-ai-illustration-source.md) —— AI 插画图源：风格卡可插拔、多厂商模型层（首个 Cloudflare Workers AI）、模型不写字由系统叠加标注、机检与预算闸；首版已实现，待真实凭据与 dev 冒烟。
- [`2026-12-09-article-v3-acceptance-roadmap.md`](2026-12-09-article-v3-acceptance-roadmap.md) —— 文章线验收路线与未运行项清单。
- [`2026-12-09-article-v3-local-repair-design.md`](2026-12-09-article-v3-local-repair-design.md) —— 局部返修的方案与验收标准。

> 合并建议：`2026-12-11-article-format-gate-architecture.md` 与 `2026-12-03-hot-article-toutiao-line-design.md` 的「质量闸」章节讲同一组闸，建议在格式闸落地后并进线设计，不另立文档。

## 3. 视频线（video）

### 3.1 契约与闸

**主入口**

- [`2026-11-26-video-director-contracts.md`](2026-11-26-video-director-contracts.md) —— 导演系统 V2 的 schema 与 TTS 前置接缝（配套架构：`../architecture/heron-video-director-adr.md`）。

**补充**

- [`2026-11-10-dataset-contract.md`](2026-11-10-dataset-contract.md) —— `dataset/1` 数据证据契约，数据看板类产物的字段与 `requiredColumns` 对齐依据。
- [`2026-11-19-data-board-story-plan.md`](2026-11-19-data-board-story-plan.md) —— `story/1` 内容策划契约（分镜策划与叙事结构）。
- [`2026-11-23-video-signal-gate-design.md`](2026-11-23-video-signal-gate-design.md) —— 画面信号闸：成片画面的机器判据。
- [`2026-12-02-vibe-three-gates-design.md`](2026-12-02-vibe-three-gates-design.md) —— 成片质量三闸（冻结定位 / 事实对账 / 音画事件同步）。
- [`2026-11-19-content-quality-and-performance-feedback-design.md`](2026-11-19-content-quality-and-performance-feedback-design.md) —— 审稿标准（P2）与表现数据反馈闭环（P3）。
- [`2026-11-24-burst-learning-loop-design.md`](2026-11-24-burst-learning-loop-design.md) —— 爆款学习闭环：表现信号回灌选题。

### 3.2 创意与视觉

**主入口**

- [`2026-12-04-visual-capability-architecture.md`](2026-12-04-visual-capability-architecture.md) —— 视觉能力架构：声明真实化、参考卡契约与三种投影；已取代 `obsolete/2026-12-04-runtime-truth-and-card-contract.md`。
- [`2026-12-02-vibe-creative-engine-six-dimensions-design.md`](2026-12-02-vibe-creative-engine-six-dimensions-design.md) —— 创意引擎六个维度的定稿口径。

**补充**

- [`2026-11-30-creative-world-and-review-design.md`](2026-11-30-creative-world-and-review-design.md) —— 色彩世界、审片判据与弹药库。
- [`2026-12-01-shared-visual-system-design.md`](2026-12-01-shared-visual-system-design.md) —— 共享视觉系统（A–C 已实现）；其「共享绘制库收割规则」部分由 `2026-12-01-shared-drawing-kit-design.md` 取代，保留原文以不撕断旧结论。
- [`2026-12-01-shared-drawing-kit-design.md`](2026-12-01-shared-drawing-kit-design.md) —— 共享绘制库的当前设计。
- [`2026-12-03-vibe-component-library-design.md`](2026-12-03-vibe-component-library-design.md) —— 对象级组件库扩容。
- [`2026-12-03-vibe-observability-and-fallback-design.md`](2026-12-03-vibe-observability-and-fallback-design.md) —— 创作链可观测与回落治理。
- [`2026-12-02-exponential-growth-opening-storyboard.md`](2026-12-02-exponential-growth-opening-storyboard.md) —— 《指数增长》开场返工分镜（单题材样例，不是通用规则）。

### 3.3 体检与演进

- [`2026-12-04-vibe-hit-video-architecture-review.md`](2026-12-04-vibe-hit-video-architecture-review.md) —— 视频线体检与爆款架构升级设计（分析文档，不改代码）。
- [`2026-11-25-openmontage-borrowing-plan.md`](2026-11-25-openmontage-borrowing-plan.md) —— 外部视频管线借鉴的优先级计划。

### 3.4 外部参考学习笔记

同一批参考笔记，无主次之分，供创意与分镜参考：

- [`2026-12-02-mg-styles-15-study.md`](2026-12-02-mg-styles-15-study.md) —— MG 风格 15 例拆解。
- [`2026-12-02-hypit-method-study.md`](2026-12-02-hypit-method-study.md) —— Hypit 方法研究。
- [`2026-12-02-vibe-knowledge-study.md`](2026-12-02-vibe-knowledge-study.md) —— Vibe 知识类视频抄作业笔记。
- [`2026-12-02-vibe-knowledge-film-study.md`](2026-12-02-vibe-knowledge-film-study.md) —— 知识影片形态笔记。
- [`2026-12-02-vibe-storyboard-grammar-notes.md`](2026-12-02-vibe-storyboard-grammar-notes.md) —— 分镜语法笔记。
- [`2026-12-02-vibe-beat-grid-notes.md`](2026-12-02-vibe-beat-grid-notes.md) —— 卡点节拍网格笔记。
- [`2026-12-02-vibe-review-repair-loop.md`](2026-12-02-vibe-review-repair-loop.md) —— 审片—返工闭环的做法参考。

> 合并建议：这 7 份笔记都是「读别人的片子」的产物，格式相近。若后续还要加，建议合并为 `video-reference-notes.md` 按题材分节；现在不动，避免把互相引用的锚点打散。

## 4. 取材（intake）

**主入口**

- [`2026-11-25-content-opportunity-scoring-design.md`](2026-11-25-content-opportunity-scoring-design.md) —— 内容机会评分与选题门禁（Opportunity Scoring）。

**补充**

- [`2026-11-13-data-opportunity-discovery-plan.md`](2026-11-13-data-opportunity-discovery-plan.md) —— 数据机会发现层（信号 → 机会表 → 定时分析）；文首仍写「待确认」，实际已落地，以 `2026-11-25` 文档的「已落地」为准。

## 5. 分发（distribution）

- [`2026-12-11-single-account-publish-architecture.md`](2026-12-11-single-account-publish-architecture.md) —— **主入口**：单账号单平台的发布架构（并发、会话、审批、对账）；代码已实现，迁移与生产加固未执行。
- [`2026-12-11-publish-binding-multi-platform-design.md`](2026-12-11-publish-binding-multi-platform-design.md) —— 多平台绑定的扩展草案（未实现）；与上一份是「先单平台、后多平台」的先后关系，不冲突。

> 合并建议：两份是同一主题的前后两期，落地多平台时应把单账号文档降为「第一期」，或直接合并成一份带阶段表的文档。

## 6. 内核与执行（kernel）

- [`2026-12-03-project-run-task-contracts.md`](2026-12-03-project-run-task-contracts.md) —— **主入口**：Project / Run / Task 的契约基线（Run/Task/DAG/租约/恢复/产物）。
- [`2026-12-03-project-run-task-implementation-plan.md`](2026-12-03-project-run-task-implementation-plan.md) —— 上述契约的 M0–M5 分批落地计划（推进中）。

## 6.1 双线专题

- [`2026-12-17-huashu-visual-methods-borrowing-design.md`](2026-12-17-huashu-visual-methods-borrowing-design.md) —— 花叔视觉方法借鉴（双线分层增量）：图文视觉方向候选/风格库/配图体检，视频审片与返工口径；文档已过审，未开工。
- [`2026-12-17-p3-shared-visual-drawing-design.md`](2026-12-17-p3-shared-visual-drawing-design.md) —— P3 共享程序化绘图与按需生图路由：`domain.visual` + `kernel.visual` + `data/tools/visual` 两线共用，按题材默认与逐图视觉类型路由，统一质量闸、A/B/C 对照实验与生图模型准入；P3a–P3d 已落代码（未提交），对照实验未运行。
- [`2026-12-17-p3-visual-route-comparison.md`](2026-12-17-p3-visual-route-comparison.md) —— P3 A/B/C 视觉路线对照实验评估报告骨架：6 组冻结题、指标与盲评流程、记录模板与结论规则；实验未运行，当前准入门槛 60 为现有 `quality.score` 初值，不是实验结论。

## 7. 资产、OSS 与部署

- [`2026-11-17-wsl2-cloudflare-prod-deploy-design.md`](2026-11-17-wsl2-cloudflare-prod-deploy-design.md) —— 生产环境（WSL2 + Cloudflare 隧道）的部署设计，已实施。
- OSS / MinIO 的迁移与孤儿清理已在 [`done/2026-12-04-sys-oss-minio-migration-and-orphan-cleanup.md`](done/2026-12-04-sys-oss-minio-migration-and-orphan-cleanup.md)，作为现状参考。

## 8. 提示词与评测

- [`2026-12-10-prompt-engineering-implementation.md`](2026-12-10-prompt-engineering-implementation.md) —— **主入口**：Prompt 组装位置、冲突修复与「契约 vs 成稿」分开评测的实施计划。
- 提示词的运行时清单、变更记录、评审与评测方法在 [`../prompt-engineering/`](../prompt-engineering/)（`prompt-inventory.md`、`prompt-changelog.md`、`prompt-quality-review.md`、`prompt-evaluation.md`、`prompt-craft-playbook.md`、`prompt-engineering-guide.md`、`prompt-audit.md`）。

## 9. 架构与迁移

现行架构文档在 `../architecture/`，本目录只放计划类：

- [`../architecture/2026-12-11-two-line-architecture.md`](../architecture/2026-12-11-two-line-architecture.md) —— **主入口**：两条业务线的目标架构与 P0–P5 迁移方案。
- [`../architecture/2026-12-03-package-structure.md`](../architecture/2026-12-03-package-structure.md) —— 按域分包第一轮的依赖规则（命名后缀、方法命名、测试包规则仍有效）。
- [`../architecture/2026-12-16-article-video-delivery-architecture.md`](../architecture/2026-12-16-article-video-delivery-architecture.md) —— 双线生产交付实现说明（六阶段 / 十一阶段、闸、迁移、本轮边界）。
- [`../architecture/github-reference-adoption.md`](../architecture/github-reference-adoption.md) —— GitHub 参考项目源码级核实、采纳与不采纳清单。
- [`../reports/2026-12-16-heron-test-and-acceptance-report.md`](../reports/2026-12-16-heron-test-and-acceptance-report.md) —— 2026-12-16 统一验证、历史真实产物验收与未完成项。
- [`2026-12-16-article-p0-delivery.md`](2026-12-16-article-p0-delivery.md) —— 图文线 P0 单篇交付与策略、局部修复、重试终态收敛的实施记录。
- [`2026-12-16-open-source-borrowing-report.md`](2026-12-16-open-source-borrowing-report.md) —— 开源借鉴初核报告。
- [`2026-12-04-content-engine-v3-implementation-plan.md`](2026-12-04-content-engine-v3-implementation-plan.md) —— 内容生产平台 V3 的 WP0–WP5 实施计划。

---

## 已完成（`done/`，只作历史参考）

| 文档 | 已完成的原因 |
| --- | --- |
| [`2026-11-02-heron-two-line-requirements.md`](done/2026-11-02-heron-two-line-requirements.md) | 两线需求已被单线业务设计整体取代 |
| [`2026-11-03-heron-implementation-design.md`](done/2026-11-03-heron-implementation-design.md) | 实现设计已落地，且口径被后续单线设计改写 |
| [`2026-11-11-data-editorial-engine-design.md`](done/2026-11-11-data-editorial-engine-design.md) | 编辑引擎设计已落地为决策链代码 |
| [`2026-11-11-editorial-engine-implementation.md`](done/2026-11-11-editorial-engine-implementation.md) | 五段决策接入已完成 |
| [`2026-11-11-heron-console-redesign.md`](done/2026-11-11-heron-console-redesign.md) | 控制台重构已交付 |
| [`2026-11-12-editorial-decision-chain-design.md`](done/2026-11-12-editorial-decision-chain-design.md) | 决策链与发布安全链已落地 |
| [`2026-11-12-frozen-context-phase0-baseline.md`](done/2026-11-12-frozen-context-phase0-baseline.md) | 冻结上下文改造的基线报告 |
| [`2026-11-12-frozen-context-phase1-report.md`](done/2026-11-12-frozen-context-phase1-report.md) | 冻结上下文 Phase 1 实施报告 |
| [`2026-11-12-frozen-context-phase1-taskbook.md`](done/2026-11-12-frozen-context-phase1-taskbook.md) | 冻结上下文 Phase 1 任务书 |
| [`2026-11-12-frozen-context-phase2-report.md`](done/2026-11-12-frozen-context-phase2-report.md) | 冻结上下文 Phase 2 实施报告 |
| [`2026-11-12-frozen-context-phase3-5-report.md`](done/2026-11-12-frozen-context-phase3-5-report.md) | 冻结上下文 Phase 3–5 实施报告 |
| [`2026-11-20-heron-knowledge-line-design.md`](done/2026-11-20-heron-knowledge-line-design.md) | 知识线设计已并入单线口径 |
| [`2026-11-23-jev-assembly-design.md`](done/2026-11-23-jev-assembly-design.md) | JEV 装配层已接（`JevConfig`、`HeronJevShadow`、迁移 V54） |
| [`2026-11-23-manual-story-edit-design.md`](done/2026-11-23-manual-story-edit-design.md) | 人工编辑策划已落地（`TopicController.manualDecision`） |
| [`2026-11-23-remaining-work.md`](done/2026-11-23-remaining-work.md) | 当时的欠账清单，已按代码核完 |
| [`2026-11-24-big-tasks-brief.md`](done/2026-11-24-big-tasks-brief.md) | 当时的大任务需求草案，已拆成后续计划 |
| [`2026-11-24-video-line-parallel-tasks.md`](done/2026-11-24-video-line-parallel-tasks.md) | 视频线并行任务书，已完成 |
| [`2026-11-25-c-order-handoff.md`](done/2026-11-25-c-order-handoff.md) | C 单交付说明，已完成 |
| [`2026-11-25-video-line-three-tasks.md`](done/2026-11-25-video-line-three-tasks.md) | 视频线三任务施工单，已完成 |
| [`2026-11-25-prototype-line-removal-design.md`](done/2026-11-25-prototype-line-removal-design.md) | 原型工坊整线已删除（2026-11-25 迁移） |
| [`2026-11-25-template-identity-design.md`](done/2026-11-25-template-identity-design.md) | 模板身份设计已实现 |
| [`2026-11-26-video-director-demolition.md`](done/2026-11-26-video-director-demolition.md) | 模板产线拆除清单已执行完 |
| [`2026-11-26-video-director-slice.md`](done/2026-11-26-video-director-slice.md) | 导演系统第一刀垂直切片已完成 |
| [`2026-11-27-agentscope-structure-design.md`](done/2026-11-27-agentscope-structure-design.md) | AgentScope 结构已落地（`intake/research/agentscope`） |
| [`2026-11-27-heron-module-structure-design.md`](done/2026-11-27-heron-module-structure-design.md) | 模块结构已执行（2026-11-27） |
| [`2026-11-30-douyin-publish-release-plan.md`](done/2026-11-30-douyin-publish-release-plan.md) | 抖音发布上线计划已执行（手动模式首发） |
| [`2026-12-02-topic-duplicate-guard-design.md`](done/2026-12-02-topic-duplicate-guard-design.md) | 选题去重闸已落地（`duplicate_published`） |
| [`2026-12-02-vibe-video-reference-learning-plan.md`](done/2026-12-02-vibe-video-reference-learning-plan.md) | 参考学习计划已执行完，笔记见本目录 §3.4 |
| [`2026-12-03-heron-architecture-stabilization-plan.md`](done/2026-12-03-heron-architecture-stabilization-plan.md) | 已由 `2026-12-03-package-structure.md` 与两线架构接管 |
| [`2026-12-03-hot-article-toutiao-line-plan.md`](done/2026-12-03-hot-article-toutiao-line-plan.md) | 头条线实施计划已执行完 |
| [`2026-12-04-sys-oss-minio-migration-and-orphan-cleanup.md`](done/2026-12-04-sys-oss-minio-migration-and-orphan-cleanup.md) | OSS / MinIO 基础设施改造已实施 |
| [`2026-12-10-article-image-pixabay-fallback-design.md`](done/2026-12-10-article-image-pixabay-fallback-design.md) | 配图回退已实现并通过真实 key 验收 |

## 作废（`obsolete/`，被取代或方向已放弃）

| 文档 | 作废原因 / 被谁取代 |
| --- | --- |
| [`2026-11-17-video-visual-upgrade-design.md`](obsolete/2026-11-17-video-visual-upgrade-design.md) | 模板生成器时代的设计，`data/templates` 已不存在；被导演系统（`../architecture/heron-video-director-adr.md`）取代 |
| [`2026-11-23-compare-two-column-design.md`](obsolete/2026-11-23-compare-two-column-design.md) | 模板时代单个屏幕的画面设计；被视觉能力架构取代 |
| [`2026-11-23-data-visual-mode-3d-design.md`](obsolete/2026-11-23-data-visual-mode-3d-design.md) | 模板时代 2D/3D 视觉模式与三维地球模板；被视觉能力架构取代 |
| [`2026-11-23-storyboard-takeover-design.md`](obsolete/2026-11-23-storyboard-takeover-design.md) | 模板时代冲击屏画面设计；被分镜契约与视觉能力架构取代 |
| [`2026-11-26-template-expansion-batch1-design.md`](obsolete/2026-11-26-template-expansion-batch1-design.md) | 模板扩充设计案，随模板产线拆除而失去前提 |
| [`2026-11-26-visual-recipe-field-design.md`](obsolete/2026-11-26-visual-recipe-field-design.md) | 文档自注【已否决 2026-11-26】；配方卡思路由 `data/creative-knowledge/` 与组件库承接 |
| [`2026-12-01-visual-ceiling-split-design.md`](obsolete/2026-12-01-visual-ceiling-split-design.md) | 视觉上限三件事的设计稿，被 `2026-12-04-visual-capability-architecture.md` 承接 |
| [`2026-12-04-runtime-truth-and-card-contract.md`](obsolete/2026-12-04-runtime-truth-and-card-contract.md) | 自注「已并入」；内容合入 `2026-12-04-visual-capability-architecture.md` |
| [`jev.md`](obsolete/jev.md) | 外部输入的评审任务书；权威副本在 [`../reference/root/jev.md`](../reference/root/jev.md) |
| [`plan.md`](obsolete/plan.md) | 外部输入稿；权威副本在 [`../reference/root/plan.md`](../reference/root/plan.md)（内容一致） |
| [`plan_impl.md`](obsolete/plan_impl.md) | 外部输入稿；权威副本在 [`../reference/root/plan_impl.md`](../reference/root/plan_impl.md)（内容一致） |
| [`reference_github_2.md`](obsolete/reference_github_2.md) | 外部仓库扫描稿；权威副本在 [`../reference/root/reference_github_2.md`](../reference/root/reference_github_2.md)（副本更全） |
| [`reference_github_3.md`](obsolete/reference_github_3.md) | 外部建议稿；权威副本在 [`../reference/root/reference_github_3.md`](../reference/root/reference_github_3.md) |
| [`reference_github_4.md`](obsolete/reference_github_4.md) | 外部架构提案；权威副本在 [`../reference/root/reference_github_4.md`](../reference/root/reference_github_4.md) |
| [`Heron图文线V2完整改造设计.docx`](obsolete/Heron图文线V2完整改造设计.docx) | V2 命名已随 P1 去版本号，内容被两线架构与文章线设计取代 |
