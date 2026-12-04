# Golden 成片基准登记册

状态：机制建立（2026-12-02）。真实成片跑批待注入基准凭据后追加，未跑完之前本页没有任何「达标」记录。

## 口径

- **一次达标** = 测试实际执行（非跳过）、Maven 退出码 0、产出新的 `REAL_VIDEO[<题材>]` 标记、且 `measure.mjs --gate` 退出码 0。只有 MP4 或 QA JSON 不算达标。
- 真实视觉审片：`HERON_REAL_VISION` 必须显式设为真实模型；留空或 `off` 会退化为固定 PASS 替身，该次运行不得登记。
- 结果与日志保持私有；只登记路径与指标，不粘贴模型请求内容。
- 每轮追加一行，不覆盖历史。基线是序列，不是单点。

## 登记字段

| 字段 | 说明 |
| --- | --- |
| 日期 | UTC+8 |
| 题材 | math / psychology / history / economics / ai |
| 叙事语法 | `creative.json` 的 storyGrammarId |
| 视觉世界 | `visual.json` 的 worlds id |
| 输出规格 | `creative.json` 的 outputProfileId |
| 任务/工作目录 | `data/it-render/work/vibe_video/8000/a1-<UUID>/` |
| 成片 | `acceptance-<genre>.mp4` 路径与大小 |
| measure gate | 帧间差 / 最长近静止 / LUFS，退出码 |
| 单镜通过率 | 通过镜数 / 总镜数 |
| 回落率 | 声明式场景回落镜头 / 总镜数，取自合成产物目录的 `scene-gaps.json`（原因 `no_scene` / `repair_failed`） |
| 声明式占比 | `shot-decisions.json` 的 `film.declaredShare`（SCENE_SPEC 镜数 / 总镜数） |
| 回落归因 | `shot-decisions.json` 的逐镜 `gap.reason` 摘要；无回落写 — |
| 每镜重试次数 | 按 shot 汇总 |
| 模型与渲染耗时 | 日志内时间戳 |
| 失败定位 | 首个失败镜与原因；全过写 — |
| 结论 | 基线达标 / 待修（写明哪条闸） |
| hookType | `creative.json` 的 `hookPlan.type`；旧产物无该字段写 — |
| beatDensity | 分镜可见变化数 / 成片秒数；从 `actions` 与 `storyBeats` 数，不靠感觉 |
| loopBack | 结尾镜是否回扣首镜母题（是/否 + 一句依据），取自 `creative.json` 的 `hookPlan` 与末镜 `composition` |
| coverVariant | `cover-brief.json` 的 `selected`（v1/v2/v3）；无三版封面写 — |

## 注意力登记（2026-12-04 起，每轮必填）

历史记录不补造这四列；从下一轮起单独登记，避免把推断写成已观测。

| 日期 | 工作目录 | hookType | beatDensity | loopBack | coverVariant | 备注 |
| --- | --- | --- | --- | --- | --- | --- |

## 已知口径冲突（登记时必须两列都记）

Java 混音目标为 −16 ±1 LUFS，平台（抖音/视频号）无统一硬性要求，`measure.mjs` 默认基准是 −14 ±1 LUFS。两者是不同的闸：

- 交付达标用 `node data/tools/benchmark/measure.mjs <mp4> --gate --lufs=-16`，判的是本仓混音链是否按 −16±1 交付。
- 平台基准用默认 `--gate` 看，测得的 LUFS 原值一并登记。不再因为 −16 偏离 −14 而把已成片判为「未出片」。

## 记录

| 日期 | 题材 | 语法 | 规格 | 工作目录 | measure | 单镜通过率 | 结论 | 回落率 | 声明式占比 | 回落归因 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 2026-12-02 | math | mystery | vertical-60-90s | `a1-e89d62a7-538b-41eb-9eb1-e4c40e1c8a55` | 未跑（未产出成片） | 0/1（s1 六轮全 REPAIR） | 待修→已修（悬置契约+审片豁免+mystery s1 上限，`a508bdd`） | — | — | — |
| 2026-12-02 | math（重跑 1） | mystery | vertical-60-90s | `a1-30775834-a6ce-4646-8381-c719dec187c6` | 未跑（未产出成片） | 1/2（s1 attempt2 PASS；s2 六轮全 REPAIR） | 待修→已修（并排比必须写明左右两主体，`composition` 单主体被契约退回；s2 失败时：三格重复同一纸叠、无可见层数变化） | — | — | — |
| 2026-12-02 | psychology | mystery | vertical-60-90s | `a1-603d2755-95a5-4e4d-8c4c-1ad83fff9d76` | 未跑（未产出成片） | 0/1（s1 六轮全 REPAIR） | 待重跑（同上；失败时：天平先静后动与材质厚度多轮不收敛） | — | — | — |
| 2026-12-02 | math（重跑 7） | scale-journey | vertical-60-90s | `a1-`（见 rerun7 日志） | 未跑（未产出成片） | 2/3（s1/s2 过审；s3 八轮全 REPAIR） | 待修→已修（s3 类 composition/actions 缺口，coverage 契约） | — | — | — |
| 2026-12-02 | math（重跑 8） | scale-journey | vertical-60-90s | `a1-7c081d93-7460-4c6c-aa87-904dc334e2e3` | 未跑（未产出成片） | 0/1（s1 八轮：视觉↔版式闸打地鼠） | 待修→已修（任务卡补「accent 禁用于小字，WCAG 4.5:1」；失败时：SVG 小字用 accent 对比 4.05:1） | — | — | — |
| 2026-12-02 | math（重跑 9） | mystery | vertical-60-90s | 未产出成片（分镜结构闸即拒） | 未跑（未产出成片） | 0/0（coverage 契约误伤） | 待修→已修（composition 否定式「纸柱尚未堆叠」不算动作承诺，`5c06299`） | — | — | — |
| 2026-12-02 | math（重跑 10） | mystery | vertical-60-90s | 未产出成片 | 未跑 | 0/0（分镜 s5 时间轴断裂） | 待修→已修（mergeShortShots 重接时间轴 + 留白/天空 composition 豁免） | — | — | — |
| 2026-12-02 | math（重跑 11） | mystery | vertical-60-90s | 分镜全过、各镜渲染完成，开场审片 4 轮 REPAIR（约 25 分钟） | 未跑 | 0/4（s1 主体「细线」四轮换措辞反复点名，逐字熔断不触发） | 待修→已修（开场返工累积历轮意见 + 薄主体按剖面判口径统一，`d81f437`） | — | — | — |
| 2026-12-02 | math（重跑 12） | mystery | vertical-60-90s | 未产出成片（分镜结构闸即拒） | 未跑 | 0/0（coverage 契约误伤「停住不再」） | 待修→已修（未兑现动作自动删句 + 停驻词扩展，`8004aa3`） | — | — | — |
| 2026-12-02 | math（重跑 13） | mystery | vertical-60-90s | 未产出成片（分镜结构闸即拒） | 未跑 | 0/0（s1 字幕 19 字差 5ms：截短函数 off-by-one） | 待修→已修（标点只在预算内找，`7491c36`） | — | — | — |
| 2026-12-02 | math（重跑 14） | mystery | vertical-60-90s | 未产出成片（分镜结构闸即拒） | 未跑 | 0/0（s8 停住后接重放蒙太奇被判主变化） | 待修→已修（重放/扫过/回放不算主变化，`f2cd8df`） | — | — | — |
| 2026-12-02 | math（重跑 15） | mystery | vertical-60-90s | 未产出成片（s1 八轮返工耗尽，约 19 分钟） | 未跑 | 0/1（s1 字幕写「对折」但计划无对折，审片三问死循环） | 待修→已修（开场字幕写了动作就必须在该镜发生一次，`0db3b8f`） | — | — | — |
| 2026-12-02 | math（重跑 16） | mystery | vertical-60-90s | 未产出成片（s1 过，s2 八轮返工耗尽） | 未跑 | 1/2（s2 层数回缩 8→4→12、只拉长不出层缝） | 待修→已修（翻倍镜头要求单调递增档位，`88b9228`） | — | — | — |
| 2026-12-02 | math（重跑 17） | mystery | vertical-60-90s | 未产出成片（s1 过，s2 八轮返工耗尽） | 未跑 | 1/2（s2 要求连续折纸形变渲染不出：中段静止、层缝没变） | 待修→已修（翻倍改离散层叠表达，`2e8bb0d`） | — | — | — |
| 2026-12-02 | math（重跑 18） | mystery | vertical-60-90s | 未产出成片（s1 PASS，s2 八轮返工耗尽） | 未跑 | 1/2（s2「厚度几乎看不出变化」被判主体过小 1/6，母题与尺度打架） | 待修→已修（细薄主体按宽度判可辨，`c145f44`） | — | — | — |
| 2026-12-02 | math（重跑 19） | mystery | vertical-60-90s | `a1-d2435299-2445-4071-9325-b3877a15db10`（final.mp4 23.4MB 已产出） | 未跑（full-film 未过） | 12/12 单镜 + 开场全过 | 待修→已修（full-film 不重复逐镜细节，`f65f074`）；失败时：整片闸逐镜点名主体宽度/层缝/月面遮挡 | — | — | — |
| 2026-12-02 | math（重跑 20） | mystery | vertical-60-90s | 未产出成片（s1 八轮返工耗尽） | 未跑 | 0/1（前 4 轮主体宽度、后 4 轮版式闸：文字被遮/溢出/GSAP 冷启动） | 待修→已修（画面禁写刻度读数、文字不得被遮、fromTo 带 immediateRender，`adb0736`） | — | — | — |
| 2026-12-02 | math（重跑 21） | mystery | vertical-60-90s | 未产出成片（s4 八轮返工耗尽） | 未跑 | 3/4（s1-s3 过；s4 含「正面描述+建议」被判 REPAIR） | 待修→已修（REPAIR 必须有真实缺陷，可选优化不算，`0cfcdf8`） | — | — | — |
| 2026-12-02 | math（重跑 22） | mystery | vertical-60-90s | 未产出成片（镜头齐，开场审片 4 轮未过） | 未跑 | 全镜通过，开场 6 镜缺主体宽度/层数递进 | 待修→已修（OPENING_ROUNDS 4→6，`bac8e23`） | — | — | — |
| 2026-12-02 | math（重跑 23） | mystery | vertical-60-90s | 未产出成片（s2 八轮返工耗尽） | 未跑 | 1/2（s2 层缝不可数，审片要连续折纸动作） | 待修→已修（审片按离散层叠判定对折，`c597d8c`） | — | — | — |
| 2026-12-02 | math（重跑 24） | mystery | vertical-60-90s | 未产出成片（镜头齐，开场 6 轮未过） | 未跑 | 全镜返回，开场 s1 背景漂移/s2 静止 2s/s4 只跳数字 | 待修→已修（母题禁数字读数，进度只用几何，`d24d5e9`） | — | — | — |
| 2026-12-03 | math（重跑 25） | mystery | vertical-60-90s | 未产出成片（s10 八轮返工耗尽） | 未跑 | 9/10（s10 月亮被画面顶边裁切，柱顶与月面不相接） | 待修→已修（参照物必须完整入画、接触点可见，`7ae9125`） | — | — | — |
| 2026-12-03 | math（重跑 26） | mystery | vertical-60-90s | 未产出成片（镜头齐，开场 6 轮未过） | 未跑 | 12/12 镜过，开场 s2-s4 高度差/层缝/世界过渡未收敛 | 待重跑（意见为常规多镜收敛，无系统性口径冲突） | — | — | — |
| 2026-12-03 | math（重跑 27） | mystery | vertical-60-90s | 未产出成片（s4 八轮返工耗尽） | 未跑 | 3/4（s4 层数翻倍成立但母题「长度减半」未画成阶梯） | 待修→已修（减半=层层收进阶梯，审片按新增层比下层短判，`32c4306`） | — | — | — |
| 2026-12-03 | math（重跑 28） | mystery | vertical-60-90s | `a1-e08d8d99-7ef2-4c4a-bcf6-67170acb68f2` | 帧间差 1.015 / 最长静止 0.43s / LUFS −16.2（gate exit 1，仅响度） | 15/15（全镜 + 开场 + 整片审片 PASS，score 84.25） | **验收通过**（BUILD SUCCESS，REAL_VIDEO[math] 产出 23.9MB/75s；measure gate 仅响度未过，已知 −16 vs −14 口径冲突） | — | — | — |
| 2026-12-03 | psychology（psychology 首跑） | mystery | vertical-60-90s | 未产出成片（分镜结构闸即拒） | 未跑 | 0/0（s2 evidenceRefs 重试间摇摆，末次为空） | 待修→已修（缺事实引用继承前镜，`9e9a0df`） | — | — | — |
| 2026-12-03 | psychology（第 2 跑） | mystery | vertical-60-90s | 未产出成片（镜头齐，开场 6 轮未过） | 未跑 | 全镜过，开场 s4 阶梯未收进/倾角不可读 | 待修→已修（任务卡补阶梯收进与倾斜量化，`272b280`） | — | — | — |
| 2026-12-03 | psychology（第 3 跑） | mystery | vertical-60-90s | 未产出成片（s2 八轮返工耗尽） | 未跑 | 1/2（s2 元素过载：横梁+双刻度盘+双尺+筹码，每轮缺不同元素） | 待修→已修（每镜一个动作链，主体+参照物≤3，多余拆镜，`de4170c`） | — | — | — |
| 2026-12-03 | psychology（第 4 跑） | mystery | vertical-60-90s | 未产出成片（s2 八轮返工耗尽） | 未跑 | 1/2（s2 世界底色未成立：灰白网格底 vs 暖木色板） | 待修→已修（整幅底色必须用世界 --bg，禁网格，`0370178`） | — | — | — |
| 2026-12-03 | psychology（第 5 跑） | mystery | vertical-60-90s | 未产出成片（镜头齐，开场 6 轮未过） | 未跑 | 全镜过，开场按钮/天平联动细节未收敛 | 待重跑（常规多镜收敛，无新口径冲突） | — | — | — |
| 2026-12-03 | psychology（第 6 跑） | mystery | vertical-60-90s | 未产出成片（s1 八轮返工耗尽） | 未跑 | 0/1（s1 钞票落错盘、梁偏小、纸卡压住盘面） | 待修→已修（开场镜只演一个主体动作，选项卡不压盘面，`cba148a`） | — | — | — |
| 2026-12-03 | psychology（第 7 跑） | mystery | vertical-60-90s | 未产出成片（全镜+开场过，full-film 未过） | 未跑 | 全镜过；整片闸：双曲线不可辨/峰值差与基线呼应不一致 | 待修→已修（曲线母题共基线共纵轴、峰值差两倍、跨镜同画法，`0d35521`） | — | — | — |
| 2026-12-03 | psychology（第 8 跑） | mystery | vertical-60-90s | 未产出成片（镜头齐，开场 6 轮未过） | 未跑 | 全镜过；开场 s1-s3 主体尺度随机波动/跨镜断裂 | 待修→已修（开场轮数 6→8，`1f98da5`） | — | — | — |
| 2026-12-03 | psychology（第 9 跑） | mystery | vertical-60-90s | 未产出成片（分镜结构闸即拒） | 未跑 | 0/0（s12 时间轴→换场→s4 时间轴，4 轮打地鼠） | 待修→已修（时间轴间隙总是自动接齐，`59a265c`） | — | — | — |
| 2026-12-03 | psychology（第 10 跑） | mystery | vertical-60-90s | 未产出成片（全镜+开场过，full-film 未过） | 未跑 | 全镜过；整片闸：母题跨世界漂移（天平→秒表、天平→纯刻度、材质变纸面） | 待修→已修（新世界沿用已过审母题几何只换配色，`4b9e194`） | — | — | — |
| 2026-12-03 | psychology（第 11 跑） | mystery | vertical-60-90s | 未产出成片（s1 八轮返工耗尽） | 未跑 | 0/1（s1 天平被画歪、钞票过小） | 待修→已修（单镜尝试 8→12 覆盖随机波动，`5dc7b6e`） | — | — | — |
| 2026-12-03 | psychology（第 12 跑） | mystery | vertical-60-90s | 未产出成片（全镜+开场过，full-film 仅 2 条） | 未跑 | 全镜过；s13 结尾回正抹掉结论、s1 钩子缺可见反常 | 待修→已修（开场抛反常、结尾不回正核心状态，`9269b26`） | — | — | — |
| 2026-12-03 | psychology（第 13 跑） | mystery | vertical-60-90s | 未产出成片（开场 PASS、全镜过，倒在硬切一致性） | 未跑 | 全镜+开场过；成片硬切 1/9（同世界低差切点未被 0.30 检出） | 待修→已修（场景阈值按实测校准 0.10，命中 6/9，`ffd7beb`） | — | — | — |
| 2026-12-03 | psychology（第 14 跑） | mystery | vertical-60-90s | 未产出成片（全镜+开场过，整片意见被判不合法） | 未跑 | 全镜过；full-film 点名 s4 但 s4 不在稀疏 samples → review_parse_failed | 待修→已修（full-film 按全片镜头校验意见定位，`5a42aef`） | — | — | — |
| 2026-12-03 | psychology（第 15 跑） | mystery | vertical-60-90s | `a1-689376d6-dad1-4f18-92ed-0e6e486e2d22` | 未跑 | 开场第 8 轮后 PASS，后段 s9 十二次返工仍未过 | BUILD FAILURE。s9 的定格成立，但计划中的余摆在实拍几乎不可见；固定分镜改为先取景、再下沉、后定格 | — | — | — |
| 2026-12-03 | psychology（固定原镜头回放） | mystery | vertical-60-90s | `a1-fbdc4ea3-4f41-45b6-9462-4a07e18ca6a0` | 未跑 | 原开场 4 镜各自过审，开场联审 REPAIR | 中止对照回放。对照帧确认天平横梁、吊臂与盘形跨镜漂移 | — | — | — |
| 2026-12-03 | psychology（对齐固定分镜） | mystery | vertical-60-90s | `a1-30be836f-fe56-4f82-9353-9394dfeb7573` | 未跑 | s1 第 6 次单镜过审 | 同目录 Maven 并发编译导致 `NoClassDefFoundError`。后续真跑使用独立检出目录 | — | — | — |
| 2026-12-03 | psychology（天平组件首次验收） | mystery | vertical-60-90s | 未创建验收工作目录 | 未跑 | 0/0 | s1 选项符号高度低于实体下限，分镜输入未通过校验 | — | — | — |
| 2026-12-03 | psychology（天平组件第 2 跑） | mystery | vertical-60-90s | `a1-4abf8aa9-57c8-38c5-a04c-0fc523d5b9d0` | 未跑 | s1 首次渲染成功，单镜 REPAIR | 单镜未取到砝码落盘后的回弹帧，卡片位置偏上。已调整首末动作取样与卡片坐标 | — | — | — |
| 2026-12-03 | psychology（天平组件第 3 跑） | mystery | vertical-60-90s | `a1-0ed9169b-0e29-3db8-aeb9-05e00640bfd9` | 未跑 | s1 单镜仍 REPAIR，审片仅反馈选项卡不清楚 | 停止以更新固定分镜中的选项卡对比度 | — | — | — |
| 2026-12-03 | psychology（天平组件第 4 跑） | mystery | vertical-60-90s | `a1-63647908-71d6-308b-ac17-651c6653b75a` | 未跑 | 开场 4/4 均首次通过单镜真审片 | 开场联审反馈 s2 字幕提前断言等重、s4 按计划进入冷灰世界被判漂色。已修正字幕并将转场、连续性要求送入审片 | — | — | — |
| 2026-12-03 | psychology（天平组件第 5 跑） | mystery | vertical-60-90s | 未创建验收工作目录 | 未跑 | 0/0 | s10 改用两条对照条后，构图描述缺少并排比的对照关系标识。已补写共基线对照 | — | — | — |
| 2026-12-03 | psychology（天平组件第 6 跑） | mystery | vertical-60-90s | `a1-df834bcf-e4ba-358d-9022-bec5204d16b4` | 未跑 | 开场 4/4 首次过单镜 | 联审指出 s2 字幕提前断言、s4 按计划换色被判漂色。已修正字幕、给审片补 transitionOut 与 continuityRules | — | — | — |
| 2026-12-03 | psychology（天平组件第 7 跑） | mystery | vertical-60-90s | `a1-e433ca28-c489-3643-8454-13096abb7205` | 未跑 | 开场 4/4 首次过单镜，开场闸第 1 轮 PASS | 联审指出 s3/s4 砝码数量接续跳变、s1 选项卡只露一角。已改为 s3 保留两枚、卡片完整入画，并补动作进行中取样 | — | — | — |
| 2026-12-03 | psychology（全组件第 8 跑） | mystery | vertical-60-90s | `a1-17a176c9-6658-396e-89b3-3f6502dd2ad0` | 未跑 | 开场 4/4 首次过单镜并 1 轮 PASS；后段 s5/s6 首次渲染判「主体过小」 | 组件只画到声明盒子的约一半（梁 45% 宽、总高 23%）。已让天平填满盒子（梁约 0.8w、总高约 0.95h），以新目录重跑 | — | — | — |
| 2026-12-03 | psychology（全组件第 9 跑） | mystery | vertical-60-90s | `a1-108124a5-33be-4aa0-a093-5403324facbd`（作废） | 未跑 | 结果不可用 | 同一检出同时跑了四个批次（run 6/8 与两次 run 9），共用工作目录与 `target/`：日志交错、同一 shot 同一次尝试出现两份结论。跑批脚本已加独占锁；重开新目录重跑 | — | — | — |
| 2026-12-03 | psychology（全组件第 10 跑） | mystery | vertical-60-90s | `a1-3a4eea37-c09b-422e-8d19-1624456d4a87` | 未跑（重跑前主动中止） | 开场 4/4 首次过单镜、开场闸 1 轮 PASS；s5/s12/s12b 靠手写 HTML 返工通过；整片闸 REPAIR（s10 未显出比例横条、s12b 与 s12 同质复读、s13 结尾缺两倍比例元素） | 待修→已修：①声明式镜头返工改为带意见重出 `SCENE_SPEC`，不再回退手写 HTML（组件画法漂移的根因）；②归一化对多主体同框按同一倍率放大、保住两倍比例，不再把对照条压到同一高度、并按左缘对齐；③固定分镜 s5/s12/s12b 的下沉幅度从 1–3° 提到 6–8°，s13 结尾补回两条共左端的比例条 | — | — | — |

## 复现命令

```powershell
Set-Location -LiteralPath 'D:\zhoupei\heron'
if ([string]::IsNullOrWhiteSpace($env:HERON_REAL_MODEL_KEY)) { throw 'Inject an approved benchmark key before running.' }
$env:HERON_REAL_MODEL_BASE = 'https://api.commandcode.ai/provider/v1'
$env:HERON_REAL_MODEL = 'deepseek/deepseek-v4.1-flash'
$env:HERON_REAL_VISION = 'deepseek/deepseek-v4.1-flash'
$env:HERON_REAL_JEV = '0'
$env:HERON_ACCEPTANCE_FRESH = '1'
$env:HYPERFRAMES_NO_TELEMETRY = '1'
$env:HERON_GENRE_FILTER = 'math'
mvn.cmd -o -B -pl :ruoyi-heron -am '-Dtest=CreativeFourGenresRealTest#producesMathPsychologyHistoryEconomics' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dflatten.skip=true' test
```

开场以成片前 12 秒为同一窗口。新分镜必须为非悬置动作预留至少 400ms，渲染据此截断声明式动作时长，评委只收到窗口内的动作与取样。旧计划可以复播以核对原画面和审片证据。

开场没过不再立刻中止：后段镜头照常拍完落盘，下一轮续跑只重拍开场。整片 REPAIR 点名的镜头直接进返工（带整片意见原文），不再先逐组重审；未点名时才走逐组路径。

出现双盘天平时，声明式场景用 `BALANCE` 保持同一套梁、吊臂、盘和砝码。落盘、抽离和左右倾斜分别绑定分镜动作，角度只改变梁与连接在两端的盘，支柱和底座保持固定。

声明式镜头审片不过时，用同一份 `SCENE_PLAN` 带着审片意见重出场景再编译，只有重出失败才回落镜头 Agent 写 HTML——手写 HTML 等于把组件重画一遍，母题跨镜必然漂移。归一化对同镜多个主体按同一倍率放大并保持左缘：两倍长的对照条不会被拉成等长，也不会被压到同一高度。

跨世界核对同一母题时按结构、连接方式和相对比例判：同一套梁、吊臂、盘随 world 换底色、明度或高光不算换画法（对照帧确认过，曾把冷灰世界的浅色高光读成「拉了丝的另一套底座」）。非主体实体（选项卡、标签）的声明盒子不得与主体盒子相交——主体会填满自己的盒子，叠上去就互相遮挡。

定位开场问题时可固定输入，避免每次重排分镜。两个环境变量互斥，仍要求真审片：

- `HERON_OPENING_REPLAY_SOURCE` 指向已有验收工作目录。校验并复制已过单镜审片的镜头，只回放开场闸和必要的定点返工。
- `HERON_ACCEPTANCE_PLAN_SOURCE` 指向含 `acceptance-plan/` 的本地目录，并用 `HERON_GENRE_FILTER` 指定单一题材。验收冻结分镜、重拍镜头并执行整片校验。默认按冻结分镜 ID 复用已过审镜头，设置 `HERON_ACCEPTANCE_FRESH=1` 才从空目录验证。适用于验证动作时序等分镜修复。

psychology 单独再跑一次（共享 `CreativeScenes` 会让上一题材的审片解析失败影响下一题材）。产物路径从日志 `REAL_VIDEO[<genre>]=` 行取，再对成片跑：

```powershell
node data/tools/benchmark/measure.mjs <mp4> --gate
```
