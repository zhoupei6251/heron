# 热点图文线（今日头条）设计（2026-12-03）

> 状态：已与用户逐节确认（定位 / 发布 / 数据模型 / 闸与测试）。
> 目标：新开一条最薄的「热点图文」产线——热点选题、AI 写稿配图、自动发头条号文章，用于获取头条流量。
> 与 Vibe 视频线并列的第二条产品线；不改变 Vibe 既有 `kind` 语义。
> 依据：`docs/reference/root/gpt_4.md`（Image Intelligence Pipeline 与头条发布调研）、`docs/plans/2026-10-29-heron-business-spec.md`（发布闸与 §3.10 自动模式）。

## 一、产线定位

- 对外产出：**头条号文章**（标题 + 正文 + 封面 + 段落配图），不是微头条（后置）。
- 与 Vibe 区别：Vibe 是知识视频（一条产品线）；本线是热点图文（流量导向），独立产线、共享骨架。
- 命名避坑：`kind=article` 在 Vibe 中已表示「文稿证据」，本线不复用该 `kind`，改用独立 `biz_type`（`toutiao_article`）。

## 二、端到端数据流

```
热榜候选(复用现有采集+去重闸) → 图文写稿(LLM) → 视觉策划(每段需要什么图)
  → 搜图下载(Pexels/Openverse) → 版权闸+去重 → 排版成稿 → 内容审 → 头条发布(自动)
```

- 复用：热榜采集、候选去重、任务队列、publish attempt、回执、MinIO、模型基建。
- 新建：图文写稿契约、图片资产管线、头条发布适配器。

## 三、图片管线（v1 裁剪版）

遵循 gpt_4.md 的「视觉策划 → 多源搜索 → 筛选审核 → 资产库 → 编排」骨架，但 v1 只落最小面：

| 模块 | v1 实现 | 后置项 |
| --- | --- | --- |
| 视觉策划 | LLM 读正文，逐段决定图种与检索词 | — |
| 图源 | **Pexels API + Openverse API**（Java 直调 HTTP） | SearXNG/DDGS（搜图中枢）、Wikimedia、头条官方图库 |
| 相关性筛选 | 现有 LLM 打分（候选图描述 vs 段落） | Chinese-CLIP 独立 Python 服务 |
| 去重 | PHash | imagededup CNN 相似度 |
| 动态网页抓图 | 不做 | Crawlee / gallery-dl |
| 原创图种 | v1.1：数据图表/信息图（diagram-design 类，Node 渲染） | — |
| 存储 | MinIO（沿用） | imgproxy 处理（按需） |

裁剪理由：先端到端跑通；按「缺图率」指标再决定补哪个搜索面，避免 v1 同时维护两个搜索面和模型服务。

## 四、发布架构（自建 Publisher）

头条对个人号无公开发布 API（官方 RSS「内容源接入」仅限媒体/机构类账号），必须浏览器自动化。

- **Java 侧**：`ToutiaoPublishAdapter implements IPublishAdapter`，与 `DouyinCliPublishAdapter` 同模式——payload（标题/正文/图目录/封面/声明标志）写临时 JSON，调 worker，解析回执 JSON。
- **Browser Worker**：`data/tools/toutiao/publish.mjs`（Node + Playwright，与渲染工具同住）。持久化 Chromium profile（`data/tools/.sessions/toutiao/`），首次扫码一次。流程：登录检测 → mp.toutiao.com 发布页 → 填标题/正文（ProseMirror）→ 传正文图与封面 → 设 AI 声明 → 发布 → 验证拿文章 ID + URL。每阶段失败留截图、日志、`failed_stage`。
- **状态机映射到现有 publish attempt**：
  - `SUBMITTING → submitted`
  - `PUBLISHED → submitted + publish_url`（真实文章链接直接入库，无需人工回填）
  - `NEED_REAUTH → failed(reason=需扫码重认证)`，界面提示
  - `UNKNOWN → 保持 submitted`，走已有 resolve 接口人工核验后再定（对齐业务规格「回执丢失先查外部状态再决定重发」）
- **串行与隔离**：单账号同一时刻只跑一条（槽位幂等 + profile 锁），并发发布直接拒绝。
- LLM 只负责内容生产与判断；发布是确定性 Java 业务流。

## 五、数据模型

- 复用四件套：热榜候选与去重闸、任务队列、publish attempt、回执；发布闸语义不变（approved → 确认 → 发布 → 回执）。
- 新增 `heron_image_asset` 图片资产表：`source_url / source_page_url / provider / creator / license_type / license_url / attribution_text / sha256 / phash / width / height / permission_evidence` + MinIO object key。入文前必须过版权闸。
- 新增图文工作单 + 版本：标题、正文段落、每段配图引用（图注 + 来源）、封面；版本冻结构成发布快照，与视频 version 同模式。
- 业务规格 / CLAUDE.md 中「只有 Vibe 一条产品线」需同步改为双线。

## 六、闸门与错误处理

每个失败必须能回答：哪条闸 + 哪段输入 + 为什么拒。

1. **选题闸**：热榜候选过滤时政/社会敏感类（个人号 + AI 写社会新闻双重风险）；v1 只放科技/财经/生活/知识类热点，白黑名单落配置。
2. **版权闸**：license 白名单（CC0、CC BY、Pexels License 等）；NC/ND 拒收或转人工；署名串自动生成随图注落文；未知授权永不进自动队列。
3. **内容闸**：LLM 自审（数字/事实只能来自源文）；契约（标题 ≤30 字、正文 800–1500 字、3–6 图）；发布 worker 自动勾选声明原创与投放广告（账号 profile 须配置 `originalDeclaration`、`adPlacement` 选择器，不自动勾 AI 标识）。
4. **发布闸**：复用 approved 版本 + 确认模型；开自动后槽位幂等键，失败不跨槽位补发。

错误处理：

- 搜不到合规图 → 宁缺毋滥，段落可无图；记「缺图率」。
- Worker 三分类：`NEED_REAUTH` / `FAILED`（带 failed_stage + 截图）/ `UNKNOWN`（先核验再决定，绝不直接重发）。
- Pexels/Openverse 限流或超时 → 重试一次再显式失败，不静默降级。
- 验证码/安全校验 → 只交人工重认证，不做规避。

## 七、测试

- 单元：版权闸白名单与署名串、契约校验、payload 组装、receipt 解析（各状态 mock JSON）。
- 集成：worker `--dry-run`（打开发布页、填好内容与图、截图，但不点发布），避免污染真账号。
- 端到端：人工守一次 headed 发布，验证回执含真实文章 URL，再开灰度自动。
- 自动模式 §3.10：逐源开启、灰度准入、可下架、槽位幂等；灰度期人确认，连续 N 篇稳定后开槽位。

## 八、开放项（落地前需用户定）

1. 每天发几条、什么时段（槽位设计）。
2. 头条号扫码登录一次；确认账号主体。
3. 选题白/黑名单口径（时政社会类是否绝对排除）。
4. Pexels / Openverse 免费 API key 申请。

## 九、参考项目与许可

| 项目 | 用途 | 许可注意 |
| --- | --- | --- |
| searxng/searxng | 搜图中枢（后置） | AGPL-3.0，自托管 |
| WordPress/openverse | 开放授权图源（v1） | API 匿名可用，注意频率限制 |
| Pexels | 通用摄影图库（v1） | 遵守展示与署名要求 |
| deedy5/ddgs | 轻量搜图备选（后置） | — |
| idealo/imagededup | 去重参考（v1 用 PHash） | — |
| wechatsync/Wechatsync | 多平台发布架构参考 | **GPL-3.0：只看架构，不复用代码** |
| axdlee/toutiao-publish | 头条发布步骤参考（MIT） | 仅研究流程 |
| jslijb/toutiao_agent | Playwright 全流程参考 | 仅研究流程 |
| xc-2000/toutiao-auto-publisher | 头条内部协议读物 | 不进生产依赖，不规避安全校验 |

## 十、风险

- 头条发布页改版 / 风控验证码会打断 worker；sau 同款脆弱性，升级或改版后须重跑 dry-run 验收。
- Playwright/Chromium 新增安装步骤（`npm ci` + 浏览器安装），CI 与生产部署需同步。
- 图片版权闸必须前置：一旦未知授权图混入自动发布，下架成本高。
- 头条文章编辑器（ProseMirror）注入对换行/富文本处理需实测确认。
