# AI 插画图源：风格卡、多厂商模型层与标注叠加

> 状态：首版已实现（模型注册表、风格卡、生成适配、机检与降级已落地）；待真实凭据与 dev 冒烟（2026-12-16）。
> 上位文档：[改造计划](2026-12-14-article-line-reader-value-plan.md)（G5 / P6）、[图源插件与授权闸](2026-12-15-article-image-source-provider.md)、[视觉能力架构](2026-12-04-visual-capability-architecture.md)。
> 方法参考：[ian-xiaohei-illustrations](https://github.com/helloianneo/ian-xiaohei-illustrations)（MIT）。只借方法：先出配图规划、一图一个认知锚点、按结构类型选隐喻、生成后 QA 清单。不复用其「小黑」IP、示例图与提示词原文。
> 拟落位：`kernel/illustration`（共用域）、`article/image`（文章线分流）、`prompt/illustration/`（模型注册表与风格卡）。

## 1. 要解决什么

现状（已核实）：

- 文章线配图只有检索图（Pixabay / Commons / Openverse / Pexels），按 `image_role`（`scene` / `history` / `science`）分流；`ImageSourceProvider` 的注释已写明预留「AI 生图」。
- 改造计划 G5：配图合法但不承载信息；数据类、知识类最该有的图缺位。
- 视频线画面全部由代码渲染（HyperFrames / HeronKit / 配方），没有生图能力。
- 后端没有任何生图客户端；模型配置只有文本模型。

缺口：抽象判断、流程、结构、对比类段落，检索不到对应图，只能生成。

不做什么：

- 首版不设角色 IP。
- 不让模型写中文：图内标注由系统叠加。
- 不做图生图局部编辑，重生成即可。
- 不做视频线镜头内的插画动画。
- 不做运行时热插拔 / SPI，不自造配置 DSL。

## 2. 定位

| 图的类型 | 承载什么 | 怎么来 |
| --- | --- | --- |
| 检索图（现状） | 真实对象长什么样 | 图库检索 + 许可闸 |
| 示意插画（本文） | 抽象判断、流程、结构、对比 | 模型生成 + 机检闸 |
| 信息图（P6，另议） | 数字与对比，图上每个数字可追溯到 claim id | 模板 / 代码渲染 |

段落用途新增 `image_role = concept`：只有它走生成链，其余走现有检索链。三类图不互相替代。

## 3. 架构与数据流

### 3.1 共用域 `kernel/illustration`

内核已有 Run / 成本 / 产物与资产目录，且不得依赖 `studio`、`intake`、`distribution`、`app`；两条线都经 `api` 用它，符合「两线不互相依赖、复用抽到共用域」。

| 组件 | 职责 |
| --- | --- |
| `ImageModelAdapter` | 厂商适配器：鉴权、请求 / 响应格式、错误归一化 |
| `ModelRegistry` | 扫描模型目录，启动期校验文件、能力声明与厂商可用性 |
| `StyleCard` | 风格卡加载与校验 |
| `IllustrationBrief` | 一次生成任务：锚点、结构类型、隐喻、标注词、风格卡 id、seed |
| `IllustrationGate` | 机检闸 |
| `CanvasComposer` | 16:9 白底画布合成、标注叠加、AI 标识 |
| `IllustrationArchive` | 产物与溯源 |

### 3.2 文章线

`article/image` 新增平行接口 `IllustrationSource`，不改 `ImageSourceProvider`（检索与生成是两种动作）。`ArticleVisuals` 按 `image_role` 分流：`concept` 走生成链，其余走检索链。生成链任何一步失败，该段降级到通用检索链并记日志，不静默。

### 3.3 视频线（第二步）

导演阶段的封面底图、插画镜头引用同一份 `IllustrationBrief`，产物走同一共用域。

### 3.4 数据流

1. 策划阶段冻结 brief（与现在冻结 `image_query` 同一口径，写稿不能改）。
2. 选图阶段组装提示词（风格卡 DNA + brief，要求不写任何文字）→ 模型出 2 张候选。
3. 机检闸 → 画布合成与标注叠加 → 标注回读 → 选用一张。
4. 进发布包，带生成溯源与 AI 标识。

## 4. 模型层

统一的是注册表与横切能力，调用接口按模态分开：

- 文本侧继续用 `kernel/support/OpenAiModelClient`（OpenAI 兼容；所有文本模型走同一网关，只是模型名不同；已有模型准入与用量账本）。
- 图片侧用 `ImageModelAdapter`。
- 不把两者塞进同一个 `generate(prompt)` 接口：请求形状、能力集合、成本口径、提示词组装、输出后处理都不同。

共用的横切能力：配置与凭据、错误归一化、模型准入、成本计量（进同一本用量账本）、调用日志与溯源、熔断。

现在不为文本侧建多厂商适配；等第二个文本厂商出现，再用同一套注册表吸收它。

### 4.1 厂商适配器

一个厂商一个类，只管鉴权、请求 / 响应格式、错误归一化（超时 / 限流 / 内容拒绝 / 余额不足）。首个：`CloudflareWorkersAi`。新增厂商只加一个类，别处不动。

### 4.2 模型注册表

一个模型一个文件：`resources/model/<厂商>@<模型>.json`，例如 `cloudflare-workers-ai@flux-2-klein-4b.json`。没有总索引文件，目录就是注册表：加模型只加一个文件，不会和别人改同一份配置冲突。

| 字段 | 说明 |
| --- | --- |
| `id` | 链里引用的键，必须等于文件名去掉 `.json` |
| `role` | 用途标签：`author` / `reviewer` / `jev`（image 可省略） |
| `baseUrl` | OpenAI 兼容根地址（text 可写，默认 Command Code） |
| `modality` | `image` 或 `text`；图片模型校验适配器与生成能力，文本模型校验 vendor/model 与对话端点 |
| `vendor` | 适配器键 |
| `model` | 厂商内模型名，如 `@cf/black-forest-labs/flux-2-klein-4b` |
| `capabilities` | 文生图 / 参考图、步数上限、输出格式、是否自带 AI 水印 |
| `cost` | 预算闸用的估算单价与单位，不是账单 |
| `enabled` | 是否可用 |

加载与校验都在启动期：用 `PathMatchingResourcePatternResolver` 按 `classpath*:model/*.json` 扫描（打包成 jar 后同样能列全），逐个解析。以下情况启动失败，不静默跳过：

- `id` 与文件名不一致，或 `id` 重复
- `vendor` 没有对应适配器
- 模型声明的能力超出该厂商适配器支持的范围
- 链里引用了未登记的模型（与 `ArticleImageSources.requireChain` 同口径）

厂商缺 Key → 整组不可用。

### 4.3 模型链

风格卡或配置指定有序链（默认 `cloudflare-workers-ai@flux-2-klein-4b`，可配 `...,cloudflare-workers-ai@flux-1-schnell` 作兜底），与图源链同构。按 brief 的能力需求过滤，失败降级到下一个，每一步记日志。

### 4.4 提示词按模型族

风格卡的提示词片段按模型族给一份（FLUX 偏好英文长句，其他厂商可能中文更好），没有就用默认。

### 4.5 健康

按模型统计失败率，连续失败熔断，冷却后半开。

### 4.6 首个厂商：Cloudflare Workers AI

已核实（官方文档，2026-12-15）：

- 接口：`POST https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/run/{model}`，Bearer Token。
- `@cf/black-forest-labs/flux-1-schnell`：输入只有 `prompt`（≤ 2048 字符）与 `steps`（≤ 8，默认 4），输出 base64 图片。**没有宽高参数**。
- `@cf/black-forest-labs/flux-2-klein-9b` / `klein-4b` / `flux-2-dev`：输入为 multipart，文档只给 schema，未给字段示例。
- 计费：$0.011 / 1000 neurons；免费额度 10,000 neurons / 天（Free 与 Paid 都有）。

| 模型 | 计费口径 | 1024×1024 一张估算 | 免费额度下张数 / 天 |
| --- | --- | --- | --- |
| flux-2-klein-4b | $0.000059 / 输入片，$0.000287 / 输出片 | 4 输出片 × 26.05 = **104.2 neurons（最便宜）** | 约 95 |
| flux-1-schnell | $0.0000528 / 512×512 片 + $0.0001056 / 步 | 4 片 × 4.8 + 4 步 × 9.6 = 57.6 neurons（官方估算）；M0 实测 `usage.neurons` = 172.8 | 约 57（按实测） |
| flux-2-klein-9b | $0.015 / 首 MP，$0.002 / 后续 MP | 1363.64 neurons | 约 7 |
| flux-2-dev | $0.00021 / 输入片 / 步，$0.00041 / 输出片 / 步 | 取决于步数，文档未给默认值 | 很少 |

结论：**默认用 `flux-2-klein-4b`（最便宜的免费生图模型，实测效果也比 Schnell 干净完整）**，`flux-1-schnell`（实测 172.8）保留为链上可配的兜底；`flux-2-klein-9b` 仍只作风格校准（`enabled=false`）。配置项 `CF_ACCOUNT_ID` / `CF_AI_TOKEN`，未配置时该厂商整组不可用、不允许进链。

## 5. 风格卡

`prompt/illustration/styles/<id>/`：`card.json`（id、版本、提示词片段按模型族、机检阈值、标注规则）+ `style.md`（风格 DNA）。校准图放 `data/creative-knowledge/illustration-styles/<id>/`，只供人看，不进运行时。

首张卡：白底手绘线稿、少量红橙蓝、无角色。风格卡可插拔，账号 / 选题可换卡。

## 6. 画布合成与标注叠加

1. 模型输出（实测 1024×1024 JPEG）等比缩放贴到 1920×1080 纯白画布。风格是纯白底，拼接无缝。
2. 标注词由系统用统一字体叠加到留白区，位置由留白检测确定（扩 `ImageChecks` 的空白格思路），不压线稿。
3. 图角加「AI生成」显式标识。

标注规则：每张 ≤ 4 个词，每个 ≤ 6 字。

已知限制：系统叠加的标注与画面物件的对应关系是弱的，首版靠 brief 顺序与提示词要求模型在物件旁留白，不做引线。M0 校准若发现对应关系不可用，两个候选退路：标注退为画布一侧的图例栏；或改用贵模型写标注（违背「模型不写字」，需重新确认）。

## 7. 闸、失败与预算

**机检硬闸**（每张候选都过）：

- 格式与尺寸
- 白底率：近白像素占 50%–99.8%
- 线稿占比：非白像素落在 0.2%–50%（M0 实测 Schnell 多为 0.4%–1.5%，Klein 约 3%，原 35%–60% 不可用）
- 彩色占比：红橙蓝只允许很小比例
- 左上角标题区墨迹密度低于阈值

**回读闸**：OCR 回读叠加的标注词。`ocr-readback.mjs` 已有接口但引擎未定，先 WARN 不硬拦，与视频线口径一致。

**主观闸**：审稿模型按风格卡 QA 清单打分（隐喻是否成立、是否太 PPT / 太可爱），复用现有 reviewer 模型，不新增模型。

**预算闸**：每篇生成上限 = `concept` 段数 × 2 张候选；每日额度按注册表的估算单价累计，超限转检索链并告警。

**失败定位**：每张图记录风格卡 id + 版本、提示词、seed、模型、每条闸结果；日志写清哪一段、哪张卡、哪条闸、为什么拒。

## 8. 溯源与 AI 标识

发布包每张生成图带：

- `generated`：`model_id`、`vendor`、`style_card` + 版本、`prompt`、`seed`、`generated_at`
- `rights_status = GENERATED`（实现时核对 `ArticleVisuals.rightsStatus`）
- `ai_generated = true`
- 图角显式标识，参数按国标下限（待核）

发布出口的 AI 声明未接之前，仍按现有「人工确认」规则，不因本图源自动直发。

## 9. 落地顺序与验收

| 阶段 | 内容 | 产出 |
| --- | --- | --- |
| M0 通道打通 | Workers AI 客户端 + 配置，真实出图 | 校准图 + 核实记录；假设不成立就改设计 |
| M1 共用域 | 风格卡、brief、机检闸、画布合成、标注叠加、溯源 | 单测覆盖闸与叠加 |
| M2 文章线 | `concept` 分流、生成链、降级、预算闸、发布包字段与 AI 标识 | 含 concept 段落的稿子端到端跑通 |
| M3 视频线 | 封面底图 / 插画镜头引用同一 brief | 第二步，不阻塞前三步 |

验收标准：

- 配了 Key：含 `concept` 段落的稿子能产出带标注的 16:9 插画并通过发布包契约；每张图能回答哪条闸拒。
- 没配 Key：行为与现状一致（`concept` 段落走检索链），启动日志告警。
- 闸与预算各有单测；关掉生图不影响现有测试。

## 10. 待核实清单

需真实 Key 或外部资料，M0 逐项核：

1. Schnell 输出尺寸是否固定 1024×1024。
2. FLUX.2 klein / dev 的 multipart 字段名。
3. 无字线稿提示词的白底、留白、无文字稳定性。
4. 标注与物件的对应方式（见 §6 已知限制）。
5. 国标 AI 显式标识的尺寸与位置参数。
6. 免费额度下的实际日可用张数（限流文档未列文生图条目）→ M0 已按实测 172.8 neurons/张 折算，约 57 张/天。
7. 手写感字体的选型与许可（`data/fonts` 现只有 `NotoSansSC-Regular.otf`）。

## 12. M0 校准记录（2026-12-15，真实密钥）

已核实：

1. **Schnell**：`POST /accounts/{id}/ai/run/@cf/black-forest-labs/flux-1-schnell`，JSON `{prompt}` 或 `{prompt, steps}`；成功响应 `{success, errors, result:{image: base64 JPEG, usage:{neurons}}}`；输出固定 **1024×1024 JPEG**，不是 16:9；每次实测 **172.8 neurons**。
2. **FLUX.2 klein-9b**：multipart 字段 `prompt`、`width`、`height` 可用；返回 JPEG 1024×1024，响应无 `usage`；按官方价目 1363.64 neurons/张。
3. **中文提示词会画伪汉字**：`anchor` / `metaphor` / `elements` / `labels` 含中文时，Schnell 会在画面里画出错乱的类汉字与数字（`1.2,`、`记言合一` 之类），即使提示词写了 no text。改成全英文字段后不再出现文字。已落地：`plan.md` 要求除 `labels` 外 brief 字段用英文；`IllustrationPromptBuilder` 不再把 `labels` 写入提示词（标注本就由系统叠加）。
4. **机检阈值原值会全拒**：4 张实测图白底率 0.87–0.996、非白占比 0.4%–12.9%、彩色占比 0–0.64%、标题区 0。`plain-sketch` 阈值已校准为白 50%–99.8%、非白 0.2%–50%、彩色 ≤8%、标题区 ≤6%。
5. **内容审核误报**：其中一条英文提示词返回 400 `AiError: Input prompt contains NSFW content. (code 8007)`，换措辞后成功。网关按 `illustration_model_upstream` 处理，生成链降级检索链。
6. **质量观察**：Schnell 4 步构图很稀疏且不稳定（同一提示两次，一次多画了漏斗和稿纸，一次几乎只剩传送带）；Klein 构图更完整、更大、无文字。当前保留 Schnell 为主力，Klein 仍 `enabled=false`。
7. **真实图过闸与合成**：用校准后的阈值，4 张实测图全部通过 `IllustrationGate`；`CanvasComposer` 输出 1920×1080 PNG，原图居中缩放，右上角 `AI生成` 标识正常。观察：3 个标注词都落在最上方空白带（左上排成一行），与画面物件的对应仍弱（原设计的已知限制），后续若要贴近物件需加位置约束或引线。
8. **flux-2-klein-4b（最便宜）**：multipart `prompt`/`width`/`height` 可用，返回 JPEG 1024×1024、响应无 `usage`；按价目 104.2 neurons/张（比 Schnell 实测 172.8 便宜约 40%）。实测构图完整、无文字，通过 Java 适配器真实出图 136 KB。默认模型已切到它，适配器对 `flux-2-*` 改走 multipart。
9. **commandcode 文本模型与 JEV 已登记为 JSON**（与这个目录同一注册表，`modality: text`，`role` 区分）：
   - `commandcode@deepseek-deepseek-v4.1-flash.json`（author，`deepseek/deepseek-v4.1-flash`，context 1,000,000）
   - `commandcode@z-ai-glm-5.3-flash.json`（reviewer）
   - `commandcode@typesafe-jev.json`（jev，`typesafe/jev`）
   这三个目前只登记与校验，运行时仍读 sys_config / 环境变量（`heron.model.*`、`heron.jev.*`），未切换读取来源。

10. **commandcode 生图**：`GET /provider/v1/models` 不列图片模型，但 `POST /provider/v1/images/generations` 存在（此前用错 key 探测会 401/403）。错误信息列出 5 个支持模型：`openai/gpt-image-2.6-flare`、`openai/gpt-image-2.6-sunburst`、`spacexai/grok-imagine-image-2.0`、`minimax/minimax-h3-image`、`google/gemini-nano-banana-3`。请求为 OpenAI 风格 JSON `{model, prompt, size}`，`google/gemini-nano-banana-3` 的 `size` 取 `1K` / `2K`（传 `1024x1024` 会 400）。当前 key 无图片额度：返回 400 `You have insufficient credits to make this request`，未接入适配器，待充值/确认计费后再加。

仍未验证：

- 真实图过机检 + 画布合成后的叠加标注观感（留白落位、字体）与 OCR 回读（OCR 引擎仍未定）。
- 头条发布出口的 AI 声明字段与国标标识参数。

## 11. 与参考项目的差异

| 参考项目 | 本文 |
| --- | --- |
| 单一风格 + 固定 IP 写死在提示词 | 风格卡注册表，可插拔 |
| 模型直接写中文标注，靠人工查错字 | 模型不写字，系统叠加，可回读 |
| 人工 QA 清单 | 机检硬闸 + 审稿模型判主观项 |
| 无权属、无溯源 | 生成溯源 + AI 标识 + 权属状态 |
| 失败只靠人看 | 预算闸、熔断、每张图可定位 |
| 一个 skill 手动调用 | 流水线里的一个图源类型，与检索图并列 |
