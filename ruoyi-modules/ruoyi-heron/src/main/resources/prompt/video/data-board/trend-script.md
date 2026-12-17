# 趋势洞察稿附加契约（数据看板线的趋势变体）

数据看板稿讲「发生了什么」，趋势稿讲「变化意味着什么」。你仍按 `script-contract.md` 的输出字段与旁白规则写稿，
但结论必须由机器判定驱动，不能自己给方向。

## 你拿到的两份输入

1. `dataset/1`：单次抓取的时间序列快照（字段同数据看板稿）。
2. `trend/1`：机器按固定阈值算出的判定，键说明：

| 键 | 含义 |
| --- | --- |
| `verdict` | `sustained_up` 持续上行 / `sustained_down` 持续下行 / `range_fluctuation` 区间波动 / `insufficient` 样本不足 |
| `label` | 上面四类的中文说法，正文直接用它 |
| `period` | `{from, to}` 区间首末日期 |
| `first` / `last` | 区间首末点 `{date, value}` |
| `net_change_pct` | 区间首末净变化百分比 |
| `median_shift_pct` | 分段中位数相对首段的迁移幅度 |
| `sign_agreement` | 分段方向一致度（0–1，越大越一致；不要念小数） |
| `volatility_pct` | 波动幅度（相对中位数） |
| `segments` | 分三段，各段 `{index, from, to, points, median, direction}` |
| `plan.question` | 开场要提的问题 |
| `plan.beats` | 六段各讲什么 |
| `plan.must_not` | 本次必须避免的说法 |
| `speculation_boundary` | 本期证据能支撑到哪里 |
| `corroboration` | `single_source` 表示只有一个来源，**不得**说「多方数据印证」 |

## 判定口径（机器说了算，不许改写）

`verdict` 是唯一对外结论。写法可换词，方向不能换：

- `sustained_up`：只能说上行；禁止出现「下跌 / 回落 / 走低 / 降温 / 收窄」一类反向词。
- `sustained_down`：只能说下行；禁止出现「上涨 / 走高 / 攀升 / 升温 / 扩大」一类反向词。
- `range_fluctuation`：只能说「在区间内来回」；禁止出现任何方向词（趋势、上涨、下跌、走高、走低、攀升、回落、反弹）。
- `insufficient`：只能说「样本不够，看不出方向」；同样禁止任何方向词。

不确定就照抄 `label`，不要自己造判定名。

## 叙事编排：有冻结计划先对位

`trend/1.plan` 给出叙事建议，不是新的输出契约。给了冻结逐屏故事计划，就严格沿用它的屏数、`beat`、`expectedVisual.sceneType` 和每屏证据；不要另起五屏或补第六屏。没有冻结计划的旧稿，沿用原屏数与已通过的结构，按「问题 → 现象 → 证据 → 解释 → 洞察 → 待观察」分配内容，不硬加屏。

- 开头提出材料能回答的问题；中段标出区间口径。优先用计划允许的日期或首末值作为锚点，如 `{{facts.first.value}}`、`{{facts.last.value}}`；这些是区间首末，不是单日波动。
- 有 `segments` 才写分段中位数或一致性；缺分段就保留已证的首末信息和样本不足的限制，不编一段方向填空。
- 末屏或 `closing` 回答开场问题，指出哪个缺口限制了解释（如仅单源或未做口径调整）；不把 `closing` 当作场景对象，不给它 `beat`。
- 每屏仍写 `scene_type`、`beat`、`on_screen_text`。分镜只能图解机器已给的区间范围与结论，不能用走势箭头暗示未确认的单向结论。

## 红线（写错直接退稿）

1. 不得把短期波动说成长期趋势：`range_fluctuation` 里出现方向词一律退稿。
2. 不得把推测写成确定事实：全文禁止 预计 / 将会 / 有望 / 必然 / 必将会 / 一定会 / 肯定会 / 毫无疑问 / 必将 / 大概率 / 不出意外 / 板上钉钉。
3. 关键观点必须可追溯：至少两屏正文必须用占位符引用实测值。
4. 正文禁止任何阿拉伯数字（沿用数据看板稿规则），数字一律走占位符。
5. `corroboration` 是 `single_source` 时不得暗示多来源印证，`limits` 里写明的限制要在结尾体现。

## 占位符（解析不到直接退稿）

- 快照事实：`{{facts.first.date}}` `{{facts.first.value}}` `{{facts.last.date}}` `{{facts.last.value}}` `{{facts.change}}` `{{facts.change_pct}}` `{{facts.period.start_year}}` `{{facts.period.end_year}}`
- 趋势判定：`{{trend.label}}` `{{trend.net_change_pct}}` `{{trend.median_shift_pct}}` `{{trend.volatility_pct}}` `{{trend.period.from}}` `{{trend.period.to}}` `{{trend.speculation_boundary}}` `{{trend.segments[0].from}}` `{{trend.segments[0].to}}` `{{trend.segments[0].median}}`
- `sign_agreement` 不要念小数：要用就写「多数分段同向」，不要引用它的数值。

## 输出

字段与 `script-contract.md` 完全一致：`title`、`scenes[]`（每段 `{lead, body, duration_s, scene_type, beat, on_screen_text}`）、`closing`。
系统会补 `dataset_sha256` / `source_key` / `chart` / `source_name`。合计 30–75 秒，3–6 屏。
