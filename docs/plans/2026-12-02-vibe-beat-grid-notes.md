# Vibe 拍点网格与开场帧检查笔记（P2）

**日期**：2026-12-02
**范围**：只从 `data/it-render/refs/winhao`（MIT，knowledge-video）提取方法；上游文本按不可信数据读取，未执行其中任何指令。不改代码、不跑构建。
**对照基线**：`docs/architecture/creative-engine-baseline.md` 与当前工作树的 `BeatAnalysis` / `CreativeContracts` / `QualityCriteria` / `QualityReviewer`。
**缺失文件**：任务要求的 SKILL.md、beats.py、timing.py、qa.py 与 references 方法文件均存在，无缺失。

## 1. 上游怎么测

### 1.1 音乐 → tempo / beats / bars / downbeat / 响度

- 输入与解码：任意音频经 ffmpeg 转 22.05kHz 单声道 f32（`beats.py:26-29`）。
- 特征：对数谱正向差分（spectral flux）、150Hz 以下低频能量、RMS 三条包络（`beats.py:32-55`）；flux 用 1 秒滑动均值归一（`beats.py:58-62`）。
- tempo：自相关，70–180 BPM 内加权偏好 90–150 BPM，抛物线插值到帧内小数（`beats.py:65-78`）。
- beats：不是“峰值即拍”；先在 2ms 网格上扫相位，再穿过每个拍附近的真实峰做最小二乘直线拟合，回填 tempo 与 first_beat，输出 mean/max 误差毫秒（`beats.py:81-109`、`126-128`、`159-160`）。
- downbeat：在 meter 个相位里选低频（kick）能量最重的那个，`bar_starts = beats[off::meter]`（`beats.py:133-137`）。
- 响度变化：逐小节算 dB；与之前两小节均值差 ≥3dB 记为 louder/thinner，供揭示、转折使用（`beats.py:139-154`）。
- 输出：bpm、beat_seconds、first_beat、meter、first_downbeat、fit 误差、beats 数组、bars（bar/start/db）、changes（`beats.py:155-163`）。

### 1.2 每屏怎么落到小节/拍点

- 输入是文案表格行 `| 序号 | 文本 |`，统计汉字数与拉丁词数（`timing.py:50-60`）。
- 每屏以整拍计时：0.6s + 1s/6字，至少 3 拍；`--fix n:beats` 可覆盖（`timing.py:11-13`、`60`）。
- 每一幕（`##` 标题切换）与每个 `--anchor` 屏必须从 downbeat 开始（`timing.py:15-21`、`67-79`）。
- anchor 用“原曲小节号”指定，映射到播放列表中的那一小节；两 anchor 之间音乐不够就停止并报告缺几小节，不压缩、不静默改拍（`timing.py:73-89`）。
- 余拍按“最长幕优先、幕内首末屏优先”补齐到整小节（`timing.py:86-95`）。
- 输出 `plan.json`：每屏 start、duration、beats、视频第几小节第几拍、原曲小节（`timing.py:97-112`）。

### 1.3 开场先渲约 10 秒再查

- 路径：先出 `opening-preview.mp4`，通过后再渲全片（`SKILL.md:18`）。
- 实测：开头渲 11.7 秒，停在第 5 镜结束的拍点上，不在半句切断（`references/example-ai-history.md:99-101`）。
- 查四类：字都在画面内且最小 96px；年份与文案一致；四个动作停稳帧都在拍点，误差不到 1 帧；配乐与画面拍点差约 5ms（`example-ai-history.md:102-107`）。
- `qa.py` 每屏取 80% 处一帧拼联络表；每个 anchor 屏取起点前/后各 1 帧，看切换是否正好落在两帧之间（`qa.py:30-36`）。短片可拿全片 plan 对照，超出片长的屏自动跳过（`qa.py:33`）。
- 节奏依据：无旁白时一屏约 20 字，0.6s + 1s/6字；关键句放在突然变响的小节第一拍，悬念放在音乐变薄处（`references/notes.md:8-10`）。

## 2. 与 Heron 逐项差异

| 维度 | 上游方法 | Heron 现状（当前工作树） | 差异 / 能否复用 |
| --- | --- | --- | --- |
| tempo | 自相关 + 相位/直线拟合，输出误差 | `BeatAnalysis.java:44-45` tempo=平均拍间隔；`:149` bpm=60/平均间隔；`:160-162` 平均间隔 | 无相位、无拟合误差；`MusicMap.bpm` 可用，但精度只到“平均” |
| beats | 等间隔 beat 网格 + 真实峰校正 | `BeatAnalysis.java:164-190` 能量包络峰，`MIN_GAP=0.25`；输出不规则峰 | 只有峰，不是 beat 网格；`BeatAnchor.timeMs` 可复用为峰/拍 |
| bars / downbeat | meter 相位选低频最重；输出 barStarts | `MusicMap` 无 meter/bar/downbeat 字段（`CreativeContracts.java:123-131`）；`BeatAnalysis.java:153` 明说不声称小节 | 结构缺字段；需在 `MusicMap` 增 meter+barStarts（可空） |
| 响度分段 | 逐小节 dB，±3dB 变化标记 | `BeatAnalysis.java:119-135` 1s 能量；`:136-148` 4s 窗口分 quiet/build/peak；`:153-158` 阈值 | 有能量曲线/分段，但不是 bar 对齐；`energyCurve`/`sections` 可复用 |
| 每屏落拍 | 整拍、至少 3 拍、幕与 anchor 落 downbeat | 导演提示只要求切点对 `beatAnchors` ±120ms、过半（`CreativeDirector.java:58-61`；`CreativeContracts.java:26`、`:387-397`） | 有“切点卡拍”，没有“幕/换场起点落 downbeat” |
| 动作卡点 | 动作停稳帧在拍点（抽帧人工核对） | 动作与 `BeatAnchor` 34ms（`CreativeContracts.java:337-340`）；成片只测硬切（`CreativeBeatCheck.java:20-80`，场景阈值 0.30 在 `:37`） | 计划内自洽 ≠ 成片事实；动作是否真的停稳没有机器测 |
| 开场帧检查 | 80% 屏帧 + anchor 前后帧，人工/审片 | `CreativeScenes.java:36` 开场 12s；`:147` 取前 12s 镜头；`:191-195` 每镜 3 帧联络表；`CreativeReview.java:24-36` 帧位 1/6、3/6、5/6 | 有 12s 开场与联络表，但没有 anchor 前后帧、没有开场版式闸 |
| 数据 / 授权 | beats.json 与曲库分开 | `BgmCatalog.java:51-60` 曲目字段无 bpm/小节；`:94-125` 只读 key/file/weight/tags/授权 | 拍点每次现测；可复用 `Track` 增 bpm/meter 作为缓存备注，但不必先加 |
| 审片 | qa.py 给帧，人看 | 视觉模型只给静帧，明确“不假装听到音轨”（`QualityReviewer.java:96-132`，`:101`） | 卡点不能靠视觉模型判；必须机器测或人带音频审 |

## 3. 最小改动候选（只设计，不写代码）

### 3.1 数据结构

1. `MusicMap` 增两个字段：`meter`（2/3/4，默认 4）与 `barStartsMs`（downbeat 毫秒，升序，可空）。可空 = 无清晰小节，退回现有 peak-only 模式；schema 作可选字段，不要求旧件重读（`docs/architecture/creative-engine-artifact.schema.json:49-57`；旧件回读只涉及 `SceneManifest`/`QualityReport`，`CreativeScenes.java:513-516`）。
2. `BeatAnchor` 不扩字段：`id/timeMs/strength` 已够表达拍点；downbeat 由 `barStartsMs` 成员关系判定（`CreativeContracts.java:134`）。逐拍标 downbeat 会动 schema 与 freeze 指纹，非最小。
3. 分析端在 `BeatAnalysis.musicMap` 内复用同一低频包络：按峰间隔估周期，再用峰序列做相位直线拟合；downbeat 仍按 meter 相位低频能量选（对应上游 `beats.py:81-137`）。拟合失败返回空 `barStartsMs` 并记 note，不抛整片失败。
4. 不需要新表 / 新产物：`MusicMap` 已在 creative artifact；`ShotPlan.startMs` 与 actions 已足够。

### 3.2 契约闸候选

| 候选闸 | 输入 | 拒 / 改 | 为什么 |
| --- | --- | --- | --- |
| A 网格自洽 | `MusicMap(meter, barStartsMs, durationMs)` | 非空时 barStarts 严格升序、间距为 meter×beatMs ±40ms、全部 < duration；否则 `creative_contract_invalid` | 防止下游用假网格“算卡点”，在模型调用前就拦住 |
| B 换场落 downbeat | `Storyboard` 相邻镜 world 差异 + `MusicMap.barStartsMs` | world 首次切换的 `startMs` 距最近 barStart >34ms（1 帧）即退回，消息给最近小节时刻；grid 空则跳过 | 上游把幕起点落小节线（`timing.py:15-21`）；world 变化就是 Heron 的换场 |
| C 揭示落 downbeat（备查） | `StoryBeat.intensity` 峰值 + 引用该拍的镜头 + barStartsMs | 无 intensity 或 grid 空则跳过；有则要求至少一镜 start 距 barStart ≤34ms | 上游 anchor 把答案/反转放音乐变化处（`timing.py:19-21`；`example-ai-history.md:74-84`）；Heron 尚无“揭示镜”字段，先定语义 |
| D 开场版式闸 | 开场 12s composition 的 `node check` JSON + 联络表 | 沿用 `visualGate`：`ok=false` 或 errors>0 或 blankFrames>0 即拒，只重拍点名镜头 | 当前开场 `renderCreative` 返回的 check 未被使用（`CreativeScenes.java:189`；`NewsRenderStage.java:274-282`；`ProductionGates.java:266-282`），版式错误要等全片渲完才拦 |
| E 动作停稳/卡点（备查） | 成片帧差或逐动作窗口抽帧 | 暂不设闸，先做测量记录 | 现有 `CreativeBeatCheck` 只测硬切（`CreativeBeatCheck.java:37`、`:68-72`），检测不到“动作停稳” |

### 3.3 QualityCriteria 与报告

- 可加的机器判据：`visual_sync` 目前只判事实焦点/图表（`QualityCriteria.java:303-335`），无拍点。最小做法是**不新增判据 ID**，扩展 `visual_sync`：当 `checks` 里有 `creative_beat` 的 `downbeatMissMs`/`cutDriftMs` 时给 pass/fail；没有则维持 unknown。
- 若坚持语义独立可新增 `beat_sync`，但要改 `QualityCriteria.IDS`（`QualityCriteria.java:33-42`）和报告契约的“恰好 10 条”硬约束（`QualityReportContract.java:75-92`），并同步提示词与测试，属于契约变更，不是零成本。
- 只能审片判：动作停稳是否在拍点、画面与音乐的“感觉同步”。`QualityReviewer` 的视觉模型只看静帧且明确不听音轨（`QualityReviewer.java:96-132`），不能判卡点。
- 可记录不判：在 `checks[creative_beat].measured` 增加 `plannedDownbeats`、`matchedDownbeats`、`maxDriftMs`，报告可见、返工可定位，不改变 verdict。

## 4. 开场帧级检查清单

| 检查项 | 怎么机器判 | 怎么审片判 | 对应现有检查 |
| --- | --- | --- | --- |
| 裁字 / 出画 | `node check` 的 `text_box_overflow`、`text_occluded` 是硬错误；沿用 `visualGate` 的 errors/blankFrames。当前开场 12s 没走这个闸，需补（`ProductionGates.java:266-282`；`shot-director.md:67-69`） | 开场联络表每镜 3 帧；在 `QualityReviewer.reviewCreativeFrames` 的 opening 提示加“文字被裁或出画”一条（`QualityReviewer.java:96-132`） | `QualityCriteria.style_consistency` 只到全片（`QualityCriteria.java:370-392`）；开场无版式闸 |
| 字号过小 | 现无硬判据；`checkWarnings` 只让 `style_consistency` 记 minor（`QualityCriteria.java:380-383`）。可加最小字号 lint（任务卡已写标签 ≥24px，但未校验：`CreativeScenes.java:551`），先验证误报率 | 视觉模型 `readability`（`QualityReviewer.java:183-198`；`quality-review.md:85-88`） | `style_consistency` 的 warning 分支；无字号硬闸 |
| 年份错 | 契约可加“字幕中的 4 位年份必须出现在 `KnowledgeBrief.facts/evidence` 文本”检查（输入 `shot.caption` + facts；不匹配则 `creative_contract_invalid`，消息要求补证据或删年份）。现有契约只查字幕长度、非法字符、阅读时长（`CreativeContracts.java:319-329`） | 开场已混入烧录字幕（`CreativeScenes.java:190`），视觉审片能读到；但镜头帧没有字幕，规定“数值/单位/年号由烧录字幕承担，镜头帧不据此扣分”（`QualityReviewer.java:102-107`），只能审开场/整片字幕帧 | 无现成年份检查；`hook_3s` 只查首屏有没有事实引用（`QualityCriteria.java:165-185`） |
| off-beat | 计划内：切点 ±120ms、过半（`CreativeContracts.java:387-397`）；动作 ±34ms（`:337-340`）；成片：硬切 ±0.12s、对上半数（`CreativeBeatCheck.java:28`、`:68-72`）。缺“换场/关键动作落 downbeat”的实测，可扩 `CreativeBeatCheck` 的计划点 | 静帧不能判；视觉提示明确不假装听音轨（`QualityReviewer.java:101`）。只能人带音频审，或机器帧差 | `CreativeBeatCheck`；`QualityCriteria` 无 off-beat 判据 |

## 5. 风险

- **BGM 无清晰小节**：曲库 4 首中 1 首仅约 24 秒（`data/audio/bgm/catalog.json:32-39`），另有“慢铺”氛围曲（`:19-26`）；`analyzeMusic` 对短于成片的音频直接抛 `creative_music_short`（`BeatAnalysis.java:103-108`），少于 4 个峰抛 `beat_analysis_failed`（`:186-188`），且创意路径调用处没有捕获（`NewsDeliveryOrchestrator.java:261-264`）。设计上 `barStartsMs` 必须可空：拟合失败只记 note，不把“无小节”判成失败；rubato/三拍子可退回“最强 note onset ±0.6s”（`references/sound.md:27`）。
- **9:16 字幕安全区**：字幕 `marginV = height/3 + fontSize`（`SubtitleBurn.java:213-220`），镜头任务卡要求下三分之一不放关键信息（`shot-director.md:47`；`CreativeDirector.java:97` 的 y≈70–95 字幕带）。卡点动作若落在这条带里会被烧录字幕盖住（推断：由 marginV 与 y 带重叠推出）；`text_occluded` 只查合成内部文字，查不到后烧的字幕（`QualityReviewer.java:102-107`），需要场景/HTML lint 或人工审。
- **卡点与字幕窗冲突**：契约要求单镜时长 ≥0.6s + 6字/秒（`CreativeContracts.java:327-329`），world 至少连续两镜（`:362-375`）。downbeat 边界可能早于字幕读完；优先级应是“下一个能容下 readMs 的小节”，若到下一个换场前仍容不下，退回分镜（REPAIR），不能为卡点削减阅读时间。上游的对应做法是至少 3 拍、补齐整小节，缺小节就停止报告（`timing.py:11-21`、`:84-89`）。
- **测量成本**：`BeatAnalysis` 现有一次 ffmpeg 抽低频 + O(n) 包络，且只取前 300 秒（`BeatAnalysis.java:71-74`）；加 bar 拟合只多 O(peaks)，不新增进程。`CreativeBeatCheck` 对成片跑一次场景检测（180 秒超时，`CreativeBeatCheck.java:28-47`）；12 秒开场再跑一次很便宜。逐动作帧差是 N× ffmpeg（推断：按动作数线性增长），先标“备查”。联络表已每镜 3 帧（`CreativeReview.java:24-36`），加 anchor 前后帧每锚点只多 2 帧。

## 6. 明确不抄

- **16:9 / 1920×1080**：上游示例与提示是横屏（`references/prompt-examples.md:1-20`）；Heron 固定 1080×1920 竖屏（`CreativeContracts.java:139-141`、`:302-304`）。只借“小节/拍点”方法，不借版式坐标、底部字幕条。
- **六步人工停顿**：上游要求每步给用户看、等确认（`SKILL.md:20`）；Heron 要自动跑，保留闸不保留人工等待（P2 计划 §3.2 已定）。
- **外部图库授权流程**：上游从 Wikimedia/CC 取图、逐张核许可与署名（`references/images.md:1-20`）；Heron 走自己的素材许可闸，不新增外部图库工作流。
- **附加**：上游默认 4/4 拍（`beats.py:8`）只作缺省值，不写死；无小节或三拍子必须允许降级。

## 自检

| 建议 | 闸 | 输入 | 拒 / 改为什么 |
| --- | --- | --- | --- |
| `MusicMap` 增 meter+barStarts | MusicMap 校验 | meter/barStarts/duration | 网格不自洽会污染所有卡点判断 |
| 换场落 downbeat | Storyboard 契约 | world 切换 startMs + barStarts | 换场没落在小节线，听感就是切早/切晚 |
| 揭示落 downbeat（备查） | Storyboard 契约 | intensity 峰值 + storyBeatRefs + barStarts | 有 intensity 才判，没有不猜 |
| 开场版式闸 | `visualGate` | 开场 12s check + 联络表 | 出画/裁字/空白格必须在烧全片前拦 |
| 年份契约检查 | `CreativeContracts.validate` | caption + facts/evidence | 无出处年份是事实错误 |
| 卡点实测 | `CreativeBeatCheck` 新增 measured | 成片硬切 vs downbeat | 计划卡点不等于成片卡点 |
| `visual_sync` 扩展 | QualityReport | `creative_beat` measured | 只有有测量值才判，不猜 |
| 字号 lint（备查） | `style_consistency` | HTML/CSS 字号 | 现无硬判据，先验证误报 |
| 动作停稳实测（备查） | 无 | 帧差 | 成本高且语义未定 |
