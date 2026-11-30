# 抖音内容发布上线计划（2026-11-30）

> 目标：内容发布到抖音——人确认后由 `douyin-cli` 出口发布（手动模式），自动模式保持关闭。
> 首发在开发机/本地环境跑；生产环境不参与本轮（生产配置无 publish 段、默认 sandbox）。
> 依据：`DouyinCliPublishAdapter`、`NewsWorkServiceImpl.prepare/applyReceipt`、`heron-production.yml`、本地 `data/tools/social-auto-upload`（dreammis 上游）。

## 结论先行

- 发布链真正要动代码的只有两处：**P0 描述传参**（CC 署名合规），**P1 AI 自主声明**（平台合规）。标题 30 字截断**不用补闸**——新闻线写稿契约已强制 `title ≤15` code points（`NewsScriptContract.java:47`、`DatasetScriptContract.java:34`），30 字上限不会触发；创意线若沿用同一稿件 title 同样满足，若另行取标题再单独确认。
- 首发是运营动作，不是代码动作：一条已审核成片 + 有效 cookie + 人工点发布 + 人工补链接。
- 抖音草稿箱不接（2026-11-30 已拍板）：sau 的 `--draft` 只有视频号有。

## 一、要补的（按优先级）

| 优先级 | 缺什么 | 现状证据 | 怎么补 |
| --- | --- | --- | --- |
| **P0** | 描述 `--desc` 没传 | `DouyinCliPublishAdapter.command()` 只传 `--title`；`attributionDescription()` 已生成 CC 署名但出口丢弃；YouTube 出口是传的 | `command()` 加 `--desc`，更新单测；多行署名先归一（`keyboard.type` 对换行不可靠，实测确认） |
| **P0（运营）** | 端到端实发一条 | 目前没有真实抖音发布记录 | 见 §四 步骤 2 |
| **P1** | AI 自主声明 `--declaration` | CLI 支持、Heron 没传；AI 生成视频需声明 | 先 headed 实测拿页面选项原文 → 加配置项 + 传参 + 缺失时显式告警/拒绝 |
| **P1** | 话题/标签 `--tags` | CLI 支持；稿件模型无话题字段 | 内容层定话题来源（固定栏目话题或热点热词派生），适配器传参，写稿 prompt 产出 |
| **P2** | 封面 `--thumbnail`、合集 `--collection`、位置、商品 | CLI 支持，Heron 没接 | 首发不做，按效果再定 |
| 不做 | 标题 ≤30 闸 | 稿件契约强制 ≤15 字 | 不需要 |
| 不做 | cookie 预检 | cookie 失效时命令失败已带原因和退出码 | 首发人工守着；自动模式前再考虑 |
| 不做 | 抖音草稿 | sau 无 `--draft` | 不接 |

> **2026-11-30 落地**：P0 描述传参已完成（`--desc`，多行署名压单行）。P1 先以配置项落地：`heron.news.publish-declaration` → `--declaration`，`heron.news.publish-tags` → `--tags`（逗号分隔、不带 #，含空白直接拒绝）。按条话题（从稿件/热词派生）仍需内容层字段，暂不实现。
> 署名口径：CC_BY / CC_BY_SA 素材的署名是**素材入库时的 attribution 字段**，必须署原作者与来源；自有素材（OWNED）不需要署名。不能把外部素材改署自己。

## 二、发版（发布）需要什么

### 代码与构建
- P0 改动合入并至少目标模块编译通过；整体构建 `mvn -pl ruoyi-admin -am package`。
- 若首发是**创意成片**：先把工作区 8 个未提交文件收口（跑测试、提交），否则构建不含最新的分镜契约、字幕阅读时长、拍点对齐与提示词改动。

### 运行环境（本地/开发机）
- Node ≥22，且 `cd data/tools && npm ci`（渲染依赖，`node_modules` 不进仓库）。
- sau：`data/tools/social-auto-upload/.venv/Scripts/sau.exe`（`conf.py` 从 `conf.example.py` 复制）。
- 配置已是现状：`publish-adapter: douyin-cli`、`publish-command` 指向 sau.exe、`publish-account: heron`、`publish-timeout-seconds: 240`（`application-dev.yml:403-409`）。

### 账号
- cookie 有效：`sau douyin login --account heron`（扫码）→ `sau douyin check --account heron` 输出 `valid`。
- 确认 heron 就是要发布的抖音号。

### 内容闸（代码已强制）
- 版本 `review_status=approved`，review 指纹与成片一致（`applyReceipt` 校验）。
- 稿件 `title ≤15`（写稿契约强制）。
- 创意线：`mediaPublishEligible` = BGM `publishCleared()`（catalog 有 source/license 且 `useScope=preview+publish`）且无音效铺底（`NewsDeliveryOrchestrator:527`）。

### 发布动作与回执
- 手动模式：库存/版本页点「发布」→ `confirmForAuto` → 适配器执行；`auto-enabled` / `auto-confirm-enabled` 保持 `false`。
- 回执：`publish_source=douyin-cli`、`publish_url` 留空、attempt=`submitted`；界面「已提交，待补链接」。
- 人工从抖音后台复制作品链接 → `POST /heron/newsWork/{id}/versions/{versionId}/publish-url` 回填。

### 不在本轮
- 生产直发：生产 profile 没有 publish 段（默认 sandbox），WSL 内无 sau/Chromium/cookie；要生产直发需另做 WSL 部署与扫码登录。

## 三、用户侧还差什么（运营准备）

1. 扫码登录抖音账号 heron 一次，`check` 为 valid。
2. 挑一条已审核成片做首发（标题 ≤15 字，审核 approved）。
3. 确认 AI 自主声明选项原文（需要一次 headed 实测看页面）。
4. 定话题口径：固定话题名单（如栏目名），还是每条生成；描述要不要栏目导语。
5. 抖音后台能正常登录，能处理验证码/风控。
6. 发布后人工补链接。
7. 创意线若发：确认 `catalog.json` 的配乐 source/license/useScope 已填，否则只能试听。

## 四、执行顺序

1. **P0**：描述传参（代码 + 单测 + 构建）。
2. **首发实测**：`sau douyin check` → 手动发 1 条 → 观察上传/表单/声明/超时 → 抖音后台核对 → 回填链接。
3. **P1**：按实测页面补 AI 声明（配置化）；话题接入（内容层 + 适配器）。
4. **稳定观察**：连发 3 条看风控与稳定性，再决定是否开自动槽位。

## 五、风险与已知限制

- 浏览器自动化可能触发抖音风控/验证码；sau 有处理逻辑，但首发人工守着，无人值守另议。
- 描述换行与长度：`keyboard.type` 对换行不可靠，页面描述上限未核实；必要时把署名归一成单行，URL 是否被平台限制需实测。
- sau 是 gitignored 的第三方 clone，DOM 脆弱；升级或抖音改版会断，升级前重跑一次验收。
- 发布命令超时 240s；真实上传 + 表单耗时可能逼近上限，首发记录实际耗时再调。
