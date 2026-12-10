# 花叔的五个仓库：Heron 收录与采用建议

状态：2026-12-09 参考登记。区分 Heron 已有收录、可借鉴方法与待试用工具；不代表新增依赖、已启用 Skill 或通过本地运行验收。

**结论：五个都值得留档，现阶段都不必新增为 Heron 的生产依赖。** `huashu-art-motion` 的卡片已收录，继续用；`darwin-skill` 的评测方法最适合当前图文修订；`huashu-motion` 适合单次产品宣传或借鉴审片交互。另两个等具体需求出现再用。

| 上游 | 做什么 | 对 Heron 的判断 | 有需求时怎么用 |
| --- | --- | --- | --- |
| [nuwa-skill](https://github.com/alchaincyf/nuwa-skill) | 从公开材料或案例提炼判断方法，生成 Perspective Skill | **方法参考**。适合整理编辑或导演的判断标准，不是事实来源，也不是 Heron 运行时依赖 | 优先从自己已审过的稿件提炼「主张—证据—反例—什么时候退稿」，用未参与提炼的案例验证。只把稳定、可核对的规则写回 Heron 提示词；不用名人语气，也不用角色自评代替事实闸。 |
| [huashu-design](https://github.com/alchaincyf/huashu-design) | HTML 原型、信息图、小红书图文、可编辑 PPTX 等交付 | **按需工具**。后台已有 taste-skill / impeccable，落地页已有 hallmark，图文已有自己的视觉链路 | 只有要做一套小红书 3:4 卡片或对外可编辑演示时，才在隔离目录按单一用途试用。HTML 原型可作沟通稿，不直接并入 Vue / Element Plus；不绕过素材授权和来源核查。 |
| [huashu-art-motion](https://github.com/alchaincyf/huashu-art-motion) | 艺术风格配方、解说语法和独立动画引擎，也有成片诊断 | **卡层已收录**。先用现有风格配方（目录共 57 份 Markdown，含索引和过程笔记）和 9 份解说语法，不重复导入，不引第二套动画引擎 | Vibe 导演按镜头意图选 1–2 张卡，例如证据层层揭示可参考 Vox，演算可参考白板；落实到现有 HyperFrames、HeronKit 和 Profile 令牌。额外可借成片诊断方法，见下。 |
| [darwin-skill](https://github.com/alchaincyf/darwin-skill) | 固定任务，隔离执行，盲评产物，在结果支持时保留改动 | **优先借方法，不装自动进化流程**。Heron 图文已经有盲评入口，缺的不是再一套评判框架 | 用于图文 V3「整稿修订 vs 局部修订」；先测固定回归，再同输入对照，失败也计入。不让上游流程自动改生产提示词、工作树或 Git 历史。 |
| [huashu-motion](https://github.com/alchaincyf/huashu-motion) | 面向产品发布片的 `om` CLI、代码动效与浏览器编辑器，可点选画面返工 | **宣传片按需试，审片交互值得参考**；不替换 Vibe 知识视频的渲染器 | 有 Heron 发布片需求时，先用脱敏合成素材在仓库外做一支 15–30 秒样片；Windows 先验证编辑、截帧和导出。借已有工作室做更精确的返工定位，不接入 `OM.*`、`om` 或其时间轴。 |

## 三处值得借鉴的做法

1. **先做图文对照，不重做评测平台。** [局部修订设计 §4](../../plans/2026-12-09-article-v3-local-repair-design.md#4-怎么验收) 已规定固定回归和 10–20 条冻结样本，可复用 [ArticleEvalService](../../../ruoyi-modules/ruoyi-heron/src/main/java/org/dromara/heron/content/article/application/ArticleEvalService.java:33)。固定输入、模型、图源和阈值；先统计事实闸漏放、冻结包产出数、调用次数和耗时，只有两边都产出正式版本的样本才盲评。让第二批未用于调参的样本检验结论。模型继续走现有白名单，不触达发布。
2. **成片诊断先看增量，不照搬红线。** 上游 [`film_gate.py`](https://github.com/alchaincyf/huashu-art-motion/blob/main/scripts/film_gate.py) 有去切点后的运动分布和中段空画面定位。Heron 已有 [`measure.mjs`](../../../data/tools/benchmark/measure.mjs) 与 [Golden 成片基准](../../architecture/golden-video-benchmark.md)，会检查帧间差、近静止与响度，黑场与冻结另有检测。拿既有好片、PPT 感片、故意留白或公式停驻片对照；只有能稳定补报现有检查漏掉的问题，才考虑加诊断提示。快动比例和颜色限制不直接做跨题材硬闸，也不为了过闸给镜头硬塞动画。
3. **借「定位后只改这一处」，不造新编辑器。** 上游 [Motion Skill](https://github.com/alchaincyf/huashu-motion/blob/main/skills/huashu-motion/SKILL.md) 可把批注关联到时刻、场景与元素。Heron 的作品工作室已有逐段定位和「标记问题」；若实际返工仍定位不清，先看现有入口能否用「版本、镜头、时间码、问题、期望变化」表达清楚。只有段级粒度反复不够用，才考虑点选元素或区域。

## 收录边界

- [创意知识库](../../../data/creative-knowledge/README.md) 与 [来源和许可](../../../data/creative-knowledge/reference-cards/ATTRIBUTION.md) 是卡层现状真源；导演如何读卡见 [shot-director.md](../../../ruoyi-modules/ruoyi-heron/src/main/resources/prompt/shot-director/shot-director.md:7)。与已有的 `repo-refs/huashu-art-motion` 本地副本（`a97c450`）逐文件对照，忽略 Heron 增加的头部元数据和首尾空白后，57 份风格目录文档与 9 份解说语法的文件名、正文均一致；这不是与上游最新提交的全量对照。
- 本次只登记公开来源；批量浅克隆超时，未新增可用的本地克隆。不新增参考卡，不改数据库，不挂 Skill，不启用上游自动流程。
- 参考登记不等于全量可商用。将来若复制代码或素材，按固定版本查 LICENSE、第三方声明及演示角色、贴纸、字体、音源等例外，保留适用的版权及许可声明。
- 没有执行上游脚本、测 Windows 兼容性或跑 Heron 样本对照；表中的用途是建议，不是实测收益。
