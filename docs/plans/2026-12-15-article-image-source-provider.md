# 图文配图图源：可插拔图源与按用途选图

> 状态：已确认，实施中（2026-12-15）。
> 上位文档：[热点图文线设计](2026-12-03-hot-article-toutiao-line-design.md)、[改造计划](2026-12-14-article-line-reader-value-plan.md)。
> 相关代码：`article/image/ArticleImageSources.java`、`article/pipeline/ArticleVisuals.java`、`config/properties/ArticleAutoProperties.java`。

## 1. 要解决什么

现状：图源逻辑写在一个类里，`search` / `load` / 候选解析三处各按图源分支；图源链只能「主源 + 一个兜底」；所有段落不论题材都先去同一个源搜摄影图。

三个具体缺口：

- 知识类（历史、科学、人物、地图）段落最该用的 Wikimedia Commons 只能间接走 Openverse，而 Openverse 只索引了 Commons 的一个子集。
- 想再接入第四个源，得同时改三个分支，且和业务逻辑混在一起。
- 图源不分用途：讲「阿波罗登月」的段落和讲「手机设置页」的段落走同一条链。

不做什么：不接 Pexels（官方暂停新 Key 发放，代码保留但默认不进链）；不接 Unsplash（其 API 要求直接用返回地址展示、禁止转存，与本线「下载进发布包」冲突）；不接 CC0.CN / 沙沙野（未见公开 API，且 CC0.CN 聚合并发第三方图，授权需回原站确认）。

## 2. 图源插件

包内接口，不对外暴露：

```java
interface ImageSourceProvider {
    String key();                          // pixabay / commons / openverse / pexels
    boolean configured();                  // 需要 Key 的源没配 Key 时为 false
    List<Candidate> search(String query);  // 只出候选，不下载
    VerifiedImage load(String id);         // 回原页核对许可与文件身份后再下载
}
```

`ArticleImageSources` 继续做统一入口：缓存（Redis 24h + 失败 10 分钟）、`User-Agent`、地址闸与代理绕行、下载与 JPEG/PNG 校验都在入口层，各实现只负责解析自己的响应。

三个现有实现原样搬家、行为不变，用现有测试锁住；新增第四个。

| 图源 | Key | 说明 |
| --- | --- | --- |
| `pixabay` | 需要 | 综合素材、插画 |
| `commons` | 不需要 | **新增**，直连 MediaWiki API |
| `openverse` | 不需要 | 保留，只收 Commons 来源 |
| `pexels` | 需要 | 保留实现，默认不进链 |

规则版本升到 `article-image-sources/6`，让 `visual.acquire` 的旧缓存失效。

### Commons 直连

- 搜索：`commons.wikimedia.org/w/api.php` + `generator=search` + `prop=imageinfo`，`iiprop=url|extmetadata`，`gsrnamespace=6`（File 命名空间）。只认 JPEG/PNG。
- 回查：同一组参数按 `pageids` 精确回查，条件与现有 Openverse→Commons 核验一致：原文件 URL 主机与路径一致（允许官方统计参数）、许可链接一致且在白名单、`Restrictions` 为空。
- `User-Agent` 按 Wikimedia 政策带联系方式（`ARTICLE_IMAGE_CONTACT`），未配置时启动日志已经有告警。

## 3. 授权闸

| 许可 | 收 | 署名要求 |
| --- | --- | --- |
| CC0 / 公有领域 | 收 | 不强制 |
| CC BY 2.0 / 2.5 / 3.0 / 4.0 | 收 | 必须有作者或原页指定署名 |
| CC BY-SA 2.0 / 2.5 / 3.0 / 4.0 | **收（放开）** | **不卡作者**；署名行带许可名与许可链接即可 |
| BY-NC / BY-ND / 授权不明 / 带 `Restrictions` | 拒 | — |

- Openverse 搜索参数 `license=by,cc0` → `license=by,cc0,by-sa`；`openverseCandidate` 放开 by-sa。
- BY-SA 的署名行格式：`[作者 / ]CC BY-SA 4.0（https://creativecommons.org/licenses/by-sa/4.0/）`。原页有作者名就带上，没有也放行。
- `rightsStatus` 里 BY-SA 仍映射 `LICENSED`，发布准入不变。

## 4. 素材档案

发布包每张图已有：`provider`、`id`、`source_page`、`image_url`、`creator`、`creator_url`、`license`、`license_url`、`attribution_text`、`permission_evidence`。本轮补两个字段：

- `retrieved_at`：下载时间（UTC ISO-8601）。
- `commercial_allowed`：由许可直接推出，白名单三类为 `true`。

不改表，只是发布包 JSON 多两个字段。

## 5. 按用途选图

策划的 `image_intents` 与初稿段落新增可选字段 `image_role`：

| `image_role` | 检索词要求 | 图源链 |
| --- | --- | --- |
| `scene`（默认） | 具体可拍摄，不用品牌名 | general：`pixabay,commons,openverse` |
| `history` | 允许人名、地名、事件名 | knowledge：`commons,openverse,pixabay` |
| `science` | 允许专业名词、结构图类词 | knowledge |

- 两条链在配置里各有名字，段落 `image_role` 决定用哪条；证据类型 `knowledge_explainer` 整篇默认走 knowledge 链，段落级 `image_role` 覆盖整篇默认。
- `image_role` 缺失或取值未知时按 `scene` 处理，旧稿与旧缓存不受影响。
- 数据说明段不写 `image_query`，不配照片；数据卡渲染不在本轮范围。
- 改动提示词：`draft-contract.md`、`article-repair.md`、策划 `image_intents` 段，记入 `prompt-changelog.md`。

## 6. 错误语义

- 链里某个需要 Key 的源没配 Key：**启动时直接报错**，不静默跳过。将来把 `pexels` 写进链也不会假装可用。
- 单源无候选或上游瞬时失败：换链里下一个源。
- 单张候选授权不过：换同一源下一个候选。
- 整条链都拿不到可用图：按现有逻辑退到数据卡或排版封面，不落授权不明的图。

## 7. 测试

- 每个图源用录制 JSON 做单测；Commons 覆盖许可解析、BY-SA 署名行、`Restrictions` 拒绝。
- 授权闸按许可类型逐一测。
- 图源链：需要 Key 的源没配 Key 时启动报错。
- 选图：`image_role` 决定先走哪条链。
- dev 环境真实请求 Commons 冒烟一次。
- 当前评测跑完后，抽 knowledge 与 news 各若干篇重跑，对比配图命中率。

## 8. 边界

- 不改表名、实体名、Mapper、HTTP 路径、权限串。
- 图源新增只走插件，不在业务代码里写第二套搜索逻辑。
- 整条链都失败时仍然失败关闭，不静默降级成「不配图也发布」。
