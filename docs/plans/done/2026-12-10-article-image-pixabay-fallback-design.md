# 图文图源：Pixabay 主源 + Openverse 按 query 兜底

- 日期：2026-12-10
- 状态：已实现并通过真实 key 验收；全量测试通过，最终 heron.jar 已重新打包（2026-12-10）
- 范围：`ruoyi-modules/ruoyi-heron` 的图文线（`org.dromara.heron.content.article`）与图文自动线配置
- 目标：降低「某段检索词无候选就整篇退修」的缺图失败率；新增 Pixabay 主源，并按 query 自动回退 Openverse
- 非目标：多源候选合并、垂直图源（Smithsonian / Met / NASA）、Unsplash、SearXNG/DDGS、放开中文检索词、调整版权白名单

## 一、现状

图文线已经有两个图源：

- `openverse`：只查 `source=wikimedia`、`license=by,cc0`，下载前回查 Wikimedia Commons 原页与许可（[ArticleImageSources.java:56](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ArticleImageSources.java:56)）。零 key，但覆盖面实际是 Commons 的 CC0/CC BY。
- `pexels`：Pexels API，需 `PEXELS_API_KEY`，按图片 ID 回查摄影师、原页和文件身份。
- 自动线每次运行只用一个 provider（`heron.news.auto.image-provider`，默认 `openverse`，[ArticleAutoProperties.java:18](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/config/properties/ArticleAutoProperties.java:18)）。
- 缺图的硬闸：一段的检索词链全部无候选时，`buildOffers` 抛 `article_auto_image_missing`（[ArticleAutoContent.java:1689](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ArticleAutoContent.java:1689)），整篇进入修复或失败，而不是「这段没图、别段补上」。
- `IMAGE_QUERY` 只允许小写 ASCII（[ArticleAutoContent.java:88](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ArticleAutoContent.java:88)），当前无法直接用中文检索词。

Pixabay 的公开 API 允许按英文检索，免费 key，默认 100 请求/分钟；库比 Commons 大，通用检索词的命中率更高。它的许可模型是整站单一的 Content License，因此可以按 provider 固定许可类型，和 Pexels 的处理方式一致。

## 二、决策

1. 新增 **Pixabay** 作为第三个 provider，并作为自动线主源。
2. 主源对某个 query 无候选或瞬时上游失败时，按 **同一个 query** 回退 Openverse；第一家有结果就停，不合并多源候选。
3. 配置错误（缺 key、非法参数/查询、版权错）不兜底，直接失败。
4. provider 链用已有 `provider` 字符串承载：`pixabay,openverse`。不新增 run 输入字段。
5. 手动 `/{id}/image-search` 接口仍只接单源；链只用于自动线和运行输入。
6. Pexels 保留为可切换 provider，不进入默认链。

## 三、Provider 链与配置

### 配置

```yaml
heron:
  news:
    auto:
      image-provider: pixabay
      image-provider-fallback: openverse
```

新增环境变量或属性：

```text
PIXABAY_API_KEY=...
# 或 heron.article.pixabay-api-key
```

`ArticleAutoProperties` 增加 `imageProviderFallback`（默认空），并提供 `imageProviderChain()`：fallback 为空时返回主源，否则返回 `主源,fallback`。`ArticleAutoRunner` 中取 `getImageProvider()` 的三个点改用它：

- 旧写稿入口 `content.generate(...)`
- `dispatchTopic(...)` 的 V3 自动 Run
- `dispatchShadow(...)` 的冻结输入

代码默认的 `imageProvider` 仍是 `openverse`，只有显式配置了链的环境才切到 Pixabay。这样未配置 key 的环境不会被默认值带崩。

### 链的解析

`buildOffers` 在检索前解析 `provider` 字符串：

- 按逗号切分，trim、转小写、去重。
- 每项必须是 `openverse` / `pexels` / `pixabay`；未知项抛 `article_image_input`（`图源链只支持 ...`）。
- 单值按只有一项的链处理，旧行为不变。
- 空值仍按现状报错，不新增默认 provider。

手动 `image-search` 仍调用 `ArticleImageSources.search(provider, query)`；如果客户端传入带逗号的链，`search` 会按未知 provider 拒绝。这是有意的：候选预览仍按单源展示。

## 四、Pixabay 适配器

### 搜索

```text
GET https://pixabay.com/api/?key=<key>&q=<encoded>&image_type=photo&safesearch=true&per_page=12
```

- `q` 最多 100 字符；超出时抛 `article_image_input`。当前 `IMAGE_QUERY` 上限 79，自动线不会触发。
- 只取照片（`image_type=photo`），不收 illustration/vector，保持 JPEG/PNG 的可渲染约束。
- `safesearch=true`，与现有内容闸一致。
- 每页 12 条，对应现有 `SEARCH_LIMIT`。

候选映射：

- `id`：数字型，校验后作为 `Candidate.id`。
- `tags`：作为 `Candidate.title`，供相关性闸和审稿模型使用。
- `user`：作为 `Candidate.creator`。
- 许可固定为 `PIXABAY`，原页是 `pageURL`。

### 单图回查与下载

Pixabay 没有独立的 `GET /photos/{id}`，但同一个搜索端点支持 `id` 参数按 ID 回查：

```text
GET https://pixabay.com/api/?key=<key>&id=<id>
```

- 响应 `hits` 必须只有一条，且 `id` 与请求一致。
- `pageURL` 必须是 `https://pixabay.com/...`，路径末尾是 `-<id>/`；具体前缀（`/photos/` 或历史 `/en/`）以真实响应为准。
- `user` 非空；用户主页按 `https://pixabay.com/users/<user>-<user_id>/` 校验，至少要求主机和末尾 `user_id` 一致。
- `largeImageURL` 只接受真实响应里的文件主机；文档示例是 `https://pixabay.com/get/<token>_1280.jpg`，现网可能是 CDN 主机，实现前先抓一次样例。
- 下载请求不带 API key；key 只出现在 API URL，不能进入图片主机。
- 只接受 `image/jpeg` / `image/png`，沿用 `download` 的媒体类型闸。

许可与署名：

- `licenseUrl`：`https://pixabay.com/service/license-summary/`。
- `credit`：`user`；`creatorUrl`：上面的用户主页。
- Pixabay 不要求逐图署名，但本链路仍保留 `attribution_text`，与既有 `assets.json` 结构一致。
- API 条款要求在搜索结果出现的地方标注 Pixabay；发布侧已有「图片来源 Pixabay」。后台目前没有候选 UI，将来加 UI 时必须显示「搜索由 Pixabay 提供」。

### 版本与缓存

- `ArticleImageSources.VERSION` 从 `article-image-sources/3` 升到 `article-image-sources/4`。
- key 只送给 `pixabay.com` API；下载主机白名单独立校验。

## 五、兜底算法

`buildOffers` 保持现有结构，只在内层增加 provider 链：

```text
providers = split(provider)
for query in [原词 + fallbackQueries]:
    for p in providers:
        try:
            results = images.search(p, query)
        catch article_image_upstream:
            log warn; lastUpstream = e; continue
        if results 非空:
            去重加入 found，最多 OFFER_LIMIT 条
            break inner provider loop
        else:
            log info; continue
    if found.size() >= MIN_OFFERS: break
if found 为空:
    if lastUpstream != null: throw lastUpstream
    throw denied("article_auto_image_missing", ...)
```

语义：

- 同一个 query 只采用第一个有结果的 provider，不合并多源结果。
- `MIN_OFFERS` / `OFFER_LIMIT`、相关性闸 `relevantCandidates` 不变。
- 回退只发生在「该 query 无候选」或 `article_image_upstream`。
- `article_pixabay_not_configured` / `article_pexels_not_configured`（缺 key）、`article_image_input`（参数/查询不合法）、`article_image_license`（版权错）直接上抛，不兜底。
- 全链都空：沿用 `article_auto_image_missing`，交回修复循环让写稿模型换词。
- 全链都上游失败：沿用 `article_image_upstream`。
- 每次回退打一行日志：`paragraph / query / from / to / reason`。

## 六、发布链与文案

### 授权状态

[ArticleAutoContent.java:1950](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ArticleAutoContent.java:1950) 的 `rightsStatus` 增加 `PIXABAY`，映射到 `LICENSED`。漏掉这一步，Pixabay 图会在发布准入被判 `UNKNOWN`，整篇卡住。

### 头条发布

[ToutiaoArticleWorker.java:74](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ToutiaoArticleWorker.java:74) 现在把 `provider=pexels` 当作 stock，并写死「图片来源 Pexels / 图片原页 Wikimedia Commons」。需要：

- `stock` 覆盖 `pexels` 和 `pixabay`。
- 来源链接文案按 provider 显示名：Pexels / Pixabay / Wikimedia Commons。
- 创建者链接文案：Pexels 用「摄影师」，Pixabay 用「作者」。

### Markdown 导出

[ArticleMarkdown.java:55](../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/ArticleMarkdown.java:55) 的两值三元改成 provider 显示名映射，否则 Pixabay 会被导出成「来源 Wikimedia Commons」。

建议在 `ArticleImageSources` 增加一个小的 `sourceLabel(provider)`，返回 `Pexels` / `Pixabay` / `Wikimedia Commons`，供上述两处共用，避免文案分叉。

## 七、缓存与兼容

- visual 阶段的 `inputHash` / `configHash` 已经包含 `provider` 和 `ArticleImageSources.VERSION`；换链或升级版本都会让旧缓存失效。
- audit 阶段的 `inputHash` 目前没有 provider；审核修复改动 `image_query` 时会重新搜图，同一个 visual 产物在不同链下可能产出不同选图。把 `input.path("provider")` 补进 audit 的 `inputHash`。
- 历史冻结包里的候选 provider 是单值（`openverse` / `pexels`），`load` 仍按单值工作；不需要数据迁移。
- 手动 `image-search` 和旧写稿入口传入单值 provider 时，按只有一项的链处理，行为不变。

## 八、错误处理

| 情况 | 行为 | 错误码 |
| --- | --- | --- |
| 主源对该 query 无候选 | 回退下一 provider，记 `reason=empty` | — |
| 主源对该 query 429/超时/非 200 | 回退下一 provider，记 `reason=upstream` | — |
| 全链无候选 | 交回修复循环换词 | `article_auto_image_missing` |
| 全链上游失败 | 显式失败，不静默降级 | `article_image_upstream` |
| Pixabay key 未配 | 直接失败，不切 Openverse | `article_pixabay_not_configured` |
| query 超过 Pixabay 100 字符 | 直接失败 | `article_image_input` |
| 下载前授权/文件身份不一致 | 直接失败，不重试 | `article_image_license` |

原则不变：每个失败都能回答「哪条闸 + 哪段输入 + 为什么拒」。

## 九、测试与验收

### 单测

`ArticleImageSourcesTest`：

- 搜索：主机 `pixabay.com`、路径 `/api/`，`key` / `q` 参数齐全且 `q` 被 URL 编码，`image_type=photo`、`safesearch=true`、`per_page=12`；候选映射为 `id / tags→title / user→creator / PIXABAY / pageURL`。
- `id` 回查：请求带 `id`，`hits` 单条且 ID 一致；拒绝 pageURL 主机/路径/ID 不一致、用户主页不一致、文件主机不在白名单。
- 下载：请求里不带 API key；只收 JPEG/PNG；非 200、超限、坏编码仍走 `article_image_upstream`。
- 缺 key → 503 `article_pixabay_not_configured`；`q` 超过 100 → 400。

`ArticleAutoContentTest`：

- 主源空 → 兜底被调用并采用；主源上游失败 → 兜底；两源都空 → `article_auto_image_missing`；主源缺 key → 不调用兜底，直接 503。
- 链解析：未知 provider → 400；重复项去重；顺序保持；单值仍按旧行为。
- `PIXABAY → LICENSED`；`MIN_OFFERS` / `OFFER_LIMIT` 逻辑不变。

文案与缓存：

- `ArticleMarkdownTest` 断言「来源 Pixabay」。
- Toutiao 文案断言 `stock=true`、来源「图片来源 Pixabay」、创建者「作者」、许可「PIXABAY」。
- visual / audit 的 `inputHash` 含链，换链时缓存失效。

### 真实验收（本机 dev）

1. 用免费 key 抓一次 search 和 id 响应，确证 `pageURL` / `largeImageURL` 的真实主机与路径，再写死常量。
2. 跑一篇真实 V3（provider `pixabay,openverse`），看 visual artifact 的每段候选、provider 分布和回退日志。
3. 打开 ZIP 的 `assets.json`：`provider=pixabay`、`license=PIXABAY`、`license_url`、`permission_evidence`、`attribution_text` 与图片文件一一对应；Toutiao payload 链接文案正确。
4. 沙箱/发布准入：rights=LICENSED 放行；空 key 时明确 503，不静默切 Openverse。
5. 先跑目标模块测试，再跑 `mvn -pl ruoyi-admin -am package`。

## 十、风险与开放项

- 2026-12-10 已用真实 key 验证（经 TUN 代理）：search 200，`pageURL` 为 `https://pixabay.com/photos/<slug>-<id>/`，`largeImageURL` 为 `https://pixabay.com/get/<token>_1280.jpg`，适配器正则与主机白名单匹配；`id` 回查 200，`hits` 单条且 ID 一致。
- 直连 Pixabay API 在当前网络与 WSL 都会被 Cloudflare 403 挑战（`Cf-Mitigated: challenge`）；生产出口必须走 TUN/代理且覆盖 WSL，否则 Pixabay 主源会一直回退 Openverse。
- `largeImageURL` 的 `/get/` token 在 search 和 id 回查之间会变化；现有流程在下载前按 ID 回查，拿到的是新鲜 URL。
- Pixabay 用户主页 HTML 仍可能被 Cloudflare 挑战，不影响 API 与文章里的作者链接。
- Openverse 匿名限流的精确数值未知；按 query 回退会增加调用，需在日志观察回退频率和 429。
- Pixabay 的「搜索结果出现处标注 Pixabay」是 API 条款；后台候选 UI 落地时要补展示。
- Pixabay 没有逐图许可字段，许可按整站 Content License 固定；这与 Pexels 的 provider 级许可同类，版权闸不放松。
- Pexels 保留为可切换 provider，不进入默认链。

## 十一、改动清单

| 文件 | 改动 |
| --- | --- |
| `ArticleImageSources.java` | 新增 `pixabay` 搜索/回查/下载分支；`PIXABAY` 许可与许可页；key 配置；`VERSION` 升 4；`sourceLabel` |
| `ArticleAutoContent.java` | `buildOffers` 解析 provider 链并按 query 回退；`rightsStatus` 加 `PIXABAY` |
| `ArticleAutoProperties.java` | 新增 `imageProviderFallback` 与 `imageProviderChain()` |
| `ArticleAutoRunner.java` | 旧写稿、V3 自动 Run、SHADOW 冻结输入改用链 |
| `ArticleV3StageService.java` | audit 的 `inputHash` 补 provider |
| `ToutiaoArticleWorker.java` | stock 覆盖 Pixabay；来源/创建者文案 |
| `ArticleMarkdown.java` | 来源文案改 provider 显示名 |
| `ArticleImageSourcesTest.java` | Pixabay 搜索/回查/下载/缺 key/超长 query |
| `ArticleAutoContentTest.java` | 链回退、硬错误、许可映射、链解析 |
| `ArticleMarkdownTest.java` / Toutiao 文案测试 | 来源与创建者文案 |
| `application-prod.yml`（dev/local 按需） | `image-provider: pixabay`、`image-provider-fallback: openverse` |
| `docs/plans/2026-12-03-hot-article-auto-toutiao-operations.md` | 补 `PIXABAY_API_KEY` 与链配置说明 |

## 十二、参考

- [Pixabay API 文档](https://pixabay.com/api/docs/)
- [Pixabay License Summary](https://pixabay.com/service/license-summary/)
- [Pexels API 文档](https://www.pexels.com/api/documentation/)
- [Openverse API](https://api.openverse.org/v1/)
- [图文线设计](../2026-12-03-hot-article-toutiao-line-design.md)
- [图文爆款质量层](../2026-12-04-article-viral-quality-layer-design.md)
