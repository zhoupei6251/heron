有，而且我觉得 Heron 的图文线很值得单独建设一套 **AI 图片资产搜集与编排系统（Image Intelligence Pipeline）**。

我查了一批 GitHub 项目。这里面有几个确实值得借鉴，尤其是搜图聚合、图片下载、中文图文匹配和图片去重。

先说我的判断：**不要只做一个“输入关键词 → 搜图片 → 下载图片”的功能。** 这样最终生成的文章很容易出现图文不符、图片重复、图片质量差、版权不清晰的问题。

你应该做的是：让 Agent 理解文章每个部分需要什么画面，然后自动找图、筛图、下载、验证授权、排版。

## **一、值得关注的 GitHub 项目**

以下 Star 数是本次查询时 GitHub 页面显示的约数，会随时间变化。

### **1. 搜图引擎：优先看这两个**

[File:SearXNG-wordmark.svg - Wikimedia Commons](https://images.openai.com/static-rsc-4/2en6ECpKzBT_AbFgooKliz-MA_2nPTxt-fUCu099siipkAkZ9jsBcK8KIRtB067lOFAHRT8Pu5khRVv54hnNB5zPf_iA6HwiWsFtzLLkz0avAzyAW01lp5rmLw9mJ5Xe9HpsSgKBrNeDmBPQoHWnJZdYB-h7ccMTSPQkKlaNEEw?purpose=inline)

**1. SearXNG**

首推

约 39.8K Stars

AGPL-3.0

聚合搜索引擎，支持多个搜索服务，包括图片搜索。可以自己部署，给 Java 后端提供 HTTP 搜索接口。

[GitHub 项目](https://github.com/searxng/searxng?utm_source=chatgpt.com)

为什么值得参考：

- 可以聚合 Bing Images、Google Images 等图片搜索引擎。
- 可以配置中文搜索、搜索引擎和图片分类。
- 支持 JSON 搜索 API，Java 可以直接调用。
- 能自行部署，不必依赖某一个商业图片搜索 API。

SearXNG 的图片搜索引擎列表和 JSON API 都有正式文档。需要注意，搜索引擎可能遇到限流、验证码，不能保证每次都返回结果。

[image](https://www.google.com/s2/favicons?domain=https://dalf.github.io\&sz=32)

SearXNG Documentation (2025.5.17+616290083)+2



[Ducks — Comunidades Sociais](https://images.openai.com/static-rsc-4/7N1Rb1nY_CohKnDV15yWC1xQT238tnmxe6KTHdAlrFtkifvgnqpw3DvgnUO7LUD7DDjBdOwthCEQxQzD46EOZJeAlnEe103L9PGuMjRrb7yPvkTfr2ZuCZQKMNIbYJhj0FsgzOPxypOK5gaJADZV5t7PO2-P5YiXwY7nLD-3HEg?purpose=inline)

**2. DDGS**

约 3.1K Stars

轻量方案

Python 元搜索库，提供图片、新闻、网页等搜索能力。

[GitHub 项目](https://github.com/deedy5/ddgs?utm_source=chatgpt.com)

特别值得看的是它的 `images()` 方法：

- 可以使用 Bing 和 DuckDuckGo 图片搜索。
- 可以指定图片尺寸、颜色、横竖比例。
- 有 Creative Commons、商业使用和允许修改等筛选参数。
- 自带 FastAPI 服务，可以封装成 HTTP 服务供 Java 调用。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1

**我的建议：SearXNG 做主搜图入口，DDGS 作为备选或快速验证方案。** 不建议第一版同时维护两套复杂的搜索服务。

### **2. 图片下载：两个项目**

[GitHub - mikf/gallery-dl: Command-line program to download image galleries and collections from several image hosting sites · GitHub](https://images.openai.com/static-rsc-4/n0CZ9OvPnVKhl4m5RMfUogvIyin80n8IUuMeBOelhlza9ZG1qGIn29BA8Aau-Ko4-rUkfLydzmMixF3FueZT0_BxPeC2KoYgt5Eps8kiZaq97UHsXxK0CvUNpCjaadLGwYoXyZZvWxKzZjLeOC-VcEoo9-2UcfM3GIgaSRpLcbo?purpose=inline)

**3. gallery-dl**

约 20.7K Stars

值得研究

[GitHub 项目](https://github.com/mikf/gallery-dl?utm_source=chatgpt.com)

这是一个非常成熟的图片画廊下载工具。

能做的事情：

- 下载受支持网站的图片合集、相册。
- 提取原图链接。
- 自定义下载路径、文件命名和配置。
- 对不同图片来源使用不同的提取规则。

但它不是搜索引擎，也不是通用网页图片下载器。另外，项目当前开发已经迁移到 Codeberg，GitHub 仓库的 Star 不代表 GitHub 仍是主要开发阵地。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



[Crawlee Logo PNG Vector (SVG) Free Download](https://images.openai.com/static-rsc-4/ttGSvwoAxNSfQfR3XBMX27iUlwFPwLR8KLN-27L_f5qtC-qdIhv3x1donsHnA04hC7QXY0AXZW-BPGNbabu6QIJB8gWkkJC4p7vqJL8uGZqyXlIo-Znh5BnKavYL8epHGt73sY0r0SlcVQtUgNDU7C1dYJLS3Dwce6MvPkX_v9U?purpose=inline)

**4. Crawlee**

约 26.6K Stars

值得借鉴

[GitHub 项目](https://github.com/apify/crawlee?utm_source=chatgpt.com)

这个项目比单纯下载图片更全面。

- 支持 HTTP 抓取。
- 支持 Playwright、Puppeteer 等浏览器渲染。
- 支持网页、PDF、JPG、PNG 等资源下载。
- 适合处理需要 JavaScript 才能显示图片的网站。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1

**针对 Heron：** 普通网页直接用 Java HTTP + Jsoup 提取图片即可；遇到动态渲染的网站，再考虑独立部署 Crawlee，不需要把 Node.js 爬虫引擎塞进 Java 核心。

### **3. 中文图片理解：这个我特别推荐**

**5. Chinese-CLIP**

非常适合图文线

约 6K Stars

[GitHub 项目](https://github.com/OFA-Sys/Chinese-CLIP?utm_source=chatgpt.com)

这才是我认为对 Heron 图文线有明显价值的项目。

它可以实现中文文字与图片之间的语义匹配。

举个例子：

文章讲的是：

> 中国新能源汽车行业竞争加剧，国内车企加速布局智能驾驶。

搜索引擎可能返回 30 张图片，包括：

- 汽车展厅
- 新能源汽车
- 自动驾驶测试车辆
- 工厂生产线
- 汽车品牌 Logo

Chinese-CLIP 可以进一步计算文字与图片的语义相似度，帮助筛选真正符合这一段内容的图片。

它提供中文图文特征提取、相似度计算和跨模态检索能力，也提供不同规模的模型。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



**我建议让它成为 Heron 的图片质量筛选模块，而不是图片搜索模块。**

另外还有一个值得看：

**6. [idealo/imagededup](https://github.com/idealo/imagededup?utm_source=chatgpt.com)**

它主要处理图片重复问题，支持：

- PHash 感知哈希。
- DHash 差异哈希。
- CNN 图片相似度检测。
- 重复图片和近似图片识别。

例如搜图引擎返回了同一张照片的 5 个不同尺寸版本，它就可以帮助剔除重复候选。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



## **二、比下载工具更重要的是：图片来源**

这部分我想单独强调，因为你的目标是自动生成今日头条文章。

搜索引擎能搜到，不代表允许转载。

下面几个素材来源值得接入：

[Бесплатные фотостоки для дизайнеров / Skillbox Media](https://images.openai.com/static-rsc-4/53vpKWAUIHFlmQoEedKzlG42kFpdhyDT4LI0bNVeIXosNlff6YuA9ccCUgygh4l1q0IksCVHHtIT76SviThzJX6VJ2t8TMtsUahwChsVplIpcLEW45nm93Yau4-JdZUK9hogrUjpCtcLHCKaiFlPqAcOyJF3HGC5YqQ2wdniAO0?purpose=inline)

**Openverse**

优先接入

[GitHub](https://github.com/WordPress/openverse?utm_source=chatgpt.com) · [API](https://api.openverse.org/v1/?utm_source=chatgpt.com)

开放授权图片搜索，可以按 CC 授权类型、作者、来源等过滤。API 支持匿名访问，但有访问频率和数据使用限制。

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+2

[30+ Back to School Resources for Digital Creatives - Paperlike](https://images.openai.com/static-rsc-4/XOCudEOu-ahnkikN_VqoNxBsheqzKh9mFoIPwdzjRP6mQ93j_-RXpLiFHOpxXvNeEEOdcoajP4xDfyopa1Zd5DRJcqQQSH6fd0Spqz7lFfCJ95sinjhvOcrXUv3J1zOYwMYH4Psi2yTlAnQHek9-xyF9ZpG0kYJ-1o_HzSar1JE?purpose=inline)

**Pexels**\
[API 文档](https://www.pexels.com/api/documentation/?utm_source=chatgpt.com)

适合人物、生活、城市、办公、科技背景等通用素材。提供图片搜索 API，使用时需要遵守其展示链接和摄影师署名要求。

[image](https://www.google.com/s2/favicons?domain=https://www.pexels.com\&sz=32)

pexels.com

[Ini Penyebab Wikimedia Commons Sempat Diblokir di Indonesia, Cek Dampaknya bagi Pengguna - Pojok Satu - Halaman 2](https://images.openai.com/static-rsc-4/FsM1heByLkZSgIP66izecqYpwNcAdFB9pfPhqKrGCvXH7lg5eqSuuRwDUVHsCSigA7hHGn2de43I7BS-zUlReUe4_ZHJBpPqDEJBJ1Xmx_Q1F_S58X2gFyyeF83h_yyTUNcMa6Sqnho9IH8X1kpJU5WL4JYYk6M3RGCWYlYcQc0?purpose=inline)

**Wikimedia Commons**\
[图片资源](https://commons.wikimedia.org/?utm_source=chatgpt.com)

适合历史人物、地理、科技、历史事件、科学领域。每张图片单独核实授权条件，不能因为来自 Commons 就默认所有图片可以随意使用。

[image](https://www.google.com/s2/favicons?domain=https://commons.wikimedia.org\&sz=32)

Wikimedia Commons+1

[Unsplash Logo PNG Vector (AI,  EPS,  PDF,  SVG) Free Download](https://images.openai.com/static-rsc-4/PKPHSt9Nk840xFgunPhHOPk4FPIeVtqpBB9htNRwqZ-UPPozL5miXsLroIMClQsQ2jgDLT0DhpxjrYNTdcgZedv_9dBqweT0JzhuacN5lalLAShG1ahvhqkiViO1l5H1NxnQLKxN01vqEylD0Zgo0KTJ9qqsZLi3zX9EIodL6rc?purpose=inline)

**Unsplash**\
[API 文档](https://unsplash.com/documentation?utm_source=chatgpt.com)

摄影图片质量不错，但不建议作为 Heron 全自动批量发布的核心图片来源。其 API 要求使用返回的图片热链接、触发下载统计，并且明确强调非自动化、高质量的使用场景。

[image](https://www.google.com/s2/favicons?domain=https://help.unsplash.com\&sz=32)

Unsplash Help Center+2

还有一个容易被忽略的渠道：**今日头条自己的正版图库和热点图库。**

今日头条官方曾发布图库升级公告，涉及「免费正版图片」和「热点图库」功能；创作者帮助中心也有文章配图推荐功能。

[image](https://www.google.com/s2/favicons?domain=https://www.toutiao.com\&sz=32)

今日头条+1



我的建议是：头条自带图库值得优先考虑用于头条文章，但目前我没有找到它对外公开的图片搜索 API 文档，不能直接假设可以在 Heron 后端调用。

## **三、我建议 Heron 真正建设的架构**

这里是重点。

我不建议把图片搜索简单地做成文章生成阶段的一个工具，而是把它建设成独立的图片资产生产模块。

## **Heron · Image Intelligence Pipeline**

**文章视觉策划 Agent**

读取文章内容、段落和叙事结构，决定每段需要什么图

**视觉需求拆分**

**文章封面**

主题主视觉

**人物实景**

真实人物与事件

**场景素材**

企业、城市、产品

**数据图表**

原创信息可视化

**多源图片搜索**

SearXNG

全网图片发现

Openverse

开放授权素材

Pexels

通用摄影素材

官方来源

真实新闻与事件资料

**图片筛选和审核**

语义匹配（Chinese-CLIP）

相关性

图片去重（imagededup）

重复检测

图片清晰度、尺寸检测

质量检测

来源、授权、署名核验

版权闸门

**Heron 图片资产库**

MinIO 原图存储 + imgproxy 图片处理 + 来源和授权元数据

**文章图文编排**

封面、段落插图、图注、图片来源、最终排版

## **四、具体怎么融入你目前的 Heron？**

考虑到 Heron 是 Java + Vue，而且已经有 MinIO 和 imgproxy，我建议这样处理，不需要推翻现有技术栈。

| 模块     | 实现方式               | 建议           |
| ------ | ------------------ | ------------ |
| 图片搜索   | SearXNG HTTP API   | 引入           |
| 授权图片   | Openverse API      | 引入           |
| 通用摄影图库 | Pexels API         | 可选           |
| 网页图片提取 | Java HTTP + Jsoup  | 自己实现         |
| 动态网页抓取 | Crawlee            | 按需引入         |
| 中文语义筛选 | Chinese-CLIP       | 独立 Python 服务 |
| 图片去重   | PHash / imagededup | 引入算法         |
| 图片存储   | MinIO              | 沿用           |
| 图片处理   | imgproxy           | 沿用           |

我还建议每个图片资产保存以下信息：

- `source_url`：原图地址。
- `source_page_url`：图片所属网页。
- `creator`：作者。
- `license_type`：授权类型。
- `license_url`：授权说明地址。
- `attribution_text`：署名信息。
- `sha256`、`phash`：图片指纹。
- `width`、`height`：尺寸。
- `permission_evidence`：授权证明或来源记录。

这里的版权闸门很重要：例如 CC BY 需要署名，CC BY-SA 有相同方式共享要求，CC BY-NC 不允许商业用途，CC BY-ND 不允许发布改编作品。

[image](https://www.google.com/s2/favicons?domain=https://creativecommons.org\&sz=32)

Creative Commons+1



**未知授权的图片不应进入自动发布队列。** 搜索引擎的版权筛选标签也不能当作最终授权证明。

另外，今日头条创作者帮助中心在 2026 年 2 月更新的原创规则中明确列出 AI 创作内容不能声明文章原创。Heron 还需要单独做平台原创声明的合规判断，不能自动把 AI 生成文章标成原创。

[image](https://www.google.com/s2/favicons?domain=https://baike.toutiao.com\&sz=32)

baike.toutiao.com



## **五、我的最终选择**

推荐组合

我不建议你一口气引入十几个仓库。

第一阶段重点投入这五个：

| 优先级 | 项目           | 用途        |
| --- | ------------ | --------- |
| 1   | SearXNG      | 搜图中枢      |
| 2   | Openverse    | 开放授权图片    |
| 3   | Chinese-CLIP | 中文语义搜图与筛选 |
| 4   | imagededup   | 图片去重      |
| 5   | Crawlee      | 特殊网页抓图    |

gallery-dl 可以留作特定图片网站的下载适配器，不必加入主流程。

**我认为 Heron 的图文线真正应该追求的是：**

不是每天自动搜几十张图片，而是每篇文章都能找到最适合它的视觉素材。

举例来说，一篇讲人工智能发展的文章：

- 封面：有辨识度的 AI 科技主视觉。
- 第一部分：人工智能发展历史照片。
- 第二部分：具体模型或产品的官方截图。
- 第三部分：不同模型的性能对比图表。
- 第四部分：未来发展趋势的原创信息图。

这些图片不应该全部来自一个图库，也不应该全部由 AI 生成，而应该由 Agent 根据文章内容决定来源和类型。

**下一步最值得做的是把 Heron 的图文线设计成独立的 Article Vibe 产线，复用这套 Image Intelligence Pipeline，而不是照搬视频线的图片搜索逻辑。

我的建议是：Heron 自己实现今日头条发布适配器，但不要从零研究发布流程，直接参考成熟的开源项目。

我查完后，发现有一个非常值得研究的项目，另外几个也有参考价值。
一、GitHub 上值得看的项目
1. Wechatsync：最值得研究










Wechatsync
首选参考
6.7K
GitHub Stars · GPL-3.0

GitHub 项目


支持 30 多个平台，包括今日头条。

它的优点：
- 使用已经登录的 Chrome 浏览器会话。
- 支持图文、图片上传、文章排版。
- 有 Chrome 插件、CLI、MCP Server。
- 可以把文章同步到多个平台。
- 代码开源，架构值得学习。
  但是有一个关键限制：默认是同步到平台草稿箱，由用户确认后发布，并非真正无人值守自动发布。

GitHub+1

2. axdlee/toutiao-publish：专门针对今日头条










toutiao-publish
发布流程参考
15
GitHub Stars · MIT


这个项目是 OpenClaw Skill，专门做今日头条文章和微头条发布。

它实现了：
1. 自动登录状态检测。
2. 打开头条文章发布页面。
3. 自动输入标题和正文。
4. 自动插入图片。
5. 设置封面。
6. 设置内容声明。
7. 点击发布并验证结果。
   它使用浏览器自动化和 JavaScript 注入文章内容。作者提供了 2026 年 3 月的实测记录。需要注意，项目只有 15 Stars，作者报告的成功率不能当作长期稳定性保证。

支持长文章、图片上传、完整自动化流程 · GitHub

我认为这个项目适合直接研究发布步骤，但不适合原样成为 Heron 的生产发布模块。
3. jslijb/toutiao_agent：完整生产流程参考
   GitHub：toutiao_agent

约 7 Stars · Python · Playwright

它比较有意思，已经把这些东西串起来了：
- AI 文章生成。
- 热点搜集。
- 图片生成。
- 文章管理。
- Playwright 自动登录和发布。
  它的发布模块使用 Playwright 操作 ProseMirror 编辑器，并且处理扫码登录、图片上传、发布结果验证等问题。

jslijb/toutiao_agent: 自动生成文章并发布到今日头条上 · GitHub

适合研究完整的自动发布流程。
4. xc-2000/toutiao-auto-publisher：更深入的协议实现
   GitHub：toutiao-auto-publisher

约 9 Stars · MIT

这个项目的技术路线与前两个不同。

它不仅仅是操作页面，而是研究了头条内部发布协议：
- 图文发布接口。
- 视频上传协议。
- 浏览器上下文安全参数。
- 多账号自动化。
- 草稿和正式发布。
  我会把它列为协议研究参考，而不是直接采用。它依赖未公开的内部接口，平台一旦调整参数就可能失效。也不建议为了绕过验证码或平台安全校验去做额外的规避。

二、先弄清楚今日头条官方发布接口的情况
这是架构设计最重要的前提。

今日头条官方创作者帮助中心目前列出的图文发布方式是：
- 头条号后台手动发布。
- 其他平台内容同步。
  官方确实有自动同步机制，叫「内容源接入」，可以通过 RSS 自动发布，但目前申请资格限定为新闻媒体、国家机构类账号。

baike.toutiao.com+1

因此，对于普通个人头条号，我没有找到公开、稳定的文章发布 API。

这意味着 Heron 大概率需要采用浏览器自动化来完成发布。
三、我会怎么给 Heron 设计
你的 Heron 已经是 Java 后端 + Vue 前端，我不建议为了发布头条再引入一个完整的 Python 内容生产系统。

直接做一个独立的发布服务：
Heron Publisher Architecture
Heron Java 后端

Article Project / Publish Task


Publisher Adapter
Toutiao

今日头条发布

WeChat

后续扩展

Zhihu

后续扩展

Others

其他平台




Browser Worker

Playwright + Chromium + 持久化登录会话


今日头条创作者后台

编辑 → 上传图片 → 设置封面 → 发布 → 验证


发布模块具体需要实现什么？
我建议先实现以下能力：
功能	实现要求
账号登录	首次扫码登录，持久化会话
登录检测	自动判断 Cookie 是否失效
文章填充	标题、正文、富文本
图片上传	正文图片、封面图片
作品声明	根据实际内容正确设置 AI 声明等选项
发布	提交文章
发布验证	获取文章 ID、链接、发布状态
故障恢复	截图、日志、失败阶段、重新登录

特别需要设计一个发布状态机：
1. PENDING

   等待发布
2. PREPARING

   打开浏览器，准备文章和图片
3. SUBMITTING

   提交平台
4. VERIFYING

   确认是否真正发布成功
5. PUBLISHED
   发布成功
6. NEED_REAUTH / FAILED / UNKNOWN

   需要重新登录、发布失败或结果不确定

UNKNOWN 很重要：例如点击发布后浏览器超时，不能直接重新发布，否则可能产生重复文章。应该先去作品管理中检查是否已经发布。

另外，要做到账号隔离、会话加密、单账号串行发布、失败截图。遇到验证码和安全验证时交给人工重新认证，而不是尝试规避。
四、最终我建议你怎么选
方案	我的判断
直接使用 Wechatsync	适合多平台分发、草稿同步
直接使用 axdlee	适合研究头条发布操作
使用 jslijb	适合研究完整发布流程
使用 xc-2000	仅研究协议，不作为生产依赖
Heron 自己实现 Publisher	最终推荐

我会采用 Wechatsync 学习多平台发布架构，采用 axdlee 和 jslijb 学习头条浏览器发布流程，最终在 Heron 中用 Java 实现自己的 Publisher。

还有一个细节：Wechatsync 是 GPL-3.0，直接复用它的代码需要考虑许可证义务；作为独立工具和架构参考则可以先研究。

GitHub

我的核心建议是，不要让 Heron 的 Agent 自己临时想办法发布文章。发布是一个确定性业务流程，应该由 Java 的 Publisher 执行，LLM 只负责内容生产和判断。

这样以后无论是今日头条、百家号、知乎还是微信公众号，都可以逐个增加平台适配器，而不必重构整条图文产线。

我的建议是：**Heron 图文线以 Markdown（MD）作为文章内容源，HTML 作为最终发布产物。不要二选一。**

两者承担不同职责。

## **一、完整产物分为三层**

| 层级   | 格式          | 用途                  |
| ---- | ----------- | ------------------- |
| 内容源  | Markdown    | AI 写作、修改、版本管理       |
| 图片资产 | JSON + 图片文件 | 图片位置、来源、版权、图注       |
| 发布产物 | HTML        | 转换成今日头条富文本编辑器能识别的内容 |

举个例子，Agent 生成的文章：

**article.md**

```
# 为什么新能源汽车竞争越来越激烈？

新能源汽车行业正在发生新的变化。

![新能源汽车工厂](asset://img_001)

## 一、竞争已经进入新阶段

越来越多车企开始布局智能驾驶。

![智能驾驶汽车](asset://img_002)

## 二、行业未来会如何发展？

未来的竞争不仅是价格，还有技术和供应链。
```

图片资产记录：

**assets.json**

```
{
  "images": [
    {
      "id": "img_001",
      "type": "paragraph",
      "position": 1,
      "source": "official",
      "license": "verified",
      "assetUrl": "minio://article/001.jpg"
    },
    {
      "id": "img_002",
      "type": "paragraph",
      "position": 2,
      "source": "openverse",
      "license": "CC-BY",
      "creator": "Author"
    }
  ]
}
```

最终发布时生成：

**article.html**

```
<h1>为什么新能源汽车竞争越来越激烈？</h1>

<p>新能源汽车行业正在发生新的变化。</p>

<img src="https://图片地址/001.jpg" />

<h2>一、竞争已经进入新阶段</h2>

<p>越来越多车企开始布局智能驾驶。</p>

<img src="https://图片地址/002.jpg" />
```

上面只是简化示例，真正发布时还要处理平台编辑器的富文本结构和图片上传。

## **二、Heron 应该怎么设计？**

我建议采用这样的流程：

**AI Article Writer**

生成文章内容与插图需求

**Article.md + Image Manifest**

可编辑、可版本管理、可追溯

**Article Renderer**

Markdown → HTML，处理图片、图注、排版

**Vue 预览**

文章效果预览

**Toutiao Publisher**

HTML → 平台富文本

## **三、我特别建议你注意三个设计**

1\. **文章内容与平台解耦。** 同一篇文章未来可以发布到今日头条、微信公众号、知乎，不需要重新让 AI 写一遍。

2\. **图片位置必须保留。** 不能把图片作为文章附件统一存放，而要明确它属于哪一段、哪个位置，图注和版权信息也要保存。

3\. **HTML 不要作为唯一原始产物。** HTML 是发布渲染结果，平台编辑器可能改变它，不能反过来作为文章唯一数据源。

**我的 V1 选择：Markdown + 图片资产 Manifest + HTML Renderer。**

你现在 Heron 的视频线和图文线可以统一采用 Project、Task、Artifact 的概念，但图文线不需要套用视频的渲染架构。