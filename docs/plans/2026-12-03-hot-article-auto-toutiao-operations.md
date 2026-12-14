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

## WSL 生产部署

- `server1` 保留镜像名 `heron:prod`。头条生产构建仍用 `ruoyi-admin/Dockerfile`，加 `--build-arg RUNTIME=toutiao`，在同一镜像内装入锁定版本的 Playwright 和 Chromium；不带该参数时仍是原 Java 镜像。
- 文章线生产配置在 [application-prod.yml](../../ruoyi-admin/src/main/resources/application-prod.yml) 的 `heron.news.auto` / `heron.publish.toutiao`；当前是北京时间 11:00、17:00 两个启动槽，少数派和爱范儿的正文选择器取自各自 RSS 文章。出网用 Openverse；WSL 到 Pixabay 的代理未验证可用。
- `/docker/server1/toutiao` 是仓库外的私有目录（`0700`），容器内挂为 `/var/lib/toutiao`。账号模板在 [ruoyi-admin/src/main/resources/toutiao/toutiao-account.example.json](../../ruoyi-admin/src/main/resources/toutiao/toutiao-account.example.json)，镜像内为 `/heron/server/toutiao-account.example.json`；复制为 `account.json`（`0600`）后填身份、授权和选择器，其 `profileDir: profile` 对应同目录下的浏览器数据。模板未授权，不包含真实登录态。
- 仅产稿进沙箱设 `HERON_TOUTIAO_AUTO_ENABLED=true`，两个 `*_LIVE_ENABLED` 都保持 `false`；手动和自动真实提交分别有独立开关。真实开通前需核对来源的「允许自动产出」、模型网关的作者和审稿型号、独立审稿结果及逐源灰度。不要因为只核对了登录就开真实出口。

在仓库根目录产出经核验的生产 JAR 后构建；worker 文件由 Maven 自动复制到 `ruoyi-admin/target/toutiao`：

```bash
mvn -pl ruoyi-admin -am package
docker build -t heron:prod -f ruoyi-admin/Dockerfile ruoyi-admin
```

账号操作人首次登录或登录失效时，在有 WSLg 的 WSL 终端使用同一浏览器版本和持久化目录；不要在发布任务占用 profile 时执行：

```bash
docker run --rm --pull=never -e DISPLAY -v /tmp/.X11-unix:/tmp/.X11-unix -v /docker/server1/toutiao:/var/lib/toutiao --entrypoint node heron:prod data/tools/toutiao/node_modules/playwright/cli.js open --user-data-dir=/var/lib/toutiao/profile https://mp.toutiao.com/
```

在官方页面完成登录和身份核对，关闭窗口让浏览器保存会话。账号授权、可下架、管理页状态及选择器仍按下节核对。此命令不传密码、不调用发布 worker。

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
