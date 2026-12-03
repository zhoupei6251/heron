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
| 每镜重试次数 | 按 shot 汇总 |
| 模型与渲染耗时 | 日志内时间戳 |
| 失败定位 | 首个失败镜与原因；全过写 — |
| 结论 | 基线达标 / 待修（写明哪条闸） |

## 已知口径冲突（登记时必须两列都记）

Java 混音目标为 −16 ±1 LUFS，而 `measure.mjs` 的 gate 要求 −14 ±1 LUFS。真实验收通过后仍可能被 measure gate 判失败；这是两条独立闸，不因一方通过而放宽另一方。

## 记录

| 日期 | 题材 | 语法 | 规格 | 工作目录 | measure | 单镜通过率 | 结论 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 2026-12-02 | math | mystery | vertical-60-90s | `a1-e89d62a7-538b-41eb-9eb1-e4c40e1c8a55` | 未跑（未产出成片） | 0/1（s1 六轮全 REPAIR） | 待修→已修（悬置契约+审片豁免+mystery s1 上限，`a508bdd`） |
| 2026-12-02 | math（重跑 1） | mystery | vertical-60-90s | `a1-30775834-a6ce-4646-8381-c719dec187c6` | 未跑（未产出成片） | 1/2（s1 attempt2 PASS；s2 六轮全 REPAIR） | 待修→已修（并排比必须写明左右两主体，`composition` 单主体被契约退回；s2 失败时：三格重复同一纸叠、无可见层数变化） |
| 2026-12-02 | psychology | mystery | vertical-60-90s | `a1-603d2755-95a5-4e4d-8c4c-1ad83fff9d76` | 未跑（未产出成片） | 0/1（s1 六轮全 REPAIR） | 待重跑（同上；失败时：天平先静后动与材质厚度多轮不收敛） |
| 2026-12-02 | math（重跑 7） | scale-journey | vertical-60-90s | `a1-`（见 rerun7 日志） | 未跑（未产出成片） | 2/3（s1/s2 过审；s3 八轮全 REPAIR） | 待修→已修（s3 类 composition/actions 缺口，coverage 契约） |
| 2026-12-02 | math（重跑 8） | scale-journey | vertical-60-90s | `a1-7c081d93-7460-4c6c-aa87-904dc334e2e3` | 未跑（未产出成片） | 0/1（s1 八轮：视觉↔版式闸打地鼠） | 待修→已修（任务卡补「accent 禁用于小字，WCAG 4.5:1」；失败时：SVG 小字用 accent 对比 4.05:1） |
| 2026-12-02 | math（重跑 9） | mystery | vertical-60-90s | 未产出成片（分镜结构闸即拒） | 未跑（未产出成片） | 0/0（coverage 契约误伤） | 待修→已修（composition 否定式「纸柱尚未堆叠」不算动作承诺，`5c06299`） |
| 2026-12-02 | math（重跑 10） | mystery | vertical-60-90s | 未产出成片 | 未跑 | 0/0（分镜 s5 时间轴断裂） | 待修→已修（mergeShortShots 重接时间轴 + 留白/天空 composition 豁免） |
| 2026-12-02 | math（重跑 11） | mystery | vertical-60-90s | 分镜全过、各镜渲染完成，开场审片 4 轮 REPAIR（约 25 分钟） | 未跑 | 0/4（s1 主体「细线」四轮换措辞反复点名，逐字熔断不触发） | 待修→已修（开场返工累积历轮意见 + 薄主体按剖面判口径统一，`d81f437`） |
| 2026-12-02 | math（重跑 12） | mystery | vertical-60-90s | 未产出成片（分镜结构闸即拒） | 未跑 | 0/0（coverage 契约误伤「停住不再」） | 待修→已修（未兑现动作自动删句 + 停驻词扩展，`8004aa3`） |
| 2026-12-02 | math（重跑 13） | mystery | vertical-60-90s | 未产出成片（分镜结构闸即拒） | 未跑 | 0/0（s1 字幕 19 字差 5ms：截短函数 off-by-one） | 待修→已修（标点只在预算内找，`7491c36`） |
| 2026-12-02 | math（重跑 14） | mystery | vertical-60-90s | 未产出成片（分镜结构闸即拒） | 未跑 | 0/0（s8 停住后接重放蒙太奇被判主变化） | 待修→已修（重放/扫过/回放不算主变化，`f2cd8df`） |
| 2026-12-02 | math（重跑 15） | mystery | vertical-60-90s | 未产出成片（s1 八轮返工耗尽，约 19 分钟） | 未跑 | 0/1（s1 字幕写「对折」但计划无对折，审片三问死循环） | 待修→已修（开场字幕写了动作就必须在该镜发生一次，`0db3b8f`） |
| 2026-12-02 | math（重跑 16） | mystery | vertical-60-90s | 未产出成片（s1 过，s2 八轮返工耗尽） | 未跑 | 1/2（s2 层数回缩 8→4→12、只拉长不出层缝） | 待修→已修（翻倍镜头要求单调递增档位，`88b9228`） |
| 2026-12-02 | math（重跑 17） | mystery | vertical-60-90s | 未产出成片（s1 过，s2 八轮返工耗尽） | 未跑 | 1/2（s2 要求连续折纸形变渲染不出：中段静止、层缝没变） | 待修→已修（翻倍改离散层叠表达，`2e8bb0d`） |
| 2026-12-02 | math（重跑 18） | mystery | vertical-60-90s | 未产出成片（s1 PASS，s2 八轮返工耗尽） | 未跑 | 1/2（s2「厚度几乎看不出变化」被判主体过小 1/6，母题与尺度打架） | 待修→已修（细薄主体按宽度判可辨，`c145f44`） |
| 2026-12-02 | math（重跑 19） | mystery | vertical-60-90s | `a1-d2435299-2445-4071-9325-b3877a15db10`（final.mp4 23.4MB 已产出） | 未跑（full-film 未过） | 12/12 单镜 + 开场全过 | 待修→已修（full-film 不重复逐镜细节，`f65f074`）；失败时：整片闸逐镜点名主体宽度/层缝/月面遮挡 |
| 2026-12-02 | math（重跑 20） | mystery | vertical-60-90s | 未产出成片（s1 八轮返工耗尽） | 未跑 | 0/1（前 4 轮主体宽度、后 4 轮版式闸：文字被遮/溢出/GSAP 冷启动） | 待修→已修（画面禁写刻度读数、文字不得被遮、fromTo 带 immediateRender，`adb0736`） |
| 2026-12-02 | math（重跑 21） | mystery | vertical-60-90s | 未产出成片（s4 八轮返工耗尽） | 未跑 | 3/4（s1-s3 过；s4 含「正面描述+建议」被判 REPAIR） | 待修→已修（REPAIR 必须有真实缺陷，可选优化不算，`0cfcdf8`） |
| 2026-12-02 | math（重跑 22） | mystery | vertical-60-90s | 未产出成片（镜头齐，开场审片 4 轮未过） | 未跑 | 全镜通过，开场 6 镜缺主体宽度/层数递进 | 待修→已修（OPENING_ROUNDS 4→6，`bac8e23`） |
| 2026-12-02 | math（重跑 23） | mystery | vertical-60-90s | 未产出成片（s2 八轮返工耗尽） | 未跑 | 1/2（s2 层缝不可数，审片要连续折纸动作） | 待修→已修（审片按离散层叠判定对折，`c597d8c`） |
| 2026-12-02 | math（重跑 24） | mystery | vertical-60-90s | 未产出成片（镜头齐，开场 6 轮未过） | 未跑 | 全镜返回，开场 s1 背景漂移/s2 静止 2s/s4 只跳数字 | 待修→已修（母题禁数字读数，进度只用几何，`d24d5e9`） |
| 2026-12-03 | math（重跑 25） | mystery | vertical-60-90s | 未产出成片（s10 八轮返工耗尽） | 未跑 | 9/10（s10 月亮被画面顶边裁切，柱顶与月面不相接） | 待修→已修（参照物必须完整入画、接触点可见，`7ae9125`） |
| 2026-12-03 | math（重跑 26） | mystery | vertical-60-90s | 未产出成片（镜头齐，开场 6 轮未过） | 未跑 | 12/12 镜过，开场 s2-s4 高度差/层缝/世界过渡未收敛 | 待重跑（意见为常规多镜收敛，无系统性口径冲突） |
| 2026-12-03 | math（重跑 27） | mystery | vertical-60-90s | 未产出成片（s4 八轮返工耗尽） | 未跑 | 3/4（s4 层数翻倍成立但母题「长度减半」未画成阶梯） | 待修→已修（减半=层层收进阶梯，审片按新增层比下层短判，`32c4306`） |
| 2026-12-03 | math（重跑 28） | mystery | vertical-60-90s | `a1-e08d8d99-7ef2-4c4a-bcf6-67170acb68f2` | 帧间差 1.015 / 最长静止 0.43s / LUFS −16.2（gate exit 1，仅响度） | 15/15（全镜 + 开场 + 整片审片 PASS，score 84.25） | **验收通过**（BUILD SUCCESS，REAL_VIDEO[math] 产出 23.9MB/75s；measure gate 仅响度未过，已知 −16 vs −14 口径冲突） |
| 2026-12-03 | psychology（psychology 首跑） | mystery | vertical-60-90s | 未产出成片（分镜结构闸即拒） | 未跑 | 0/0（s2 evidenceRefs 重试间摇摆，末次为空） | 待修→已修（缺事实引用继承前镜，`9e9a0df`） |
| 2026-12-03 | psychology（第 2 跑） | mystery | vertical-60-90s | 未产出成片（镜头齐，开场 6 轮未过） | 未跑 | 全镜过，开场 s4 阶梯未收进/倾角不可读 | 待修→已修（任务卡补阶梯收进与倾斜量化，`272b280`） |
| 2026-12-03 | psychology（第 3 跑） | mystery | vertical-60-90s | 未产出成片（s2 八轮返工耗尽） | 未跑 | 1/2（s2 元素过载：横梁+双刻度盘+双尺+筹码，每轮缺不同元素） | 待修→已修（每镜一个动作链，主体+参照物≤3，多余拆镜，`de4170c`） |
| 2026-12-03 | psychology（第 4 跑） | mystery | vertical-60-90s | 未产出成片（s2 八轮返工耗尽） | 未跑 | 1/2（s2 世界底色未成立：灰白网格底 vs 暖木色板） | 待修→已修（整幅底色必须用世界 --bg，禁网格，`0370178`） |
| 2026-12-03 | psychology（第 5 跑） | mystery | vertical-60-90s | 未产出成片（镜头齐，开场 6 轮未过） | 未跑 | 全镜过，开场按钮/天平联动细节未收敛 | 待重跑（常规多镜收敛，无新口径冲突） |
| 2026-12-03 | psychology（第 6 跑） | mystery | vertical-60-90s | 未产出成片（s1 八轮返工耗尽） | 未跑 | 0/1（s1 钞票落错盘、梁偏小、纸卡压住盘面） | 待修→已修（开场镜只演一个主体动作，选项卡不压盘面，`cba148a`） |
| 2026-12-03 | psychology（第 7 跑） | mystery | vertical-60-90s | 未产出成片（全镜+开场过，full-film 未过） | 未跑 | 全镜过；整片闸：双曲线不可辨/峰值差与基线呼应不一致 | 待修→已修（曲线母题共基线共纵轴、峰值差两倍、跨镜同画法，`0d35521`） |
| 2026-12-03 | psychology（第 8 跑） | mystery | vertical-60-90s | 未产出成片（镜头齐，开场 6 轮未过） | 未跑 | 全镜过；开场 s1-s3 主体尺度随机波动/跨镜断裂 | 待修→已修（开场轮数 6→8，`1f98da5`） |
| 2026-12-03 | psychology（第 9 跑） | mystery | vertical-60-90s | 未产出成片（分镜结构闸即拒） | 未跑 | 0/0（s12 时间轴→换场→s4 时间轴，4 轮打地鼠） | 待修→已修（时间轴间隙总是自动接齐，`59a265c`） |
| 2026-12-03 | psychology（第 10 跑） | mystery | vertical-60-90s | 未产出成片（全镜+开场过，full-film 未过） | 未跑 | 全镜过；整片闸：母题跨世界漂移（天平→秒表、天平→纯刻度、材质变纸面） | 待修→已修（新世界沿用已过审母题几何只换配色，`4b9e194`） |
| 2026-12-03 | psychology（第 11 跑） | mystery | vertical-60-90s | 未产出成片（s1 八轮返工耗尽） | 未跑 | 0/1（s1 天平被画歪、钞票过小） | 待修→已修（单镜尝试 8→12 覆盖随机波动，`5dc7b6e`） |
| 2026-12-03 | psychology（第 12 跑） | mystery | vertical-60-90s | 未产出成片（全镜+开场过，full-film 仅 2 条） | 未跑 | 全镜过；s13 结尾回正抹掉结论、s1 钩子缺可见反常 | 待修→已修（开场抛反常、结尾不回正核心状态，`9269b26`） |
| 2026-12-03 | psychology（第 13 跑） | mystery | vertical-60-90s | 未产出成片（开场 PASS、全镜过，倒在硬切一致性） | 未跑 | 全镜+开场过；成片硬切 1/9（同世界低差切点未被 0.30 检出） | 待修→已修（场景阈值按实测校准 0.10，命中 6/9，`ffd7beb`） |
| 2026-12-03 | psychology（第 14 跑） | mystery | vertical-60-90s | 未产出成片（全镜+开场过，整片意见被判不合法） | 未跑 | 全镜过；full-film 点名 s4 但 s4 不在稀疏 samples → review_parse_failed | 待修→已修（full-film 按全片镜头校验意见定位，`5a42aef`） |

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

psychology 单独再跑一次（共享 `CreativeScenes` 会让上一题材的审片解析失败影响下一题材）。产物路径从日志 `REAL_VIDEO[<genre>]=` 行取，再对成片跑：

```powershell
node data/tools/benchmark/measure.mjs <mp4> --gate
```
