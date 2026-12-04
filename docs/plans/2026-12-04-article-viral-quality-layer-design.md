# 头条图文爆款质量层：设计与落地

- 日期：2026-12-04
- 范围：`ruoyi-modules/ruoyi-heron` 的 `org.dromara.heron.content.article`
- 目标：把“能生成”升级为“能过事实闸、结构闸、质量闸，并产出可审阅的冻结包”
- 非目标：真实发头条、多平台群发、洗稿、AI 检测规避

## 一、改造前的真实缺口

改造前 `ArticleAutoRunner.tick` 的链路是：

```text
自动槽位 → 候选选题 → 抓原站正文 → ArticleAutoContent.generate（写稿 + 审稿两次模型调用）
→ ArticleBundleService.build → ArticleSandboxPublisher 校验 → 可选 ToutiaoArticleWorker 发头条
```

问题不在“有没有模型”，而在四件事：

1. **没有策划**：直接写稿，标题和角度靠一次生成，容易空泛。
2. **没有结构契约**：标题、段数、段长、配图节奏没有确定性校验。
3. **没有质量分**：事实通过就打包，无法区分“能发”和“有人愿意看”。
4. **没有定向修复**：审核不过直接退稿，不会只改问题段落。

另外两个真实运行缺口：

- `fetchArticle(url, true)` 默认只取 12,000 字符 HTML，IT之家正文约 22–23k，尾部会被截断。
- 候选池 24 小时内可用候选为 0，来源多为 `enabled=0/auto=0`；自动槽位本身缺少输入。

## 二、改造后的链路

```text
ArticleAutoRunner.tick
  ├─ 选候选（24h、未占用、未发布、来源/域名去重）
  ├─ NewsSourceFetcher.fetchArticle(url, true, 60000)   # 取足量 HTML
  ├─ ArticleAutoContent.generate
  │    ├─ 1. plan.md            选题策划（6 条标题候选 + 3–4 个配图意图）
  │    ├─ 2. draft-contract.md  初稿（4–6 段、850–1200 字目标）
  │    ├─ 3. 结构闸             rejectDraftShape（确定性）
  │    ├─ 4. editorial-review  事实核验 + 8 维评分 + must_fix/polish
  │    ├─ 5. ArticleQualityGate 确定性分 + 编辑分 + AI 味硬闸
  │    ├─ 6. article-repair     只改问题清单，最多 3 轮
  │    └─ 7. quality-report     heron-article-quality/1
  ├─ ArticleBundleService.build(article, picks, qualityReport)
  ├─ ArticleSandboxPublisher.run
  └─ 可选 ToutiaoArticleWorker（需灰度与逐源准入）
```

### 1. 策划闸

`plan.md` 输出：

- `category`、`viral_potential`、`reader`、`promise`、`angle`
- `hook_fact`、`stakes`、`outline`
- `title_candidates[6]`：`formula`、`text`、`evidence_quote`
- `image_intents[3–4]`：`section`、`role`、`query`、`caption_hint`
- `avoid`

代码校验：

- 标题 16–32 字（最终质量闸要求 18–30 字）
- 公式必须在白名单：数字清单、反转结论、对比站队、疑问悬念、情绪共鸣、实用指南
- `evidence_quote` 必须能在原文中逐字定位；允许“多句各自有据”，不允许拼接后无据
- 配图意图的段落号必须在 1–6，检索词必须是英文小写

### 2. 初稿结构闸

`rejectDraftShape` 校验：

- 4–6 段
- 正文 800–1500 字（提示词目标 850–1200 字，留出清洗余量）
- 每段 70–260 字（质量闸再收紧到 80–240 字）
- 首段 ≤140 字
- 3–4 个非空 `image_query`
- 标题 18–30 字

结构不过时，先用 `article-repair.md` 定向修复；最多 3 轮。

### 3. 事实核验

`editorial-review.md` 要求：

- 每段 `quote` 必须是原文连续摘录，1–2 句、≤80 字；只做空白归一
- 标题有 `title_quote`
- 段落中的数字、比例、日期、主体、引语必须能在该段 `quote` 或 `title_quote` 中找到
- `pass=false` 直接退稿
- 引文允许“逐句各自可核验”；HTML 抽取产生的空格、换行不算事实差异

### 4. 质量评分

8 个维度，0–10 分：

| 维度 | 含义 | 权重 |
| --- | --- | ---: |
| hook | 前两句是否让读者想继续看 | 15 |
| clarity | 一段是否只讲一个意思 | 15 |
| specificity | 数字、主体、机制是否具体 | 20 |
| insight | 是否解释“为什么/意味着什么” | 15 |
| emotional_pull | 是否说清与读者的利害关系 | 10 |
| readability | 手机竖屏是否好扫读 | 15 |
| platform_fit | 标题/段数/体量/配图是否符合平台 | 10 |
| ai_smell | 模板腔、空话、同义反复；越高越差 | 硬闸 |

编辑分 = 加权分；AI 味 >4 直接拒绝，不再重复扣分。确定性结构分与编辑分都 ≥75 才通过。

### 5. 定向修复

- `must_fix` 只保留会改变事实判断、可能误导或触发平台风险的阻断项。
- 断句、重复、补背景等进入 `polish`，作为修复提示，不阻断发布。
- 修复提示明确：被指出“原文没有/无依据”的整句必须删除，不得改写成另一个比喻。
- 修复后重新走结构闸和双审；最多 3 轮，仍不过才退稿。

### 6. 发布包

`ArticleBundleService.build(article, picks, qualityReport)` 产出：

```text
article.zip
├─ article.md
├─ article.html          # 手机竖屏预览页
├─ assets.json
└─ quality-report.json   # 可选，沙箱允许缺省
```

`quality-report.json` 结构：

```json
{
  "schema": "heron-article-quality/1",
  "source_url": "...",
  "brief": { "...": "策划" },
  "review": { "...": "双审" },
  "scores": { "deterministic": 0, "editorial": 0, "combined": 0, "grade": "A/B/C", "pass": true },
  "dimensions": { "hook": 0, "clarity": 0, "specificity": 0, "insight": 0, "emotional_pull": 0, "readability": 0, "platform_fit": 0, "ai_smell": 0 },
  "checks": [],
  "must_fix": [],
  "repair_hints": [],
  "ai_generated": true,
  "original": true,
  "image_usage": "资料图"
}
```

## 三、关键文件

| 文件 | 职责 |
| --- | --- |
| `ArticleAutoContent.java` | 五段式编排、结构闸、事实闸、修复循环、质量报告 |
| `ArticleQualityGate.java` | 确定性质量分、编辑分、AI 味硬闸、阻断项分级 |
| `ArticleAutoRunner.java` | 自动槽位、取证 60k、打包、沙箱/真实出口 |
| `NewsSourceFetcher.java` | 原站 HTML 抓取，新增 `maxCodePoints` 重载 |
| `ArticleBundleService.java` | 发布包与手机竖屏 HTML |
| `ArticleSandboxPublisher.java` | 三件套必选、质量报告可选、ZIP 条目上限 11 |
| `prompt/toutiao-article/plan.md` | 选题策划 |
| `prompt/toutiao-article/writing-style.md` | 写作风格与事实边界 |
| `prompt/toutiao-article/draft-contract.md` | 初稿 JSON 契约 |
| `prompt/toutiao-article/editorial-review.md` | 事实核验 + 质量评分 |
| `prompt/toutiao-article/article-repair.md` | 定向修复 |

## 四、验收口径

### 单测

```powershell
cd D:\zhoupei\heron
& 'D:\maven\apache-maven-3.9.11\bin\mvn.cmd' -pl ruoyi-modules/ruoyi-heron `
  "-Dtest=ArticleAutoContentTest,ArticleBundleServiceTest,ArticleSandboxPublisherTest,ArticleAutoRunnerTest" `
  -DfailIfNoTests=false test
```

覆盖：模型/正文闸、策划+初稿+双审正例、首段超长、逐段引文不锚定、数字无依据、选图越界、事实退稿、低质量触发修复后通过、质量报告可选、沙箱兼容。

### 真实预演

```powershell
& 'D:\maven\apache-maven-3.9.11\bin\mvn.cmd' -pl ruoyi-modules/ruoyi-heron `
  "-Dtest=ArticleLivePreviewTest" -DfailIfNoTests=false `
  "-Dheron.article.live=true" `
  "-Dheron.article.debug-dir=D:\zhoupei\heron\target\article-debug" `
  "-Dheron.article.out=D:\zhoupei\personal-ai-context\deliverables\article-preview-2026-12-04" test
```

真实预演只生成并校验冻结包，不调用 `ToutiaoArticleWorker`，即“停在发版到头条前”。

### 通过标准

- `quality-report.json` 的 `scores.pass=true`
- `article.md` 正文 800–1500 字、4–6 段、3–4 张图
- `article.html` 可在手机竖屏直接阅读
- ZIP 通过 `ArticleSandboxPublisher`

## 六、真实预演暴露并修掉的缺口

真实模型 + 真实热点跑通之前，单测和 Mock 发现不了下面这些问题：

1. **正文 HTML 被 12k 截断**：IT之家正文约 22–23k 字符，`fetchArticle(url, true)` 只取 12,000，尾部事实丢失。图文线改为 60,000，并保留默认 12,000 给其他调用方。
2. **空 `image_query` 被当成有效字段**：模型用 `"image_query": ""` 表示“这段不配图”，旧代码 `has("image_query")` 把空串当成有效值，报“检索词不合规”。改为空串/缺省/null 一律视为“不配图”。
3. **Openverse 的 Commons 原文件 URL 带跟踪参数**：`?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=original` 同时出现在索引和原页，旧校验只允许“索引无参数、原页有参数”，真实图片会被误判为版权不一致。改为两边都只允许这组固定参数。
4. **审稿引文是多句拼接**：模型把 5–8 句原文拼成一段 `quote`，虽然每句都在原文，但整段不连续，旧校验直接退稿。改为 `supportsQuote`：整段连续可过；否则逐句必须各自逐字有据。
5. **润色建议被当成发布阻断**：`must_fix` 里混入“断句太碎、可再补一句、重复”等建议，导致永远差一条。现在只有“原文没有、无依据、与原文不符、编造、数字/日期错误、引文无法定位”等阻断项才拦发布；其余进入 `repair_hints`。
6. **修复轮数不够**：真实文章经常在第 3 轮才把“可能限制写成不会发生”“一段塞两个数字”这类问题收紧；默认修复轮数从 2 提到 3。
7. **原图过大导致发布包失败**：Openverse 原图动辄 3–8 MB，旧上限 3 MB 直接拒绝，或把 ZIP 撑过 8 MiB。现在下载上限放宽到 12 MB，组装时统一压到最长边 1600 px、单图约 900 KB 以内，再写入 ZIP；手机预览也更快。
8. **Openverse 混入 WebP/SVG**：索引里标的是图片，实际文件不是 JPEG/PNG，下载后才在组装阶段炸掉。现在检索阶段就按原始文件扩展名过滤，只把可直接渲染的 JPEG/PNG 交给选题和组装。
9. **策划案引文不逐字**：模型会漏掉“来说”“为车主”这类字，导致整条自动线在第一步就被策划闸打回。现在新增 `plan-repair.md` 和 `ensurePlan`：只针对被打回的那条标题/引文做一次定向修复，不重写整份策划；题材本身不行仍然直接退稿。

## 七、已知边界

- 候选池没有 24 小时内可用项时，自动槽位会 `article_auto_empty_pool`；本次真实预演直接用一篇真实热点验证生产链，不等于自动槽位已恢复供料。
- Openverse 无 key 可用，但部分中文语义查询会无候选，需要英文具体名词或兜底词。
- 真实发头条仍需灰度 3 篇沙箱审核通过 + 逐源准入，不在本次范围。

## 八、第二轮补强（2026-12-04 下午）：从“能发”到“有人愿意看”

第一轮产物（特斯拉虚拟排队，综合 90 / A）事实扎实、结构合规，但读起来像评论专栏：通篇是公司和系统，没有一处写到读者；每段 150 字上下，没有扫读锚点；结尾只有提醒，没有给读者接话的入口；编辑评分八项全是 8，审稿模型没有区分度。

借鉴 Easel（账号画像）、wewrite（写作骨架 + 反方/边界）和“标题候选要有评分与失败标记”的做法后，做了以下改动，事实闸与发布闸不变：

1. **栏目画像** `prompt/toutiao-article/account-profile.md`：读者、口吻、红线、验证过有效的结构，作为策划和写稿两段系统提示词的共同前缀；`reader` / `angle` / `stakes` 是画像在单篇上的具体化。
2. **策划新增三个字段并由代码校验**：`skeleton`（热点解读 / 对比拆解 / 清单指南 / 痛点解法，`outline` 按骨架推进）、`counter`（读者最容易的误读，或这件事不意味着什么）、`ending_question`（读者能凭自己的经验回答的具体问句，禁止“你怎么看”）。标题要求前 16 字出现主体或数字，至少 2 条候选带数字。
3. **写作风格改为先讲怎么写**：首段两句 = 事实 + 利害（可用“你”）；每段第一句是结论、目标 90–180 字、最多两个数字；原文里出现过的车主、用户、玩家要进句子；至少一段落实 `counter`；末段 = 可执行提醒 + `ending_question` 原句。金句最多两处。
4. **初稿结构闸新增**：末段必须以 `ending_question` 收尾（空白归一、ASCII 问号兼容），缺了进入定向修复；修复提示同步写明 `counter` 与互动结尾要求。
5. **审稿加锚点**：9–10 / 8 / 7 / ≤6 分别对应同题材什么水平，要求各维度分数不全相同，新增 `weakest_paragraph` 与 `one_line_upgrade`；后者进入 `repair_hints`，不阻断发布。
6. **质量闸新增** `reader_stake`：正文是否写到“你 / 您”，权重 5。
7. **预览页扫读**：每段第一句加粗（仅 HTML；Markdown 仍是单一源，图注与来源行不加粗），对应头条正文的阅读习惯。

关键文件不变，新增 `account-profile.md`；`ArticleAutoContent.validatePlan` / `rejectDraftShape`、`ArticleQualityGate.evaluate`、`ArticleBundleService.emphasizeLeads` 承载上述校验与展示。

### 防卡死补丁（同日 review）

真实预演连续暴露“整篇报废而不是进修复循环”的点，逐个修掉：

- `hook_type` 这类无下游消费的标签越界：记 WARN 后忽略，不再拒绝整篇；修复提示词与结构修复消息补齐枚举值。
- 审稿引文下限：提示词 9 字 vs 代码 20 字不一致 → 统一为 12 字；审稿必须先数该段数字再挑引文，数字覆盖不了就判 `pass=false` 并指出段落。
- 搜图 `buildOffers` 移入修复循环：检索词无候选时给出“换成通用英文具体名词”的可执行问题；兜底检索改为题材词 → 截短检索词 → 泛词逐级尝试。
- 候选图按 dHash 预去重（≤6 位视为近似）并顺延下一张可读候选，避免到组包阶段才被去重闸拒绝。
- 组包阶段二次下载图源：`article_image_upstream` 重试一次（1.5s），版权/格式拒绝不重试。
- Openverse 标题/作者去掉夹带的 HTML，署名行不再出现 `<div class='fn'>`。
- 图注“资料图：”前缀由渲染层统一添加，成稿里剥掉模型写的前缀，避免“资料图：资料图：”。
- 正文出现“原文”计入确定性 AI 腔命中；写作与修复提示词明确禁止。
- 模块 POM 新增 `live` profile，输出改到 `target/live`：IDEA 自动编译会重写 `target/classes`，正在运行的预演会在中途 `NoClassDefFoundError`（上一轮 run 12 与本轮 run 16 均因此失败）。真实预演统一用 `mvn -pl ruoyi-modules/ruoyi-heron -Plive -Dtest=ArticleLivePreviewTest ...`。

### 验收

- 单元测试：`Article*Test` 10 个测试类全部通过（含新增的引文重试、首句加粗、图注前缀用例）。
- 真实预演（同一篇 IT之家 热点，deepseek-v4.1-flash，不调用头条出口）：三次过线，分别 90 / 85 / 85；过程中真实触发了结构修复、兜底检索、坏图顺延、下载重试。
- 最终产物：`personal-ai-context/deliverables/article-preview-2026-12-04-v3`（article.md / article.html / quality-report.json / article.zip / 图片）。
