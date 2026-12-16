# 开源项目借鉴报告：图文与 Vibe 视频

> 状态：研究登记（2026-12-16），不授权改代码、加依赖或启用任何上游流程。
> 依据：GitHub REST API（`/repos`、`/contents`、README raw）+ npm registry + 两个公开 API 实测 + 本仓库已有文档与代码核对。
> 范围：需求原文第 5 节点名的 8 个项目（Wikimedia Commons 是服务，不是 Git 仓库，单独核实）。

## 1. 方法与核实时间

- 核实时间：2026-12-16 06:18–06:40 UTC（本机 14:18 起）。
- 仓库元数据全部来自 `https://api.github.com/repos/<owner>/<repo>`，经 `gh` 已登录账号拉取（匿名限额未消耗）。
- 架构与流程描述只依据各仓库默认分支 README（raw）和目录清单；未克隆、未读源码、未跑上游脚本。
- 许可证只取 API 返回的 SPDX 标识，未逐条核对 LICENSE 正文与第三方资产例外。
- 本仓库现状用 `rg` 与已有文档核对，未改任何文件之外的内容。

## 2. 核实总表

| 项目 | 存在 | 默认分支 | 许可 | 主语言 | 最近推送 | 星 | 与 Heron 的关系 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| JimLiu/baoyu-skills | 是 | main | MIT | TypeScript | 2026-11-20 | 28,451 | 未接入；图文配图维度可借 |
| WordPress/openverse | 是 | main | MIT | Python | 2026-12-15 | 1,199 | **已接入**，只作图源客户端 |
| Wikimedia Commons | 服务，非仓库 | — | 内容各文件自带 CC/公有领域 | — | API 当天在线 | — | **已接入**，直连 MediaWiki API |
| antvis/Infographic | 是 | main | MIT | TypeScript | 2026-12-02 | 7,256 | 未接入；P6 候选渲染器 |
| alchaincyf/huashu-design | 是 | master | MIT | HTML | 2026-12-10 | 32,363 | 未接入；12-09 已登记为按需工具 |
| alchaincyf/huashu-art-motion | 是 | main | MIT | JavaScript | 2026-12-11 | 8,771 | **卡层已收录**，引擎未引 |
| andyhuo520/vibe-knowledge | 是 | main | MIT | JavaScript | 2026-10-28 | 1,197 | **卡层已收录**（钉在 c3a13a8） |
| HKUDS/ViMax | 是 | main | MIT | Python | 2026-12-16 | 13,455 | 未接入；只借方法 |
| heygen-com/hyperframes | 是 | main | Apache-2.0 | TypeScript | 2026-12-16 | 107,239 | **已是渲染器**（npm 0.10.4） |

星数与推送时间是核实当时的快照，会变。

## 3. 逐项

### 3.1 JimLiu/baoyu-skills

Agent skill 合集，22 个 `skills/baoyu-*` 目录，README 自述分内容、生图、工具三类。`baoyu-article-illustrator`（SKILL.md v1.117.4，已读）先分析文章结构，按 Type × Style × Palette 决定每张图的位置和用途，提示词落盘后再批量出图，默认生成前确认。`baoyu-cover-image` 是 Type × Palette × Rendering × Text × Mood 五维封面；`baoyu-infographic` 是 21 种信息布局 × 22 种视觉风格；另有小红书图卡、SVG 图、公众号/微博/X 发布、Markdown 转换。`baoyu-image-gen` 是多厂商生图后端（OpenAI、Azure、OpenRouter、DashScope、即梦、Seedream、Replicate 等）。

- 可借鉴：配图「先定用途再出图」的流程、提示词落盘作复现记录、失败只重试失败项、封面与正文图分开决策。
- 适合直接集成：无。它是 agent 运行时里的 skill，依赖所在 agent 的生图工具。
- 只适合参考：维度表和布局清单，转成 Heron 自己的风格卡字段。
- 冲突：要求栅格图、禁止用代码渲染替代，和 Heron「模型不写字、标注由系统叠加」相反；发布类 skill 绕过 Heron 的发布闸。

### 3.2 Openverse（WordPress/openverse）

开放许可媒体搜索引擎，README 写明是 monorepo：Airflow catalog、ingestion server、Django REST API、Nuxt 前端。消费入口是 `https://api.openverse.org/v1/`。核实当天实测 `GET /v1/images/?q=cat&license=cc0&page_size=1` 返回 200，结果带 license、license_url、creator、attribution、source、foreign_landing_url；匿名限额响应头为 100 次/分钟、1000 次/天。

- Heron 现状：`OpenverseSource` 免 Key，只收其中 Wikimedia Commons 来源，许可限 CC0 / CC BY / CC BY-SA（2.0–4.0），选用时回原页复核。
- 适合直接集成：已经集成，维持客户端即可。
- 只适合参考：catalog 与 ingestion 那套自建索引，Heron 不需要。
- 冲突：无。注意它只索引 Commons 子集，知识类不能只靠它。

### 3.3 Wikimedia Commons

不是 Git 仓库。核实当天 `commons.wikimedia.org/w/api.php?action=query&meta=siteinfo` 返回 200，站点名 Wikimedia Commons，引擎 MediaWiki 1.48.0-wmf.8。其运行软件的镜像 `wikimedia/mediawiki` 存在（master，PHP，5,261 星，当天有推送），许可证字段返回 NOASSERTION，且与 Heron 无关，不采用。

- Heron 现状：`CommonsSource` 直连 MediaWiki API，知识类优先于 Openverse；视频线另有 `WikimediaTopAdapter` 取热门数据。
- 适合直接集成：已集成。
- 冲突：无。每个文件许可不同，必须继续回原页核对，不能按站点统一放行。

### 3.4 AntV Infographic（antvis/Infographic）

声明式信息图引擎，npm 包 `@antv/infographic`，核实当时版本 0.2.20（与 npm registry 一致）。README 给出的用法是一段缩进文本语法交给 `new Infographic(...).render()`，默认出 SVG，语法容错所以能边流式输出边渲染；自述约 200 个模板，内置编辑器，并提供 5 个 agent skill（creator、syntax、structure、item、template-updater）。仓库含 `src/`、`skills/`、`site/`、`__tests__/`。

- 可借鉴：把「数据 → 声明式语法 → SVG」作为信息图的产物形态；语法短、适合 LLM 填；数字不进模型自由发挥。
- 适合直接集成：仅限信息图渲染器这一层，且要等 P6 进入条件成立。渲染发生在 Node 侧（`data/tools` 一类），Java 只传 claim 数据。
- 只适合参考：skill 与模板库整体、在线编辑器。
- 冲突：Heron 规定图上每个数字必须追溯到 claim id，而该语法本身不带证据引用，需要自己加校验层；按两线架构，`article` 不能直接依赖 `video`，渲染能力要放共用域。

### 3.5 alchaincyf/huashu-design

HTML 原生设计 skill，`npx skills add` 安装。README（中文，3.4/3.5 更新）描述的机制：品牌资产五步协议（先抓官方色值，不许凭记忆猜色）、六个候选里挑三个方向、92 种带样张的风格库、外观账本避免项目长得一样、`design_lint.py` 只量事实（图裂、字小、对比度、控制台报错）不打分。交付物是网页、App 原型、PPTX、小红书 3:4 图文、信息图、小程序稿。

- 可借鉴：只量事实的设计体检、外观账本（防千篇一律）、候选先看再选。
- 适合直接集成：无。
- 只适合参考：小红书 3:4 卡片范式，等真有该渠道需求时在隔离目录试用。
- 冲突：产物是自包含 HTML，与 heron-ui 的 Vue + Element Plus 后台不是一条线；12-09 登记结论不变。

### 3.6 alchaincyf/huashu-art-motion

艺术动画 skill：README 写 36 张风格配方卡、9 种解说语法、35 个场景代码、17 个绘制库、12 份方法文档，目录有 `SKILL.md`、`references/`、`scripts/`、`schemas/`、`tests/`。流程是先拆片或先定一帧，再按语法（Kurzgesagt、Vox、白板、3b1b、动态字、发布会、财经图表等）渲染成帧精确片段；`qa.py` 量稳定性与运动，交付前有反幻灯片闸。

- Heron 现状：57 份风格卡与 9 份语法已收录在 `data/creative-knowledge/reference-cards/huashu-art-motion/`，MIT，只作母本。
- 可借鉴：按镜头意图选 1–2 张卡；成片运动诊断只看增量。
- 适合直接集成：无，不引第二套动画引擎。
- 冲突：自带引擎与 Heron 的 HyperFrames 渲染栈重复。

### 3.7 andyhuo520/vibe-knowledge

Claude Code skill：一个知识点到一条有旁白、每句有出处的知识短片。README 写的流程是选题、查证（`facts.md`，分歧两说并列）、按六种母版写稿、对抗审查、配音、`film.js` + `know.js` 逐帧成片、1080p60、质检（接触表、OCR 回读、响度、冻结、BGM）、发布包，三个人工确认点。44 套风格、基础档全代码、增强档才用付费生图平台 Renoise。最近推送停在 2026-10-28，之后无更新。

- Heron 现状：2026-12-02 精读并收录，钉在 `c3a13a8`，放在 `reference-cards/vibe-knowledge/`，学习笔记在 `docs/plans/2026-12-02-vibe-knowledge-study.md`。
- 可借鉴：facts/sources 引用层、六母版、OCR 回读对照事实、冻结分级、节拍表。这些已经消化进设计，不需要再读一轮。
- 适合直接集成：无。
- 冲突：16:9、强制单条 BGM、MiMo 音色、Renoise 付费档，与 Heron 的竖屏、自有配音和代码渲染不符；示例视频、默认 BGM、默认音色按上游 NOTICE 排除，未收录。

### 3.8 HKUDS/ViMax

Python agent 视频系统，README 写三种入口 Idea2Video、Script2Video、Novel2Video，先分镜再带角色参考和关键帧跨镜头，独立镜头并行渲染。仓库含 `agents/`（编剧、分镜、角色、选图等 14 个）、`pipelines/`、`prompts/`、`agent_runtime/`、`ui/`、`web/`，要求 Python 3.12，`uv tool install vimax`。核实当天推送过。integrations 文档（已读）提供 MCP 与 CLI：规划和付费渲染分开确认，prompt skill 只改提示词、不授权渲染。

- 可借鉴：镜头依赖图（谁依赖谁，才能并行）、跨镜头一致性当作可查询状态、关键帧多候选再选、规划与渲染分开授权。
- 适合直接集成：无。
- 只适合参考：上述四点，落到 Heron 现有的镜头状态与 DAG，不落它的运行时。
- 冲突：整套 Python agent 循环、自带 Web UI 和会话，和「Java 管编排、状态机、持久化」直接相反；角色长片、小说改编、视频模型后端不是 Vibe 知识视频的产品。

### 3.9 heygen-com/hyperframes

HTML 到 MP4 的渲染框架。README 写明：composition 是带 `data-start`、`data-duration`、`data-track-index` 的 HTML，动画用 GSAP、CSS、Lottie、Three.js 等可 seek 的适配器，无头 Chrome 逐帧截取后 FFmpeg 编码，同输入同输出。包划分 cli、core、engine、producer、studio、player。要求 Node ≥ 22，Apache-2.0。npm registry 核实最新版 0.10.46（2026-12-15 发布）。

- Heron 现状：`data/tools/package.json` 固定 `hyperframes@^0.10.4`，`application-dev.yml` 指向本地 CLI，渲染、lint、snapshot 都走它；官方 registry 的 16 个 block + 15 个 component 已收录。
- 适合直接集成：已经是渲染器，保持不动。
- 可借鉴：catalog 里的图表和字幕块，按需重皮成竖屏组件；`frame.md` 的「设计令牌翻译成镜头令牌」思路。
- 冲突：不要升级到跟 Studio、云渲染、HeyGen 账号绑定的用法；渲染必须继续本地、确定性、可离线复现。0.10.4 到 0.10.46 之间有 40 多个小版本，是否升级另案，本次不建议。

## 4. 建议

### 图文线，按这个顺序

1. 继续用已接入的 Commons 直连 + Openverse 补充，不再加图源。
2. 从 baoyu-article-illustrator 借「先定每张图的用途，提示词落盘，失败只重试失败项」，写进现有插画规划，不装 skill、不引它的多厂商后端。Heron 已有自己的模型注册表和风格卡。
3. 信息图继续等 P6：只有 P0 评审证明数据类、知识类低分确实集中在「看不懂、没有图」才做。届时渲染器在 AntV Infographic 和视频线现有图表组件之间二选一，评估标准是「每个数字能追溯到 claim id」，不是星数。

### Vibe 视频线

1. HyperFrames 继续作唯一渲染器；huashu-art-motion 的卡和 vibe-knowledge 的母版已经收录，下一步是用，不是再研究。
2. 若要补能力，优先把 ViMax 的「镜头依赖图」和「跨镜头母题状态」做成现有 DAG 上的数据，不引入新服务。
3. huashu-design 不进视频线。

### 明确不引进

- 不把 ViMax、Openverse 的 Python 运行时嵌进 Java 后端。Java 继续负责任务编排、持久化、调度、状态机；LLM 只做内容判断和表达。
- 不装 baoyu、huashu-design、huashu-art-motion、vibe-knowledge 的 skill 到生产流程。skill 是给人机对话用的，Heron 是无人值守流水线。
- 不引 Renoise 或任何按次计费的生图平台作默认档。
- 不升级 HyperFrames、不加 AntV 依赖，除非单独立项并说明收益。
- 不因星数取舍：hyperframes 十万星是因为它同时是面向大众的编辑器产品，Heron 只用它的渲染核。

## 5. 未核实项

- 各仓库 LICENSE 正文、NOTICE 与演示素材例外，本次只信 API 的 SPDX 字段。
- baoyu 除 article-illustrator 外的 SKILL.md 正文、AntV 语法规范正文、huashu 两个仓库的脚本实现，都未读。
- HyperFrames 0.10.4 与 0.10.46 的差异未比对 changelog。
- vibe-knowledge 自 2026-10-28 后是否有未推送的默认分支以外的更新，未查。
- Openverse 与 Commons 的服务条款、归属格式要求，沿用 Heron 现有实现，本次未重新审。
- Wikimedia Commons 单文件的许可分布没有抽样。
