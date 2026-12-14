# Vibe 知识视频：旁白讲解模式与可看性改造设计

状态：2026-12-14 S1 已实施并合入 `dev`（分支 `feat/video-narration`），未真跑。
核对范围：`dev` `b9bde6a1c`。图文线同期在 `dev` 改代码，本设计只动 `video` 包、`domain.creative`、video 提示词与配置类，不碰 `kernel` / `intake` / `article`。
关联：[单线业务设计](2026-12-02-vibe-single-line-business-design.md)、[术语对齐](2026-12-02-vibe-terminology-and-model-alignment.md)、[导演契约（TTS 前置接缝）](2026-11-26-video-director-contracts.md)、[爆款架构体检](2026-12-04-vibe-hit-video-architecture-review.md)。

## 1. 目标（已与业务方确认）

> 在抖音单账号上，稳定发布 60–90 秒竖屏原创 Vibe 知识视频：观众 3 秒内停下、看完能用一句话说出「X 从 A 变成了 B」、愿意转给别人；每个数字可溯源。

| 层 | 状态 | 指标 |
| --- | --- | --- |
| 能出片 | 无人值守稳定出完整片 | 有效出片率（完整验收 / 跑次） |
| 值得看 | 前 3 秒停、中段不划走、结尾有收获 | 3s / 5s 留存、完播率、人工盲评「愿意看完」 |
| 会传播 | 看完想转、想评 | 转发率、评论数、播放中位数周环比 |

不放松证据与合规闸；发布仍人确认（业务规格 §3.10）。

## 2. 诊断（为什么「总欠缺一点」）

1. **系统优化的是「不被打回」，不是「有人看」。** Golden 登记册：math 28 跑出 1 条，psychology 15+ 跑 0 条；失败几乎全是画面正确性（主体过小、砝码跳变、比例条不可见）。审片判「有无缺陷」，判不了「好不好看」。
2. **注意力层只做了形式核验。** `HookPlan` / `AttentionContract` / `CoverBrief` / `RetentionCliff` / `loopBack` 已落地，但 `AttentionContract` 只核关键词一致，HookScore 明文「不参与 PASS/REJECT」。12-04 之后视频线提交几乎全是重构，登记册无新验收记录。
3. **提示词是规则堆，缺品味。** 创意 + 导演 + 审片提示词约 6.3 万字，以禁止项为主，正面样例只有教科书例子。
4. **声音是最大短板。** `narrative.md` 写「默认竖屏无旁白」，旁白是「需申请理由的例外」。抖音上跑得好的知识讲解几乎都靠人声留人；纯 BGM + 字幕要求画面信息密度极高，而画面恰恰是我们最不稳的环节。
5. **现有旁白通路设计上是坏的**（第 4 节要修的就是它）：
   - TTS 念的是**每镜字幕**（屏幕短句，≤80 字），不是讲解稿，听感是「读字幕」；
   - 分镜时间轴在 TTS **之前**按音乐定死，TTS 实测只回填 `audioSeconds`，镜头窗不随语音变，音画必错位；
   - `speakLines` 一次合成整段，拿不到逐句时长，无法按句对齐。

## 3. 决策：旁白是表达方式，不是新产品线

- 不新增 `biz_type` / `kind` / Pipeline / Profile。旁白属于「表达方式」的音轨维度，与看板/动画同级，由制作单 `expressionHints.narrationMode` 指定。
- 两种方式：
  - `voiceover`：讲解稿 → 逐句 TTS 实测 → 分镜按句窗排 → 人声为主、BGM 垫底；
  - `music`：现有纯 BGM + 字幕路径，行为不变。
- **谁来定（2026-12-14 修订）：默认 `auto`，由叙事模型按题材选**——理解依赖多步推理、带口径的数字、抽象类比、先猜再揭时选讲解（给出 `narrationReason`），画面自解释、量级冲击、节奏美感为看点时选纯配乐。判据写在 `narrative.md`「讲出来，还是看出来」。
- 优先级：制作单 `expressionHints.narrationMode` 人工指定 > 配置 `heron.production.creative-narration-mode` 锁定（`voiceover` / `music`）> 模型自选（`auto`，默认）。最终方式与理由写进 `narration_mode` 闸记录，可追溯是人定、配置锁还是模型选。
- 自动线与人工选题两个入口共用这条决策；编辑意图（`editorial.editorialIntent` / `storyAngle`）同时进叙事输入，变化句与钩子落在意图上（与图文线 `b9bde6a1c` 同一口径）。
- 只影响新任务，已冻结的 Run 按各自快照执行。

## 4. 旁白模式详细设计

### 4.1 新时序

```
director 阶段
  KnowledgeBrief(冻结) → 叙事方案 CreativeBrief(含 HookPlan)
    └─ voiceover 模式：
         讲解稿 VoiceScript（模型，creative-voiceover）→ VoiceScriptContract
         → 逐句 TTS + 拼接 → VoiceTrack（实测逐句窗，冻结）
         → CreativeBrief 以实测时长重冻结（durationMs = 语音末句 + 尾巴）
  → 配乐分析按该时长（MusicMap.durationMs 与成片一致，原契约不变）
visual 阶段（不变）
storyboard 阶段
  输入多一份 voiceTrack；镜头起点必须落在句起点上；字幕=讲解句，镜头 caption=屏幕要点
opening / scene / final（音频准备复用 VoiceTrack，不再二次合成）
混音：人声为主（musicMain=false），BGM 按现有 bgmGain 垫底
```

关键：**先有声音，后有画面**。这与导演契约文档「TTS 前置测音接缝」一致，此前创意线没落实。

### 4.2 契约对象（`domain.creative`，record，不建表）

```json
// VoiceScript：讲解稿（模型产出）
{ "lines": [ { "id": "l1", "text": "同一张纸，对折7次会比楼还高？", "beatRef": "b1",
                "factRefs": ["f1"], "pauseAfterMs": 400 } ] }

// VoiceTrack：实测音轨（Java 产出，冻结）
{ "voiceKey": "zh-CN-YunxiNeural", "rate": "+12%", "file": "narration.mp3", "totalMs": 68420,
  "lines": [ { "id": "l1", "text": "…", "startMs": 0, "speechEndMs": 2310, "endMs": 2710 } ] }
```

- `endMs` = 本句语音结束 + 句后停顿，下一句 `startMs` = 本句 `endMs`，全轨无缝平铺。
- 成片时长 `durationMs = round(totalMs + TAIL_MS)`，`TAIL_MS = 1500`（结尾回扣画面留白 + BGM 收尾）。

### 4.3 讲解稿契约 `VoiceScriptContract`（写稿阶段就拒，不烧 TTS）

| 检查 | 错误码 | 失败分类 |
| --- | --- | --- |
| 8–28 句；每句 4–40 字，无控制字符 | `voice_script_shape` | NARRATIVE |
| 开场机检（规则只在 `video/quality/OpeningCheck` 维护，由本契约调用）：第一句非空、≤ 14 可念字、无寒暄套话、至少一个钩子要素（数字 / 反常识 / 对比 / 提问且下一句留悬念；点名仅在 `hookPlan.type = identity_callout` 时算） | `hook_opening_empty` / `hook_opening_too_long` / `hook_opening_filler` / `hook_opening_no_hook`（取代 `voice_script_empty_opening`） | NARRATIVE |
| 第一句与 `hookPlan.hookText` 主体相交、数字一致 | `voice_script_hook_mismatch` | NARRATIVE |
| 年份、百分数、小数必须出现在冻结知识里（复用字幕数值闸） | `voice_script_unfrozen_claim` | EVIDENCE |
| `beatRef` 可解析，且每个叙事拍至少一句 | `voice_script_beat_uncovered` | NARRATIVE |
| `factRefs` 可解析；全稿至少引用一条事实 | `voice_script_fact_ref` | EVIDENCE |
| `pauseAfterMs` ∈ [0, 1200] | `voice_script_shape` | NARRATIVE |
| 总字数 ∈ [220, 460]（按 +12% 语速约 4.8 字/秒，预检 60–90s） | `voice_script_length` | NARRATIVE |

失败时带错误回灌重写，最多 3 次（与叙事/分镜的重试纪律一致）。

### 4.4 实测时长闸（TTS 之后）

- `durationMs` 必须落在输出规格 60 000–90 000ms；越界按差值算出「需增/删约 N 字」回灌讲解稿重写 1 次，仍越界则 `voice_track_duration` 拒（哪条闸：实测时长；哪段输入：VoiceScript；为什么：实测 X ms 超出 60–90s）。
- 拼接后整轨实测时长与逐句累加差 > 200ms → `voice_track_drift` 拒，不猜比例。

### 4.5 逐句 TTS（`VoiceTrackSynthesizer`，`video.media`）

- 每句单独调用 edge-tts（沿用 `voiceKey` 与 `voiceRate`），产出 `voice/line-NN.mp3`；逐句 ffprobe 取实测时长。
- 一次 ffmpeg `apad=pad_dur=<停顿>` + `concat` 重编码为 48k 单声道 `narration.mp3`（与静音轨同规格），落到现有 `VOICE_FILE`。
- 逐句时长是真值，不依赖 edge-tts 的 cue 字幕插值；这顺带解决了 `VideoNarrationTiming` 里「长 cue 只能猜比例」的老问题。
- 不并发合成（edge-tts 有限流风险），一条约 15 句 × 1–2s，可接受；后续可加并发上限 3。

### 4.6 分镜对齐（`CreativeContracts.validate` 按 `videoSpec.audioMode` 分支）

| 规则 | `NO_VOICE`（music） | `VOICE`（voiceover） |
| --- | --- | --- |
| 切点 | 卡音乐拍点 / 小节线（现状） | **镜头起点必须等于某句 `startMs`（容差 34ms）**；不再要求卡拍，动作仍可引用拍点 |
| 字幕阅读时间 | 字数 / 6 字每秒 + 600ms（现状） | 不校验（字幕由人声承载） |
| caption | 整句字幕 ≤80 字 | **屏幕要点 ≤16 字**，不烧成字幕；数值闸照旧 |
| 单镜时长 | ≥1000ms | ≥1000ms 且 ≤10 000ms（讲解节奏，每镜 1–3 句） |
| 末镜 | 收在 `durationMs` | 同左 |

分镜提示词在 `VOICE` 时附加「句窗表」（id / text / startMs / endMs），要求：每镜覆盖 1–3 句连续讲解；画面动作的 `timeMs` 落在说到对应关键词的那一句窗口内；揭示镜落在全片 65%–85%。

### 4.7 字幕与混音

- `VOICE`：字幕 VTT 由 `VoiceTrack.lines` 生成（每句一 cue，>18 字在逗号处按字数比切两段），烧录仍走 `SubtitleBurn`；镜头 caption 不进字幕。
- 混音走现有人声为主链路（`musicMain=false`：人声按实测响度增益、BGM 按 `bgmGain` 垫底、片尾 BGM 抬升），响度目标不变。
- `prepareAudio` 与 `VideoDeliveryOrchestrator` 的 `VOICE` 分支：有 `VoiceTrack` 时复用已合成音轨与句窗，不再调用 `speakLines`；没有（旧快照）时保持旧行为。

### 4.8 快照与兼容

- `State` 新增 `voiceScript`、`voiceTrack`（JsonNode）。旧快照读回 null → 走旧路径。
- `ExpressionHints` 新增 `narrationMode`（可空），保留旧构造器。
- `CreativeBrief.narrationReason` 在 voiceover 模式由系统写入「制作单指定讲解模式」，下游所有 `voiceRequired()` 分支自然生效，不改其语义。
- `VideoSpec.VERTICAL_NO_VOICE` 不变；VOICE 规格沿用 `CreativeDirector` 现有构造。

### 4.9 讲解稿提示词（`prompt/creative/voiceover.md`）

这是「品味」所在，写法与现有规则堆不同：**先给好样子，再给少量硬约束**。要点：

1. 角色：抖音知识讲解员，对一个人说话，不是对「大家」播报。
2. 结构：钩子（1–2 句，就是 `hookText`）→ 反常 / 冲突 → 机制分步（每步一个画面能演出来）→ 揭示（65%–85% 处）→ 回扣开头 + 一句可转发的话。
3. 句子：一句一个信息，8–22 字为主；口语，用「你」；设问后给 300–800ms 停顿；数字用阿拉伯数字并带单位与主体。
4. 禁止：问候开场、「接下来」「综上所述」类书面转场、结尾复述中段、补证据外的事实。
5. 一条完整的原创示范稿（示范句式，事实不得带入），配一条「弱稿 → 强稿」的对照。

### 4.10 上游提示词认识音轨方式

- 音轨方式在叙事方案**之前**解析，随输入 `narrationMode` 交给叙事模型；`narrative.md` 按方式分支：讲解模式钩子按「开口第一句」设计、每拍 1–4 句讲得清，不再写「默认无旁白」。不给方式时输入与旧版逐字节一致（旧快照哈希不变）。
- `storyboard.md`：输入带 `voice` 时明示「字幕时长 / 拍点切点」两条不适用，改为「声画同到」——说到关键名词或数字的那一句窗口里对应动作发生，画面不提前剧透、不滞后。
- 注意力契约无需改：讲解模式首镜 caption 取自首句台词，而首句已被 `VoiceScriptContract` 卡住与 `hookText` 主体、数字一致。

## 5. 可看性改造（后续切片，按顺序）

| 切片 | 内容 | 验收 |
| --- | --- | --- |
| S1（本次） | 旁白讲解模式：第 4 节全部 | 单测全绿；目标模块编译通过；真跑另行安排 |
| S2 | 审片与注意力闸认识旁白：创意审片与开场联审带句窗文本；`AttentionContract` 接受首句兑现；Golden 登记加 `narrationMode` 列 | 同题 music / voiceover 各 1 条进登记册 |
| S3 | P0 标尺：对标爆款 10 条逐秒拆解入参考卡（TrendLearn + rea-video）；盲评集（3 秒停 / 看完 / 想转）；旁白 A/B | 盲评「愿意看完」有基线数 |
| S4 | 提示词品味化：钩子 / 标题 3–5 候选 + 强模型两两比较；参考卡样例进叙事与讲解稿提示词；压缩禁止项 | HookScore 与人工盲评相关性可报告 |
| S5 | 出片率：闸分硬（事实/可读/合规）与软（美学建议）；单镜返工上限后整片降级交人看 | 有效出片率 ≥30% |
| S6 | 真实数据：人工确认发布，回填 5s 留存 / 完播 / 转发 / 评论，按 `narrationMode × hookType` 观察（<30 条只叫观察） | 有数据 |

外部借鉴（引入前核实仓库与许可）：`FunAudioLLM/CosyVoice`、`fishaudio/fish-speech`（S3 起评估替换 edge-tts 的情感音色）、`m-bain/whisperX`（TTS 回读质检）、`3b1b/videos`（讲解稿结构样本，只读不引引擎）。创作者样本：回形针 PaperClip、混知、小 Lin 说、李永乐老师——只拆方法，不复刻画面与文案。

## 6. 不做什么

- 不新开产品线、Pipeline、Profile、渲染引擎。
- 不做数字人 / 真人口型；不克隆他人声音。
- 不放松事实闸：讲解稿里的数字与字幕同一口径。
- 不改 `music` 模式现有判据（Golden 历史可比）。

## 7. 风险

1. **edge-tts 音色偏播音腔**，情绪起伏有限。S1 先验证结构收益，S3 再评估 CosyVoice 等。
2. **镜头起点锁句窗后，分镜模型更容易算错时间**：句窗表由 Java 给出精确数字，契约错误回灌已有 4 次重试机制兜底。
3. **默认改为 voiceover 会让新跑次与历史 Golden 不可直接比**：登记册按 `narrationMode` 分列（S2）。
4. 本设计未跑真片，S1 只保证契约与单测；效果以 S2/S3 真跑与盲评为准。
