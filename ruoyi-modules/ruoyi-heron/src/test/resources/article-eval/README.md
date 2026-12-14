# 图文评测集（P0 基线）

> 计划：[`docs/plans/2026-12-14-article-line-reader-value-plan.md`](../../../../../../docs/plans/2026-12-14-article-line-reader-value-plan.md) §3 P0。
> 目的：给图文线每次改动一个可比的读者侧结果。机器分只作对照列，结论以人工盲评为准。

## 1. 选题清单 `topics.jsonl`

一行一题，字段：

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `id` | 是 | 稳定编号，跨轮次不改。建议 `n` 新闻 / `d` 数据 / `k` 知识 / `t` 趋势或读者问题 + 两位序号 |
| `sourceType` | 是 | `news` / `dataset` / `trend` / `knowledge_pack` |
| `title` | 是 | 选题标题（冻结后不改，否则前后轮次不可比） |
| `url` | news 必填 | HTTPS 正文页 |
| `selector` | news 必填 | 正文 CSS 选择器 |
| `evidence` | 非 news 必填 | 冻结证据，相对本目录，如 `evidence/d01.json`；由 `script/article-eval-freeze.py` 生成 |
| `format` | 否 | 指定格式档案 id；留空由格式选择器按标题、栏目、角度选 |
| `category` / `angle` | 否 | 交给格式选择器 |
| `reference` | 建议 | 头条同题表现较好的一篇链接，只给评审对照，不进生成输入 |

配额（共 20）：新闻 8、数据 4、知识 4、趋势或读者问题 4；格式至少覆盖五种。

非新闻选题由跑批把冻结证据组装成研究包（数据集用 `DatasetSnapshot.build`、趋势用 `TrendAnalysis.analyze`、知识包按条目），经写作证据闸渲染成整句证据文本后，与新闻走同一条策划 → 初稿 → 审核链路；证据不合契约时在调用模型前具名拒绝（`article_evidence_<类型>:<原因>`），记为 `rejected`。

**冻结证据**（`evidence/`）只存原始数据，不存推断：

| 类型 | 来源 | 内容 |
| --- | --- | --- |
| `dataset`（d01–d04） | USGS 地震目录、Open-Meteo 历史天气、欧洲央行参考汇率 | `DatasetSnapshot.Spec` 同名字段 + 原始行；`dataset/1` 由跑批用生产的 `DatasetSnapshot.build` 组装 |
| `trend`（t01–t04） | 维基媒体页面浏览统计（中文维基，按规范标题） | 同上；`trend/1` 由生产的 `TrendAnalysis.analyze` 判定 |
| `knowledge_pack`（k01–k04） | 中文维基条目纯文本（简体，CC BY-SA 4.0） | 按修订号冻结，`citationUrl` 指向该修订 |

**参照稿**：没有头条站内检索渠道，新闻题的 `reference` 暂用原报道本身，「信息增量」问的是「比原报道多讲清楚了什么」；非新闻题没有参照，评审与印象中的同题内容比。拿到头条同题链接后另起一列，不改已有 id。

选题一旦用于基线就不再修改；换题要新增 id，旧 id 保留。

## 2. 跑批

```bash
# 全量
mvn -pl ruoyi-modules/ruoyi-heron -Plive -Dtest=ArticleEvalBatchTest -Dheron.article.eval=true -Dheron.article.eval.label=baseline test
# 只跑部分
... -Dheron.article.eval.only=n01,n02
```

产物在 `ruoyi-modules/ruoyi-heron/target/article-eval/<label>/`：

| 文件 | 给谁 |
| --- | --- |
| `blind/<令牌>.md`、`review.csv` | 评审 |
| `scores.csv`、`blind-map.csv`、`cases/<id>/` | 只留给自己，别发给评审 |

`target/` 会被清掉。跑完把整个目录拷到 `personal-ai-context/deliverables/article-eval/<label>/`，不进业务仓库。

每题状态：`pass`、`below_bar`（跑完未过线）、`rejected`（业务闸具名拒绝，码在 `code` 列）、`blocked`（来源类型未支持）、`error`（非业务异常，测试会失败）。前四种都是基线数据。

## 3. 盲评口径

评审只看 `blind/` 里的成稿和 `review.csv` 里的参照链接，不看机器分、不知道是哪一轮。每篇三项，各 1–5 分：

| 列 | 问的是 | 怎么看 |
| --- | --- | --- |
| `click_intent` | 在信息流里会不会点开 | 只看标题和首段，看完就打分，再往下读 |
| `read_through` | 会不会读完 | 读全文；在哪一段想走，写进 `notes` |
| `info_gain` | 读完是否比参照稿多知道了东西 | 对照 `reference`；没有参照就和你印象里的同题报道比 |

锚点：5 = 比参照稿明显好；4 = 略好；3 = 相当；2 = 略差；1 = 明显差，或有事实、表达硬伤。

`reviewer` 填评审代号。多位评审可以各填一份，命名为 `review-<代号>.csv`，统计时一起读取；三项必须填齐，空行视为未评。

## 4. 统计

```bash
python script/article-eval-score.py ruoyi-modules/ruoyi-heron/target/article-eval/<label>
```

输出每题人工均分、机器分与人工三项的 Pearson / Spearman 相关，以及过线稿与未过线稿的人工均分对比，同时写入 `<label>/summary.md`。样本少于 3 篇时相关系数记 `n/a`。

模型代评只是附加列，不作结论，单独统计、不与人工混算：

```bash
python script/article-eval-model-review.py <label>   # 写 model-review.csv（两名读者角色各评一遍）
python script/article-eval-score.py <label> --panel model   # 写 summary-model.md
```
