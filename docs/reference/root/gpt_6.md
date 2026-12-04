## **一、先确认审查基线**

已经读取到你的 GitHub 最新代码，审查目标不是之前的旧版本，而是当前 `dev` 分支。

**Heron Backend**

已读取

zhoupei6251/heron · dev

`cc362a13139353c1a8da82198c3dacf279edee3b`

2026-12-04 08:18 UTC · 最新提交

**Heron UI**

已读取

zhoupei6251/heron-ui · dev

后端完整递归目录 3,820 项；前端 694 项

最新一次后端提交已经加入了几个重要能力：头条图文质量层、证据存储、Markdown 组装、质量闸、修复提示词、账号画像、选题与返修契约，以及图文产物对象存储。

**这说明你已经从单纯的 AI 写文章，开始往完整的内容生产系统发展。** 但新增了质量闸，不等于已经解决了选题质量、事实质量、图片质量和发布后的效果优化。我会分别验证这些环节，而不是仅凭类名和设计文档判断完成度。

## **二、图文线：目前已经做对的部分**

我先给阶段性判断：**你的图文线已经具备一条比较完整的自动化生产链，但目前更准确的定位是“自动化编辑部 + 内容质量预审”，还不能称为经过实测的爆款生产系统。**

从代码而不是设计文档来看，已经有这些实现：

| 能力   | 当前实现                           | 架构评价         |
| ---- | ------------------------------ | ------------ |
| 热点来源 | 复用 Heron 新闻候选                  | 有基础          |
| 选题策划 | LLM 输出读者、角度、利害、提纲和标题候选         | 方向正确         |
| 正文写作 | 单独的写稿阶段                        | 正确           |
| 事实审核 | 逐段原文引文、标题引文和数字核验               | 有价值          |
| 视觉策划 | 每段提供图片检索意图                     | 有基础          |
| 图片检索 | Openverse、Pexels               | 可用，但来源有限     |
| 图片版权 | 原始页面回查、授权核验、署名、SHA-256、dHash   | 做得比较认真       |
| 内容质量 | 结构评分、编辑评分、AI 腔检查               | 有基础          |
| 定向修复 | 最多三轮，重新审核                      | 正确           |
| 文章组装 | Markdown、HTML、图片清单、质量报告、ZIP    | 结构合理         |
| 自动发布 | 独立 Playwright Worker、尝试账本、回执核对 | 有架构，尚缺真实平台联调 |

我尤其认可三个决定：

1. **Markdown 作为内容单一源，HTML 负责预览。** 这样比把 HTML 直接当作 AI 的写作产物更容易编辑、版本管理和转换平台格式。
2. **稿件版本与发布尝试分离。** 新版本不能继承旧版本的审核放行，发布尝试也不应该因为网络异常就自动重复提交。
3. **图片搜索只是候选，不能把搜索结果等同于版权授权。** 你已经把图片的来源、许可、署名和文件指纹纳入了链路。

这几个方向应该保留，不需要推倒重来。

## **三、我发现的几个实际问题**

下面是我已经从 `dev` 代码中确认的问题。严重程度按照对生产结果的影响排序。

### **1. 正文证据仍然存在截断风险**

`ArticleAutoRunner` 已经把 HTML 抓取上限提高到 60,000 字符，这是为了解决原来 IT之家长文章被截断的问题。

但是 `ArticleAutoContent.source()` 又执行了：

```
return source.substring(0, Math.min(14000, source.length()));
```

也就是说，实际送进策划、写稿、事实审核模型的正文，最多只有 14,000 个 Java UTF-16 字符，而不是完整的 60,000 字符。

这会产生一个问题：抓取阶段拿到了完整原文，不代表后续事实审核也看到了完整原文。

**建议：**

把抓取正文与模型上下文分离：

- Evidence 保存完整正文、原始 URL、抓取时间、哈希、段落和原文位置。
- Article Context 按主题检索相关段落，组织标题策划与写稿的上下文。
- 每个事实声明绑定具体证据片段 ID 和原文偏移。
- 最终审核对实际使用的声明重新核验，而不是只检查模型提交的一段引用。

这样长文章不会因为截取前半部分而丢掉重要信息，也不需要每次把整个网页塞进模型。

### **2. 当前质量闸容易出现“分数好看，但质量一般”**

`ArticleQualityGate` 的思路很好，但有些指标过于容易被模型迎合。

例如：

- 标题 18～30 字是目标，但硬拦截实际是低于 12 字或超过 30 字。
- 正文出现“你”或“您”，就能得到读者利害关系的满分。
- 首段出现数字或反差词，就算有开场信号。
- 标题与正文有关键词重合，就得到相关性分数。
- 模型自己提供的八维评分参与最终质量评分。

这些指标可以筛除一部分低质量文章，却不能证明文章有真正的吸引力。

特别是 `reader_stake`：一句“你需要注意的是”也能满足当前代码检查，并不意味着文章真的写到了读者的生活、决策或利益。

我建议拆成三个质量维度：

| 维度     | 评估对象                 | 主要方法         |
| ------ | -------------------- | ------------ |
| 内容事实质量 | 事实、数字、来源、因果关系        | 确定性校验 + 证据审核 |
| 编辑质量   | 选题角度、信息密度、叙事、读者价值    | 独立编辑评价       |
| 传播潜力   | 点击理由、首屏吸引力、分享价值、互动价值 | 同账号历史表现校准    |

尤其需要引入**负面样本**：同账号历史上表现差的文章，与成功文章一起作为评审参照，而不是总让模型按抽象的 8 分制给自己打分。

### **3. 文章策划与选题发现，目前不是同一个概念**

`ArticleAutoContent` 的 `plan` 阶段已经能够决定：

- 读者是谁；
- 用什么角度讲；
- 采用哪种文章骨架；
- 标题如何设计；
- 有哪些图片意图。

这是文章级策划。

但它目前是在 `ArticleAutoRunner` 已经选定候选之后才运行的。

因此它解决的是：

**给定一个热点，怎样把它写得更好。**

它还没有解决：

**每天几百个热点中，哪些值得成为一篇文章，哪些值得做成 Vibe 视频，哪些应该等待更多数据，哪些根本不值得生产。**

这两个环节应该在架构上明确分离。

### **4. 图片目前更像资料图，还不是高质量视觉内容**

当前 `ArticleImageSources` 主要支持：

- Openverse；
- Pexels。

代码有版权校验、图片回查、格式过滤和去重，这些值得保留。

但是图片质量还缺少几个关键维度：

**相关性不等于视觉表达。**

例如讲特斯拉的虚拟排队机制，找几张汽车照片，虽然相关，但不一定能解释排队系统、用户等待过程和机制变化。

我建议让视觉策划从“搜索一张相关图片”升级为“确定这段需要哪一种视觉表达”。

可以有：

- 事件现场照片；
- 产品实物图；
- 人物或机构照片；
- 前后对比图；
- 数据图表；
- 原理示意图；
- 流程图；
- 时间线；
- 信息卡片；
- AI 原创插画。

**特别建议你把原创信息图引擎放到图文线的下一阶段。** 这是资料图库最难替代的能力，也是图文与 Vibe 视频能共享的能力。

## **四、图文线还有 7 个需要重点处理的问题**

前面提到的选题、内容质量和视觉质量之外，我继续检查了文章组装、数据表、自动发布、单元测试及前端目录。

### **1. 事实核验还没有做到 Claim 级别**

当前 `ArticleAutoContent.materialize()` 有逐段引文核验，这是正确的起点。

但是：

- 每段只需要提供一段原文引文，并不要求段落里的每个事实断言分别绑定证据。
- 数字校验允许使用 `title_quote` 作为依据，即使该数字实际上出现在另一个段落。
- 对因果关系、比较关系、主体范围和推断，仍然主要依赖模型自行判断。
- 策划、写稿、事实审核使用的是同一个 `deepseek-v4.1-flash` 模型。

最后一点尤其值得改：写作者和审核者虽然使用不同提示词，但本质上仍然是同一个模型自我审核，容易产生共同盲区。

建议增加一个 Claim Verification 层：

```
{
  "claimId": "claim-001",
  "paragraph": 2,
  "text": "首批覆盖三个地区",
  "claimType": "numeric",
  "evidence": [
    {
      "evidenceId": "evidence-001",
      "quote": "首批覆盖 3 个地区",
      "startOffset": 120,
      "endOffset": 135
    }
  ],
  "verification": "supported",
  "confidence": "high"
}
```

必须满足：

- 每个可核验事实都有自己的证据。
- 数字、日期、主体和范围不能跨段借证据。
- 无法核实的推断标记为 `unknown`，不得自动升级为事实。
- 事实审核失败和写作质量不佳是两个不同的失败类型。

这样图文与 Vibe 视频都能共享同一个事实证据引擎。

### **2. 我还找到三个契约实现上的不一致**

文件：`ArticleAutoContent.java`。

| 位置                   | 目前行为                             | 应该调整                         |
| -------------------- | -------------------------------- | ---------------------------- |
| `validatePlan()`     | `image_intents` 缺失或不是数组时，不会拒绝策划案 | 必须要求 3～4 个有效视觉意图             |
| `rejectDraftShape()` | 最后一段只要求包含 `ending_question`      | 应要求最终句严格以策划问题原句结束            |
| `ArticleQualityGate` | 标题硬拦截下限是 12 字，生成契约是 18 字         | 统一标题契约，避免人工编辑、自动生成和冻结组装口径不一致 |

第三项尤其需要注意：生成时虽然已经执行了 18～30 字检查，但 `ToutiaoArticleContract` 本身没有统一的最小标题长度。

这些并不是重构整个系统的问题，属于可以直接修复的确定性缺口。

### **3. 原文证据没有完整冻结**

当前自动线保存：

- 候选时刻的 evidence JSON；
- 来源 URL；
- HTML 内容 SHA-256；
- 文章内容快照；
- 最终 ZIP。

但 `HeronArticleWork.evidenceSnapshot` 保存的是候选 evidence，不是这次实际抓取并用于写作的完整原文快照。

这意味着以后遇到争议时，可能只能证明当时抓过某个 URL，却无法完整还原当时模型看到的正文。

建议新增不可变的 `ArticleEvidenceSnapshot`：

```
evidence_id
candidate_id
source_id
canonical_url
source_title
fetched_at
published_at
raw_html_sha256
normalized_text_sha256
normalized_text_oss_key
extractor_version
body_selector
```

完整正文可以放 MinIO，对应数据库只保存对象键和指纹。

这比仅仅记录 URL 和哈希更有取证价值。

### **4. 图片没有真正成为视觉设计系统**

当前的图片机制：

```
文章段落
    ↓
image_query
    ↓
Pexels / Openverse
    ↓
候选图片
    ↓
模型选择
    ↓
版权校验
    ↓
组装
```

这条链路的版权和安全部分不错，但视觉生产仍然比较单一。

特别是封面，目前 `cover_paragraph` 从正文配图段落中选择一张图片，并没有专门的封面构图系统。

我建议把封面和正文视觉彻底分离。

[Magazine Cover Design :: Behance](https://images.openai.com/static-rsc-4/BEQ8Bjy5KMqV4K0UjCuaw9igL5EiIIY9Jq9RzzlwsPX2RM4SiyuZ7YIemE1TcervT4WWF-y4dkBLluxCi01LjG73spWxHdDKlD8r61ZECKI16LhNW6wNASMDn3f3KPrmil5_PbdOaQWxeyNxRmlE8_CM5ppSfFSLnDAlogVNoY8?purpose=inline)

**A. 独立封面**

专门设计标题、主体、构图和视觉焦点。不能简单地把一张图库照片当成封面。

[Delayed Gratification #45 - Pics & Ink - Pics and Ink](https://images.openai.com/static-rsc-4/LaNFcy65MH8e-yPKO-5iErp5Bpf3fH5K10Jmr9qfz8K-RkW6AU6KHJInHHWBK0ItV7f58c5KQXGbU8Ku4S7JRL6vnWUX_OZXFlPZBLbttZfdio7cRR7D2aVpRpVzlbsTYWZOiHH-KlvIEUT7H8--SiaYX77raZsdfoGeaohmL9I?purpose=inline)

**B. 数据视觉**

对比图、排行榜、趋势图、指标卡片。尽量由真实数据驱动。

[Infographic diagram showing steps of business, education, experiment process for background of report or presentation and more](https://images.openai.com/static-rsc-4/KC_jtVQM_J15K7kpKw24r2Juh5FjOk9MWigy1Ck2QC7tzpRVAtMIgT3hmCZ9dFLzOYzNxcIm06pPIFego8uP3agPfXGDbyMKciDsAKkqgEWQjafPF69SvJAyyBG_FqVaTmb5QwFbEfQA-Rt4k4lHTSGIIQxYKQAmO6X5Flwi6pYOUnGc37znTdM5OQG4Df31?purpose=inline)

**C. 解释型视觉**

流程图、原理图、结构示意图、时间线。

[Hello Monday | Essential](https://images.openai.com/static-rsc-4/W3WXHu-eVBwYoeG-OZo-hFoV_7Y03rrYVnnhCd-ND5Irszx02pscu74NYmUCWQIctp-OtPgzQc1h0ASckLtrUCsChCLZSEMJTvXlrmCo6kOk6wAm3m-T8ZidNaohWLYcE-dU1HlMa0GPUWhp3KM39d9t_72I9Krh3eERmRP9FhY?purpose=inline)

**D. 资料照片**

现场、人物、产品、场景照片。继续使用现有的版权核验机制。

一个重要原则：不是每段话都应该配图。

AI 应该先判断视觉表达类型和信息价值，然后决定是否需要真实照片、数据图表、原创插画或流程示意图。

### **5. 自动发布包仍然有数据库存储负担**

我检查了：

- `ArticleEvidenceStorage`
- `ArticleSandboxService`
- `ArticleAutoRunner`
- `heron_article_auto_run` 表结构
- 最新 OSS 迁移。

发现：

`ArticleEvidenceStorage` 已经用于人工沙箱冻结包，上传对象存储并保存 OSS 对象键。

但 `ArticleAutoRunner.freeze()` 仍然把自动产出的 ZIP 直接保存到 `heron_article_auto_run.archive` 的 `MEDIUMBLOB`。

新迁移增加 OSS 字段的也是 `heron_article_sandbox_bundle`，不是 `heron_article_auto_run`。

建议统一归档服务：

```
ArticleArtifactStorage
    ├── Markdown
    ├── HTML
    ├── Original Evidence
    ├── Image Assets
    ├── Quality Report
    └── Frozen ZIP
```

数据库存对象引用、哈希和元数据，对象存储存大文件。保留必要的数据库副本策略，而不是让自动线与人工沙箱使用两套完全不同的归档方式。

### **6. 缺少图文自己的效果归因**

这也是目前最大的产品能力缺口。

当前 `NewsMetricServiceImpl`：

- 保存数据关联 `HeronVideoVersion`；
- 归因依靠视频冻结快照；
- 维度包括视频线路、叙事角度、模板、音乐、声音、开场等。

它不能直接回答头条图文的问题。

图文需要单独的 `ArticleMetric`：

| 指标       | 用途        |
| -------- | --------- |
| 展现量      | 观察平台分发    |
| 点击量、点击率  | 判断标题和封面   |
| 阅读量、阅读人数 | 判断实际消费    |
| 平均阅读时长   | 判断内容质量    |
| 阅读完成度    | 判断文章结构    |
| 点赞、评论    | 判断认同和讨论   |
| 收藏、转发    | 判断内容的长期价值 |
| 关注转化     | 判断账号价值    |

具体能采集哪些指标，要以头条实际开放的数据权限为准。暂时不能通过官方接口拿到的，就先支持人工回填或文件导入。

然后建立：

```
Article Version
      ↓
真实发布表现
      ↓
标题 / 封面 / 角度 / 文章骨架归因
      ↓
统计样本等级
      ↓
可验证的策略假设
      ↓
更新 Account Profile
```

不要让模型只根据一篇文章的结果就认定某种标题公式有效。

你之前在视频表现分析中采用的中位数、样本等级、离群值排除、稳定性判断，可以迁移到图文线。不要迁移视频特有的指标和字段。

### **7. 前端还没有接上完整的图文工作台**

我检查了 `heron-ui/dev` 的目录和页面。

现在有：

- `views/heron/project`：视频项目管理。
- `views/heron/news/work`：视频作品与工作室。
- `views/heron/news/topic`：新闻选题雷达。
- `views/heron/editorial`：视频总编辑运行记录。
- `views/heron/analytics`：视频数据归因。
- `views/heron/asset`：数据、媒体和素材管理。

但没有找到对应的 `articleWork`、`articleAuto` API 模块和文章专用工作台页面。

所以目前的图文后端功能，距离真正可视化运营还有一段距离。

我建议未来形成这样一个工作台：

## **Heron · 图文工作室**

**文章项目：某科技产品的新变化**

审核通过

# **06**

生产阶段

# **03**

配图数量

# **02**

文章版本

**生产任务时间线**

1. **选题与策划**

   完成

   读者定位、文章角度、标题候选、提纲
2. **原文取证**

   完成

   证据快照、来源、事实声明
3. **文章写作**

   完成

   正文、段落、版本记录
4. **事实与质量审核**

   完成

   逐条证据、编辑评价、修复记录
5. **视觉生产**

   完成

   封面、资料图、信息图、版权清单
6. **发布**

   待提交

   头条预览、账号准入、发布回执

工作台还应有 Markdown 编辑器、文章 HTML 预览、图片替换、引用证据抽屉、质量报告和版本对比。

## **五、哪些 GitHub 项目最值得 Heron 借鉴？**

我结合你的仓库、当前的功能缺口和 GitHub 项目情况筛了一遍。

这里不是单纯按照 Star 排名，而是看能不能真正改善 Heron。

### **第一组：整体内容生产架构**

[别再复制粘贴了：开源社媒运营 Agent Easel，从追热点到发布全包](https://images.openai.com/static-rsc-4/hT3CzeIEjSR5Y7cnrPf6sp4R_-yYSoqY5X3rhQLmiM5tWID-ArxnOlgF_HaxObEvzGGcCMZEMNTZuJPlTK__gWAMeVCvXfBjpNoTocWMIz_w958XmOSsgzCCz9yvjT3_MyyxlHQzLS_9RVXHhZG2u3D3JiWruLjiu_jV-QnLvls?purpose=inline)

**1. [ZJU-REAL/Easel](https://github.com/ZJU-REAL/Easel?utm_source=chatgpt.com)**



优先研究

&#x20;约 5.1k Stars · Apache-2.0\
这是我最建议你深入研究的整体架构参考。



它的核心是发现、策划、创作、发布、效果归因的完整闭环，另外还有账号画像、长期记忆、内容工作台、发布计划和产物清单。

Heron 应该借鉴它的内容运营闭环，而不是照搬它的 Python/OpenClaw 实现。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+2



[GitHub - aiworkskills/wechat-article-skills: 微信公众号 AI 运营助手 | 选题、写稿、审稿、排版、配图、发布全流程 Skill，支持 OpenClaw / Claude Code / Cursor / Codex · GitHub](https://images.openai.com/static-rsc-4/q7SQyPkl574dUmmkZdcZ6ksqgDyiVTzd1d4FG361rvQd8xxH4NQNwnR4Fhd5zlI60v-QfdcZQraVWFWiz3ZPfU_68qQBM-eenVngnSE4kdA7wLqdiKESuh9U6gLAdL6Hs5voC0C9ijyArvQK7KdwJllm4T3wOvc8FsyIpQmVwns?purpose=inline)

**2. [aiworkskills/wechat-article-skills](https://github.com/aiworkskills/wechat-article-skills?utm_source=chatgpt.com)**

约 786 Stars

值得研究它如何把选题卡、正文、审稿报告、封面、正文配图和发布物拆成独立交付物。

特别是它的封面不是简单生成一张背景图，而是根据文章内容选择封面表达方式。

适合借鉴流程与视觉策划，不需要引入它的 Agent 运行环境。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



[Skill分享：收藏了就忘、刷完就丢？我又搞了个 AI Skill 专治选题焦虑 - 开发调优 - LINUX DO](https://images.openai.com/static-rsc-4/EH36zT7VkCqPFGThzb0Fk398KIs6m1fwe_oEmRndDSjidL8IutryCMsUyKWVXE7S_28MBN8g2IL9FUh-nEoHH8bfosE_Zclm1HNC4rFUIpGPECBkv4umAzRdEA3Nkbq9mCH6Us4G8aNC9fyq7E5EJAOUCJ-oydCgsVXQtCp96TQ?purpose=inline)

**3. [BigPengSays/bigpeng-hot-gzh](https://github.com/BigPengSays/bigpeng-hot-gzh?utm_source=chatgpt.com)**

这是一个专门研究选题和标题的项目。

从约 100 篇爆款 AI 公众号文章中整理出 7 种标题公式、8 类选题模板。

很适合拿来完善 Heron 的标题候选器。注意只迁移表达结构，不能把 AI 工具领域的标题公式机械套用到其他领域。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



[GitHub - xiaopengs/AgentNews: 微信公众号文章创作 Agent 项目 · GitHub](https://images.openai.com/static-rsc-4/AacoDlCW72BYMskxMsMbtUioxWGShyHbyXOHHQ267_Jlsa4xb7EISSc1BkFPrrC4dq7mr5Ahc3l0pOlzEEQyH6TqGfrjnHUV-J7KpMWbyWmm28TySKgvTmVqnrCUOZryXw933utrtc-zUzKoVdm_Kel6nDLKn5DWXaYSvB6DJF4?purpose=inline)

**4. [lonehsigle/wechat_hot_article_agent](https://github.com/lonehsigle/wechat_hot_article_agent?utm_source=chatgpt.com)**

值得借鉴的是八阶段 SOP：原文分析、风格分析、大纲、正文、润色、质量评分、AI 腔检查、最终优化。

它还有多搜索引擎和账号定位方面的设计。

技术栈为 Next.js、React、PostgreSQL，与 Heron 现有 Java/Vue 架构不一致，不建议整体移植。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



### **第二组：图文排版与视觉**

[GitHub - isjiamu/gzh-design-skill: 把 Markdown 一键排成可直接粘进公众号编辑器的精致 HTML —— 6 套精选主题 + 主题生成器 + 双关卡校验。An AI-agent skill that turns Markdown into paste-ready WeChat article HTML. · GitHub](https://images.openai.com/static-rsc-4/Udf0mqZ_9cLNc9gf_mfBri6vgsjTBCGsuLEi409V5249hfMU2KvBNXdkGTsaoxQd8jgzPTiVuwnhZyZwNaivsSxl3P3EtaZBVZ6hUSPYarjrZgXzTTxrXS_zdxSKodGPzNelnc6UCRbcav3RSehSy3KRFKNVvIdHZ0mrxyvQI1w?purpose=inline)

**5. [isjiamu/gzh-design-skill](https://github.com/isjiamu/gzh-design-skill?utm_source=chatgpt.com)**

约 4.3k Stars · AGPL-3.0

重点借鉴：

- 主题设计变量；
- 可复用排版组件；
- 文章类型与版式配方；
- 确定性 HTML 校验；
- 可验证的视觉回归。

不是要把公众号 HTML 直接搬到今日头条，而是把它的设计系统思想用在你的图文渲染器里。AGPL 对服务端修改和网络提供服务有相应开源义务，需要先评估，建议先研究实现思想。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



[OSCHINA - 开源 × AI · 开发者生态社区](https://images.openai.com/static-rsc-4/cHzkTmeMIYLGsRVTLghyaaV_hexsyGJxjZSnY3lYXxFCQZHx5RfIMgSWaNAkMCOFg5dFTi9zbvVb1I4bk1JdsYqSCZOYkHDkUFfOe2_4VPSHCf0pju4yAiageUmiE-eSuQ4FL5-bD6HTZIDyrAGNgv26U0_cH0PNmc5NWsgtEVY?purpose=inline)

**6. [apache/echarts](https://github.com/apache/echarts?utm_source=chatgpt.com)**



强烈建议引入

&#x20;约 67.9k Stars · Apache-2.0



这个对 Heron 的价值不止图文。

你的视频数据看板、趋势洞察，以及文章中的对比图、排行榜、统计图、趋势图，都可以使用同一个图表生产引擎。

让 AI 提交结构化数据和图表意图，Java 校验数据，渲染引擎输出 SVG/PNG，不让模型直接绘制并编造图表数值。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



[What Is Openverse: The Mega Library for All Creative Commons - Wordify](https://images.openai.com/static-rsc-4/xneSOxSRhdy3_10Bwl27e97ipPnnTFscKI2MgHJZxqeIPTVk-MPlKEq8BN-lxpeQe1GFPj6pJtVYsa03f9J69rXnHZvMgJQG3Rpf4PO2eo6Ijjh7z49TBHBBsEFMLM5aUgqPtJMOCD_BJcAr44XWbX4C6Vz3YarMsjszeWr8IaM?purpose=inline)

**7. [WordPress/openverse](https://github.com/WordPress/openverse?utm_source=chatgpt.com)**

约 925 Stars · MIT

你已经在使用 Openverse API，所以没必要重做这一块。

重点研究它的开放授权媒体元数据、索引与检索能力，并继续保留当前的图片来源及授权回查。搜索引擎返回图片不代表取得了使用授权。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



### **第三组：热点发现与搜索**

| 项目                                                                    | 参考价值                  | 注意事项                               |
| --------------------------------------------------------------------- | --------------------- | ---------------------------------- |
| [AIWriteX](https://github.com/iniwap/AIWriteX?utm_source=chatgpt.com) | 热点雷达、多赛道图文、自动配图、多平台流程 | Apache 基础许可证之外另有非商业等附加条款，不建议直接复制代码 |
| [SearXNG](https://github.com/searxng/searxng?utm_source=chatgpt.com)  | 聚合不同搜索引擎，补强热点与资料检索    | AGPL-3.0；更适合作为独立搜索服务，不要直接引入核心工程    |
| [AntV G2](https://github.com/antvis/G2?utm_source=chatgpt.com)        | 更灵活的统计视觉语法和图表表达       | 与 ECharts 功能有重叠，第一阶段先选 ECharts 即可  |

相关资料：

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+4



**我的取舍是：**

Easel 借整体架构，wechat-article-skills 借内容流程，BigPeng 借标题选题，gzh-design 借排版，ECharts 做数据视觉。

不要同时引入五套 Agent 框架。

特别是 AIWriteX：可以研究功能设计，但它的 README 有商业使用限制，不能因为基础许可证写着 Apache-2.0 就直接认为适合商业二次开发。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub



## **六、真正需要调整的是 Heron 的选题池架构**

这是我认为整个项目最值得改的一部分。

目前已经有一些非常好的基础：

- `NewsCandidateCollector`：多来源候选采集与去重。
- `EditorialCandidatePool`：冻结的不可变候选池。
- `EditorialDecisionService`：总编辑决定产线。
- `EditorialLineEditor`：产线内编辑选择具体素材。
- `OpportunityGate`：重复、数据样本不足和合规过滤。
- `PublishedTopicCatalog`：已发布视频题材的重复检查。
- `KnowledgeCandidateCollector`：知识候选。
- `DataOpportunityService`：数据机会发现。

**这些东西不应该只服务视频线，而应该成为 Heron 全部内容产线的公共基础设施。**

但也不能直接把现有 `EditorialCandidatePool` 原样加几个字段就结束。

### **1. 先解决现在的两个不同选题系统**

视频线：

```
NewsAutoService
     ↓
EditorialCandidatePool
     ↓
EditorialDecisionService
     ↓
EditorialLineEditor
     ↓
选择并生成视频
```

图文线：

```
ArticleAutoRunner
     ↓
直接从 heron_news_candidate 查表
     ↓
按热度取前 80
     ↓
找到第一条符合条件的原文
     ↓
写文章
```

图文线没有经过视频线使用的总编辑、候选快照和去重评分体系。

而且 `ArticleAutoRunner.choose()` 还有一个值得注意的限制：

```
.isNull(HeronNewsCandidate::getSourceKind)
```

这会把 `research`、`knowledge`、`data_board` 等来源排除在图文自动候选之外。

所以现在图文线基本只能使用传统热点采集进来的新闻候选。

这直接限制了你之前规划的多种内容生产路线。

### **2. 我建议改造成统一 Topic Engine**

## **Heron Topic Engine**

所有生产线共享选题发现、证据和决策基础设施

**多来源采集**

**热榜热点**

微博、百度、新闻热点

**新闻原文**

RSS、新闻网站、官方来源

**数据机会**

数据集、趋势、异常

**知识选题**

知识包、常青题材

**Topic 聚合与证据中心**

统一主题、来源、原文、时间线、数据证据、热度变化、重复检测

**选题预筛与评分**

时效性、增长速度、来源可信度、证据完整度、读者价值、重复度、视觉可表现性

**Topic Snapshot**

poolId + poolHash + candidateIds + scores + evidenceRefs

不可变快照

**总编辑 Editorial Director**

判断值得做什么、走哪条线、面向谁、采用什么内容角度；只能选择快照中存在的 ID

**Vibe 生产线**

数据可视化、知识动画、无口播 / 口播

**头条图文线**

热点分析、知识文章、对比图文

**趋势洞察线**

趋势解释、变化原因、数据故事

**知识解释线**

常青知识、长期内容资产

**效果回流与账号策略更新**

实际表现、统计归因、可验证假设、账号画像、选题策略

这里有一个特别重要的设计决定：

**共享选题，不代表不同产线必须争夺同一条候选。**

比如同一个 AI 新产品发布：

- Vibe 视频讲它最令人惊讶的技术变化；
- 头条文章讲它对普通用户有什么影响；
- 趋势洞察讲它是否改变了行业竞争；
- 知识解释线讲背后的技术原理。

四种产物可以使用同一个主题和底层证据，但应该拥有独立的内容项目、叙事角度和发布记录。

### **3. 选题池的数据库应该怎么调整？**

我建议先围绕下面几个核心实体逐步调整，而不是一次性把整个项目改成一个巨大的万能表。

| 表 / 实体                      | 作用                  |
| --------------------------- | ------------------- |
| `heron_topic`               | 统一主题实体，保存主题、分类、生命周期 |
| `heron_topic_evidence`      | 一个主题可以有多个来源和证据      |
| `heron_topic_signal`        | 热度、排名、时间变化、来源命中等观测  |
| `heron_topic_snapshot`      | 一次编辑决策看到的不可变池快照     |
| `heron_topic_snapshot_item` | 快照内候选与评分、筛选原因       |
| `heron_topic_reservation`   | 某个账号、某条产线对主题的预约及状态  |
| `heron_content_task`        | 项目内部的阶段任务、模型调用、执行记录 |
| `heron_article_claim`       | 文章断言与原文证据之间的关系      |
| `heron_article_metric`      | 文章实际发布表现和历史采样       |

其中，`heron_topic_reservation` 是特别重要的一张表。

现在 `heron_news_candidate` 里的 `claimedBy`、`activeTaskId` 等状态具有全局影响，文章线和视频线直接受它们影响。

建议改成按产线和账号隔离预订：

```
topic_id
channel
account_id
project_id
run_id
editorial_intent
story_angle
status
idempotency_key
reserved_until
```

这样，同一主题可以被图文线和 Vibe 线分别预约，但同一账号、同一产线不会重复生产同一内容。

当然，内容去重必须跨平台进行；如果做的是同一篇文章复制到另一个平台，就不能因为 reservation 不同而放过重复。

### **4. 选题评分不能只看热度**

我建议采用两层筛选。

**第一层：Java 硬筛选和基础评分。**

| 因素               | 需要考虑的问题         |
| ---------------- | --------------- |
| Freshness        | 是不是已经过时         |
| Velocity         | 最近热度增长是否明显      |
| Authority        | 来源是否可信          |
| Corroboration    | 是否有多个独立来源支持     |
| Evidence         | 是否有足够内容和事实证据    |
| Novelty          | 历史是否已经做过类似内容    |
| Audience Fit     | 是否符合账号读者定位      |
| Contentability   | 能否变成一个好故事       |
| Visual Potential | 是否有图表、动画或视觉表达空间 |

**第二层：LLM 总编辑决策。**

模型不负责从数据库无边界地捞题材，而是：

- 从已经过滤的候选池中选择；
- 说明为什么值得做；
- 说明适合哪条产线；
- 提出内容角度；
- 给出不做的理由。

模型只能返回真实存在的候选 ID。

最终选择依然需要 Java 契约校验。

热度、趋势、模型判断都只是选题参考，不是爆款概率。

## **七、我建议 Heron 最终采用的项目与任务架构**

你前面提出的“一个产物是一个项目，一次 LLM/JEV 调用是一个任务”，我认为非常适合这个系统。

但建议把通用生命周期和各条产线的专属数据模型分开。

```
Topic
  │
  └── Content Project
         │
         ├── Run 001
         │     ├── TopicResearchTask
         │     ├── PlanningTask
         │     ├── WritingTask
         │     ├── EvidenceVerificationTask
         │     ├── EditorialReviewTask
         │     ├── VisualProductionTask
         │     ├── AssemblyTask
         │     └── PublishTask
         │
         ├── Run 002
         │     └── ...
         │
         └── Artifacts
               ├── Content
               ├── Evidence
               ├── Images
               ├── QualityReport
               └── PublishedReceipt
```

每个 Task 保存：

- task 类型；
- 输入快照及哈希；
- 输出数据及哈希；
- 模型和提示词版本；
- 调用参数和 token 使用量；
- 执行时间；
- 重试次数；
- 错误类型；
- 状态及上下游依赖。

同一个 Project 可以有多个 Run，每次修改策划、替换素材或改变创作方式，都应该产生新的运行记录。

但我不建议把 `HeronArticleWork`、`HeronVideoProject` 直接强行改造成一个拥有几十种可空字段的万能业务表。

建议：

- 通用层统一 Project / Run / Task / Artifact / PublishAttempt。
- 图文保留文章版本、Claim、图片版权和文章结构。
- 视频保留创意设计、分镜、媒体素材和视频版本。
- 各产线通过统一任务接口运行。

这既能统一进度追踪，又不损害各自领域模型的完整性。

还有一点：我不建议此时再引入 AgentScope 或 CrewAI 作为新的核心运行时。Heron 目前的 Java 状态机 + LLM 契约调用路线是合理的。可以吸收外部项目的 Skills、提示词、编辑 SOP，但调度、任务、幂等和状态流转仍然交给 Java。

## **八、具体实施顺序：我建议这样推进**

不要同时重写全部图文代码、选题池和前端。

按照影响优先级分三批。

**Phase 1：先解决正确性**

最高优先级

**目标：让每一篇文章可信、稳定、可追溯。**

- 修正正文 14,000 字符截断，采用证据片段检索。
- 增加不可变的完整原文证据快照。
- 实现 Claim 级事实证据绑定。
- 独立事实审核，降低模型自审盲区。
- 修正图片意图、结束问题和标题契约。
- 将图文纳入统一 Topic Snapshot、已发布内容去重与合规筛选。
- 为自动产物接入统一 OSS 存储。

**验收：** 同一输入重跑具有可复现的证据和质量结果；不存在未经证据支持的关键断言。

**Phase 2：真正提升内容竞争力**

第二优先级

**目标：从自动写文章升级为自动策划、设计图文。**

- 引入独立封面设计。
- 增加 ECharts 图表生产能力。
- 增加流程图、对比图、知识示意图。
- 图片按视觉角色分配，而不是段段搜图库。
- 建立图文账号画像和不同题材的文章配方。
- 让数据机会、知识选题也可以进入文章线。
- 建立真正的文章工作室，支持编辑、预览、配图和版本对比。

**验收：** 不同题材的文章具有明显不同的视觉表现，能形成高信息密度的图文，而不只是图片加文字。

**Phase 3：内容生产闭环**

长期建设

**目标：让 Heron 从历史表现中持续改进。**

- 接入头条实际文章表现。
- 建设 ArticleMetric 和内容归因。
- 对标题、封面、叙事角度和内容结构进行分组分析。
- 形成样本等级和可证伪的策略假设。
- 反馈给总编辑和账号画像。
- 让不同产线按照账号定位和历史效果合理争取选题。

**验收：** 系统能解释哪些内容特征在已有样本中表现更好，以及证据是否足以支持这一观察。

在第一批完成之前，我不建议直接打开头条无人值守真实发布。当前 Worker 的状态机和未知回执处理是合理的，但实际账号、页面兼容性和生产发布流程还没有得到完整验证。应先完成沙箱回归和授权核验。

## **九、最终架构判断**

我把这次 Review 的结论归纳一下：

| 领域   | 当前状态                 | 下一步                      |
| ---- | -------------------- | ------------------------ |
| 视频产线 | 已经有较完整的编辑决策与生产链      | 保持现有方向，接入共享 Topic Engine |
| 图文产线 | 有写稿、审核、配图、打包、沙箱和发布框架 | 加强证据、视觉、选题和效果闭环          |
| 选题池  | 已有不可变候选快照、总编辑机制      | 升级成跨产线 Topic Engine      |
| 事实证据 | 有原文引文和数字校验           | Claim 级证据绑定              |
| 图片系统 | 有搜图、授权核验、文件去重        | 独立视觉策划和原创图表              |
| 内容质量 | 有结构分和模型编辑分           | 引入独立评审、真实表现校准            |
| 项目任务 | 部分产线已具备项目和版本概念       | 统一 Run / Task / Artifact |
| 前端   | 视频工作室较完整             | 新建图文工作室和统一选题雷达           |
| 数据闭环 | 视频侧已经有一定基础           | 新增文章专属表现和归因              |

**我最想强调的是三个架构决策：**

第一，不要再让每条产线独立实现一套选题系统。新闻、数据、研究、知识候选应进入统一 Topic Engine。

第二，不要把图文线理解为 LLM 写一篇文章再调用图库。应该将它建设成一个拥有选题策划、事实研究、编辑、视觉设计、排版、发布、效果反馈的数字编辑部。

第三，不要急着增加更多框架。你的 Java 已经有比较好的基础设施，真正缺的是把已有的能力连接起来，以及补上证据、视觉、任务追踪和效果回流。

**我的建议是：下一步优先重构 Topic Engine 和 Article Content Pipeline 的边界，而不是继续堆提示词、增加文章模板或增加 Agent 数量。**

这次是基于 `cc362a13139353c1a8da82198c3dacf279edee3b` 的静态代码审查。我查看了主要实现、迁移 SQL、测试源码和前端目录，但没有在你的本地环境执行 Maven 全量测试，也没有登录头条进行真实发布验证。仓库文档中已有图文专项测试和模型预览记录，这些仍需要在当前环境重新运行确认。

下一步最有价值的交付，是按照上述方向形成一份 **Heron Topic Engine + 图文线 V2 的完整改造设计文档**，把新旧表映射、Java 包结构、类职责、接口契约、迁移顺序和 Vue 页面一起定下来，再按阶段改代码。