# 热点图文线：自动产出与头条出口

## 默认状态

自动槽位和真实发布都关闭。打开应用不会登录头条、产生草稿或发布。运行环境必须已经有经平台许可的创作账号、独立浏览器 profile、有效登录，以及已确认的下架权限；不要用个人浏览器主 profile，也不要将会话或发布配置提交到仓库。验证码与安全校验只由账号操作人处理，不做规避。

## 自动生产

复用已有的新闻源采集与候选池。开始自动前先启用采集，并逐源启用其 `auto` 字段。图文调度不修改视频线的认领、在制或发布字段。只取近 24 小时、未认领、未发布、无在途的真实可取正文候选；只作线索的热榜摘要不写成稿，不跨源抓正文。候选同主题去重，不同槽位不会补发同一条；相邻槽位不连续选同一个来源域名。空池跳过。

自动写稿仅用深度求索白名单模型 `deepseek/deepseek-v4.1-flash`。默认只接科技、生活、通识类，排除政社、事故、投资建议、医疗等；模型写稿和审核分两次调用，审核须提供可在原文匹配的证据。模型评审不是独立事实认证。选图先匹配相关候选，仍经过既有源站许可、指纹去重、图片格式和图文组装闸；缺图、许可不明或声明不确定时不放行。人工审稿和自动审核结论分开存，模型不会冒充人工批准。

配置示例（示例来源 ID 不是默认值）：

```yaml
heron:
  news:
    auto:
      enabled: false
      cron: "0 0 11,17 * * *"
      account: my-creator
      owner-id: 1
      image-provider: pixabay
      image-provider-fallback: openverse
      sources:
        123: "article .article-content"
      live-enabled: false
      live-sources: []
      # browser-profile-config: /private/path/my-creator.json
```

`cron` 按 Asia/Shanghai 解释；槽位账本按 UTC 分钟唯一，每槽最多一篇。`sources` 配的是原站正文选择器，请用该来源的真实正文样例核实，不用 `body` 选整站导航。`image-provider: pixabay` 需另给 `PIXABAY_API_KEY`；Pixabay API 需经 TUN/代理出口（且覆盖 WSL），直连会被 Cloudflare 403；`image-provider-fallback` 为空表示不兜底，`pexels` 需 `PEXELS_API_KEY`。新 [Flyway 迁移](../../ruoyi-admin/src/main/resources/db/migration/V20261203170000004__article_automatic_run.sql) 创建自动槽位账本；应用启动时由 Flyway 执行，不手工应用。

## 真实出口的开通条件

1. 先为各来源生成沙箱样本，从 `GET /heron/articleAuto/runs/{id}/bundle` 下载本次冻结包，在图文版本接口用对应稿件指纹审过至少 **3 篇**；只计同账号、同来源、最近 30 条成功沙箱槽位中的 `sandbox_approved` 版本。灰度之外的日常自动槽位不再逐篇等待人工。
2. 核实平台允许该账号使用此发布方式并完成正常登录；确认能从账号的作品管理页下架。真实出口要求单独的 `live-enabled` 和逐源 `live-sources`，没有许可、未确认可下架或没有浏览器配置，不能运行真实发布。不将配置字段当成平台已授予资格的证明。
3. 在 `data/tools/toutiao` 安装锁定的 Playwright 依赖和 Chromium。账号配置 JSON 与浏览器目录都必须放在仓库之外；配置文件和 profile 由运行账号私有访问。不要用下例占位选择器直接打开真实出口。以账号当前页面核对选择器、账号身份、待审/发布状态和可下架入口后再填配置。

账号配置字段：`account`、`approved`、`takedownVerified`、`authorizationRef`、`expectedIdentity`、`profileDir`、`editorUrl`、`manageUrl`、`publishedStatus`、`submittedStatuses` 和 `selectors`。`editorUrl`、`manageUrl` 只接受 `https://mp.toutiao.com`；核验的公开链接只接受 `https://www.toutiao.com/article/<id>/`。

| `selectors` | 应对应的真实可见元素或上传控件 |
| --- | --- |
| `identity`, `challenge` | 用于核对目标账号的身份字段；登录/验证码/安全校验提示 |
| `title`, `editor` | 标题 input、正文 contenteditable 根节点 |
| `inlineFile`, `coverFile`, `coverReady` | 正文图片和封面上传 input、封面已上传的可见信号 |
| `originalDeclaration`, `adPlacement` | 声明原创、投放广告的可勾选控件；发布前 worker 自动勾选（不操作 AI 标识） |
| `submit`, `accepted` | 真正提交按钮、提交受理后的可见信号 |
| `resultsReady`, `row`, `rowTitle`, `rowStatus`, `rowLink` | 作品列表加载完成标记、每条作品行、行内标题/状态/公开链接 |

`adPlacement` / `originalDeclaration` 配法（与现有 `title`、`coverFile` 相同）：在账号已登录的 **文章创作页**（`editorUrl`）用 Chrome 检查「投放广告」「声明原创」对应 **可 `check()` 的 checkbox 或 switch**；Playwright 选择器写入 profile 的 `selectors` 对象，例如 `"adPlacement": "label:has-text('投放广告') >> input[type=checkbox]"` 或 `"input[type=checkbox][name='…']"`（以页面真实 DOM 为准，优先稳定属性，避免纯动态 class）。两项须与 worker 填完封面后同屏可见；若开关在侧栏需先滚动，选能直接 `locator(...).check()` 的那一个。旧 profile 若仍含 `aiDeclaration` 可保留，worker 已不再读取；缺 `adPlacement` 会导致启动时报 `publisher profile is not approved or complete`。

worker 不覆盖已有编辑器内容。校验账号、正文、封面、插图位置和出处链接都保留后才点击一次。账号环境需要安全校验时停止，交由人工；无明确公开链接或点击后无法确认结果时绝不重试。`submitted` 表示平台已受理，`published` 表示管理页已确认且取得受信任公开链接，`unknown` 表示未核实。下次自动槽位可只读核对同一未决记录，不提交新文章。`GET /heron/articleAuto/runs` 可查状态；若运营者已在管理页确认未发表且结束执行，`POST /heron/articleAuto/runs/{id}/resolve-not-published` 用 `{ "bundleSha256":"…", "confirmed":true, "reason":"…" }` 释放账号保护，原槽位和候选保持去重。紧急停发可在私有账号配置将 `approved` 设为 `false`（worker 点击前重读），或关闭自动开关并重启；已点击的尝试仍须核对。已发布内容在头条作品管理页人工下架，不由任务自动删除。

## 验证范围

Node 状态机和 Chromium 测试使用被 Playwright 拦截的本地页面夹具，不访问真实账号，测试回执不证明平台当前 DOM 已适配。设置 `HERON_TEST_CHROMIUM` 指向本机 Chrome 后运行 `node --test data/tools/toutiao/publish.test.mjs data/tools/toutiao/publish.browser.test.mjs`。Java 写稿、配图和发布均可用替身验证，没有调用真实模型或真实发布。真实联调、账号许可和实际发布需要分别验证。
