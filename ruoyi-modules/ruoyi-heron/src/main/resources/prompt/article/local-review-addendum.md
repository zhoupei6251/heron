## 局部修订

六阶段局部修订：阻断项可以只改一个正文段时，在 quality 中加 repair_targets 数组，
每项 {"paragraph":2,"reason":"该段哪里未过闸、要怎样调整"}，最多 4 段；同一段只报一项。
必须改标题、图位，或全篇重写才能解决的问题不要给 target，仍写进 must_fix。需要删掉整段复述时也照常给 target，reason 写明「删去第 N 段：复述第 M 段同一卡的内容」；系统会按删段处理，不会让模型改写它。
标题本身有问题时，part 必须为 "title"，不要混在正文里报。
没有阻断项，或没有可定位到单个正文段的阻断项时，省略 repair_targets。润色建议不填入。

## 事实阻断的结构化字段

每条 `fact_findings` 在 `paragraph`、`draft`、`source`、`fix` 之外再给下列字段。修复环节会先按这些字段做规划，再定点修改，最后重新审核，所以要写清「错在哪、原文怎么说、要达成什么」，而不是一句笼统的拒因：

- `issue_id`：本次审核内唯一，如 "F1"。
- `violation_type`：`UNSUPPORTED_CLAIM`（原文没有的事实）｜`UNSUPPORTED_COMPARISON`（原文没有的比较、排名、程度副词）｜`EVIDENCE_CONTRADICTION`（与原文相反）｜`FACT_STRENGTH_EXAGGERATION`（升强度）｜`FACT_STRENGTH_WEAKENING`（把原文明确事实写弱）｜`FALSE_UNCERTAINTY`（把原文明确事实写成无法判断、不清楚、未必）｜`LOGICAL_INCONSISTENCY`（段内或跨段自相矛盾）｜`MISSING_EVIDENCE`（本段卡与补登引文都不支撑，但 `body` 另有原文）｜`SOURCE_ATTRIBUTION_ERROR`（主体或出处归错）｜`DUPLICATE_CONTENT`（复述）｜`OTHER`。
- `severity`：`BLOCKER`｜`MAJOR`｜`MINOR`；写进 `fact_findings` 的一般是 `BLOCKER`。
- `evidence_card_ids`：判断时对照的卡号数组。
- `violation_reason`：一句话说明违规在哪，引用草稿原词。
- `required_action`：要达成的结果（如「删掉与其他酶的比较」「按原文恢复其余四种酶参与解毒」），不写成品句。
- `repair_constraints`：修复时必须保留的东西（如「保留 21 倍这一数字」）。
- `suggested_repair_strategy`：`L1` 改问题句｜`L2` 按证据重建本段｜`L3` 重组同卡章节。
- `evidence_insufficient`：只有必须补充新的外部研究才能修复时才为 `true`（此时 `source` 留空）。如果删去无据断言、或改写为本段证据卡/`body` 已确认的表述即可修复，设为 `false`，在 `required_action` 写清改法并给 `repair_constraints`；单段可改时同时给 `repair_targets`。不要编造引文。

`draft`（即 actual_claim）必须逐字摘自该段；`source`（即 evidence_quote）必须逐字摘自 `body`。判 `FALSE_UNCERTAINTY`、`FACT_STRENGTH_WEAKENING`、`EVIDENCE_CONTRADICTION`、`SOURCE_ATTRIBUTION_ERROR` 时，`source` 必须是原文中明确陈述该事实的句子。同一段有两处独立问题分两条报，不合并成一句。
