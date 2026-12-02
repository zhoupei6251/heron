# mg-styles-15 学习笔记（2026-12-02）

对照仓库：[Vincentwei1021/mg-styles-15](https://github.com/Vincentwei1021/mg-styles-15) @ `51703de5019bd945e8b1ffe1417f425615f9c144`（2026-11-29，`--depth 1` 克隆）。
收录位置：`data/creative-knowledge/reference-cards/mg-styles-15/`（收录范围与剔除项见该目录 README）。
许可：**MIT**（LICENSE 原文核实过：`Copyright (c) 2026 Vincentwei1021`，标准 MIT 全文）；第三方资产（VCSL 采样、HDRI、照片、字体）未随目录收录，取用前回上游按其 README「License」节核对。

## 它是什么 / 与 heron 是否同栈

15 套 MG 动态设计风格，每套 = 一支 10 秒成片 + 一份完整生成提示词 + 全部源码，全部由 Claude 写码产出、经两轮「独立 AI 评审→按评审修改」。**与 heron 基本同栈**：画面是网页（SVG/Canvas/DOM + 少量 Three.js），`window.renderAt(t)` 纯函数逐帧绘制，headless Chrome 截帧，ffmpeg 合成——与 heron 的 HyperFrames/Playwright 渲染链同构，只借方法不换渲染器。配乐是 `audio.py`（mgaudio 库，numpy 合成，确定性输出）。

三个仓库级文件最有价值：

- `rubric.md` — 独立评审提示词（下文 §3）。
- `template.md` — 写一种新风格提示词的四段模板，明确要求 **Signature features 必须可检验**（写「cubic-bezier(0.34,1.56,0.64,1)、错峰 2–4 帧」，不写「动效要有弹性」）。
- `prompts/*.md` 15 份 — 通用段（How to work 五步 / Rules / Craft checklist / 自评打分 / Deliver）全风格一致，风格差异全部收进各自的 Signature features 段。

## §1 逐风格盘点

| # | 目录 | 手法一句话 | 对应失败点/闸 | 9:16 竖屏适配注意 | 建工价值 |
|---|---|---|---|---|---|
| 01 | `01-flat-vector` 扁平矢量 | 弹性 overshoot `cubic-bezier(0.34,1.56,0.64,1)` 三段式入场 + stagger 错峰 2–4 帧 + 色块擦除转场，**同一时刻只让一个主体动** | 画面静止；声明式场景的动作词汇 | 主体占比与安全区重定；色板走 World 令牌不抄片 | **高**：最通用的 recipeCards 实现母本 |
| 02 | `02-line-art` 线条动画 | stroke-dashoffset 自描绘 + 「上一图形尾线即下一图形起线」的一笔画叙事 + 线转面 | 声明式场景过审率低（句子→连续生长的动作） | 线宽 2–4px 在 1080 宽按比例缩放；长路径改纵向排布 | **高** |
| 03 | `03-isometric` 等轴 2.5D | SSR 公式（scale 86.6%→skew ±30°→rotate ∓30°）造等轴面 + y 序图层 + 楼房生长 + 前中后景 1:0.8:0.6 视差平移 | 数据证据的空间化表达；主体过小（微缩世界运镜） | 等轴网格重排为竖向；微缩主体放大居中 | 中：数据看板线可用 |
| 04 | `04-3d-render` 3D 渲染 | Blender/Cycles + SSS/AO/HDRI + 克隆阵列 | **备查**（heron 无 Blender 环节，换栈） | — | 低 |
| 05 | `05-cel-boil` 逐帧手绘 | 一拍二为主/快动作一拍一 + line boil（线条每 2 帧微抖）+ smear 拖影帧 + cel FX 点缀层 | 画面静止（boil 让静帧「呼吸」）；开场 0.5s 钩子 | 手绘粗线大主体天然适合竖屏 | **高**：反静止手法清单 |
| 06 | `06-collage` 拼贴剪贴 | 照片抠图白描边贴纸 + 半调网点 + 12fps 抽帧 + puppet 关节动画 | **备查**（依赖外部照片素材，heron 走纯代码/证据图） | — | 低 |
| 07 | `07-liquid` 液态流动 | 高斯模糊+阈值伪造 metaball 融合 + 波浪前沿转场 + 次级液滴延迟 2–3 帧 follow-through | 转场由元素带动（不用 crossfade）；画面静止 | 液流沿竖屏纵向主导 | 中 |
| 08 | `08-morph` 形变 | 顶点数一致/首顶点对齐 + 「A→中介简形→B」两段桥接 + 全程 10–15% squash&stretch 掩盖机械感 | 跨镜实体连续性的**画面表达**（形变=同一实体的最强视觉） | — | **高** |
| 09 | `09-bauhaus` 几何构成 | 位移=网格模数整数倍 + 节拍驱动一拍一个动作 + 旋转轴心三种交替 + 禁 overshoot | **拍点卡点验证**（拍点驱动几何运动是 CreativeBeatCheck 的直接参照） | 网格按竖屏重新推导 | **高** |
| 10 | `10-synthwave` 80s 复古 | 双层辉光 + RGB split + 扫描线 + 关键段抽帧 15fps 制造磁带卡顿 | **备查**（年代风格特技；「帧率故意不稳」与知识片稳定性要求冲突） | — | 低-中 |
| 12 | `12-aurora-glass` 弥散渐变/玻璃拟态 | 3–5 个大色斑 blur 80–150px 慢漂移 + backdrop-filter 玻璃卡 + 全局 3–5% 噪点防 banding | **备查**（慢气质与知识片节奏冲突；「噪点防 banding」一条通用可取） | — | 低-中 |
| 18 | `18-hanazi` 综艺花字 | 三层描边（填充+粗白边+彩外边/投影）+ overshoot 0→1.15→1.0 约 8 帧 + 逐字错帧 2 帧 + 情绪符号 + **比语音晚 2–3 帧出现** + 驻留期 wiggle 保活 | 声明式场景的「文字怎么演」；字幕/情绪标注层 | **唯一 9:16 原生**（1080×1920），花字安全区与字号即竖屏规格 | **高**：竖屏字幕层直接母本 |
| 19 | `19-paperclip` 贴纸科普 | 照片贴纸化粗白描边 + 超宽大画布摄像机平移缩放串信息点 + 图表生长/数字滚动 + **解说逐句驱动元素入场，每句必有新视觉元素** | **声明式场景过审率低**（逐句驱动=句子→动作的成熟行业实践）；数据证据表达 | 超宽画布在竖屏改「长画布纵向滚动」；画布放大即「主体不过小」的解法 | **高**：与 Vibe 知识视频最贴的知识区母本 |
| 20 | `20-pixel` 像素风 | 最近邻插值 + `steps()` 阶梯时序 + 8–12fps 精灵帧 + 三层视差 | **备查**（特定题材限定） | 像素网格竖屏 | 低 |
| 22 | `22-hud` 赛博 HUD | stroke-dashoffset 线框生长错帧 + conic-gradient 雷达 loop + 数字跳变 3–5 帧落定 + 锁定框收缩吸附 | 数据/趋势证据的表达词汇；画面静止（loop 元素保活性） | 横排 HUD 元素竖屏重排 | 中-高：数据看板线 |

## §2 对 heron 失败点的吸收（逐条）

**声明式场景过审率低（句子→画面动作知识缺）** — 两个可吸收格式：
1. prompts 通用段 How to work 第 1 步：**把每条签名特征映射到一个具体时刻**（"Map every signature feature above to a moment"）——heron 的分镜/场景契约可要求每句正文映射到一个具名动作时刻，而不是抽象的"有动作"。
2. 19-paperclip 的「解说逐句驱动元素入场」：每句必有新视觉元素，是知识区视频被验证过的句子→动作映射；其提示词把手法写成**带参数的可执行技法**（8–12px 白描边、ease 长曲线），不是形容词。

**主体过小 / 画面静止** — 可机器判的检查项（来自 rubric.md spec check，比审片主诉更早拦截）：
- `no unintended static spans`（无意外的静止段）——对应画面静止失败点，可进开场试片闸或审片的机器预检。
- `never open on more than 0.3 s of empty or black`（开场 0.5s 内必须有钩子）——开场试片闸的帧级检查清单候选。
- 静止≠死：05-cel-boil（boil）、18-hanazi（wiggle 保活）、22-hud（loop 元素）给「驻留但活着」的三种实现词汇；01 的「同一时刻只让一个主体动」给动作焦点纪律。
- 19-paperclip 的「大画布+摄像机平移缩放」是主体过小的结构化解法（画布放大、镜头取景），比逐镜调元素大小稳。

**世界色板不符** — 对照不吸收：各片 Creative seed 的 3–6 个具体色值是每支片自己的世界。可借鉴的是**格式**（每个风格声明有限色板并在 Signature features 里可检验），不是任何一组色值。heron 色彩世界仍走 World 硬校验。

**跨镜实体连续性** — 弱对应，部分备查：mg-styles 全部是 10 秒单镜头自包含片，没有跨镜状态管理。唯一相关是 08-morph 的形变表达（形变即"同一实体在变化"的画面语义）与 cues.json 的全局唯一帧号表（单表管全片事件时刻）。跨镜状态与实体连续性的主体知识仍需从别的来源补。

**审片 JSON 解析降级** — 备查（格式借鉴，不解决分隔符问题）：rubric.md 要求评审输出=分维度分数表 + critical 清单 + 按影响排序的 fix 清单，每条 fix 带 timecode / 可观察的 what / why / **带参数的 how-to**（缓动曲线、帧数、px、色值）。这正好是 heron「一句话说清毛病」评分项的成熟版式；但它不是 JSON，分隔符问题要靠 heron 自己的解析加固。

**拍点卡点验证** — 最大发现，见 §3 第 1 条。**画面与声音共读同一张帧级 cue 表**（cues.json：fps+bpm+帧号字典），audio.py 按 `T(k)=FR[k]/30` 取同一时刻下 SFX，画面按同一字典铺动作——「visual hits aligned with audio onsets」在产出侧就被结构保证了，不靠渲后校验。09-bauhaus 是节拍驱动的画面版。对应 heron 的 `BeatAnalysis`/`CreativeBeatCheck` 缺口：节拍时刻表有了，但**画面动作时刻还不是同一张可校验的帧级表**。

## §3 评审与返工（rubric.md 全文三步拆解）

1. **看片方式**：每 0.5s 抽 contact sheet + 最快动作与 hero moment 附近出 filmstrip + 5–8 个关键时刻全分辨率看细节——比「看一遍打分」更能定位 timecode；heron 的审片评委可参照这种采样口径。
2. **spec 硬检**：精确 10.00s、分辨率/fps、响度 ≈ −14 LUFS (±1)、true peak ≤ −1 dBTP、**无意外黑帧、无意外静止段、visual hits 对齐 audio onsets**——全是可机器判项，对应 heron 开场试片闸可扩的帧级检查。
3. **7 维 1–10 打分**（style_fidelity / concept_wow / motion_craft / design_typography / finish_texture / sound_sync / technical），锚定语义明确（5=合格学生作业、7=专业、8=4A 水准、9=获奖入围），并明说"多数首渲值 5–7，不许注水"。
4. **fix 清单纪律**：5–10 条按对最终观感的影响排序，每条=时间码+可观察毛病+为什么+带参数的怎么改；至少一条必须是提升 wow 而非打磨。
5. **返工防退化**：修改提示词要求「先保留版本 N」「不得退化评委点名的优点」「报告哪些 fix 应用了/跳过及原因」——正是 heron 审片返工闭环要的防退化条款，且与「返工意见要可执行」的既有口径同构。

## §4 明确不抄 / 不改

- **画幅与版式**：14 套是 1920×1080 横屏。只借手法、节奏与检查项，**不搬任何版式坐标**；9:16 的构图、字号、安全区按竖屏重新推导。18-hanazi 虽是 9:16 原生，其花字规格也只是字幕层参照，不是 heron 的 Profile。
- **不是 heron 的色彩世界**：任何一组的演示色板都不进 `VisualDesignProfile`/World 硬校验；mg-styles 只进参考母本池。采纳必过 Profile 令牌适配（同 reference-cards 目录 README 的定位声明）。
- **不换渲染器**：`harness/render.mjs`（puppeteer-core + ffmpeg）与 heron HyperFrames 链同构但独立，不引入；只把 `renderAt(t)` 纯函数契约当方法对照。
- **不引入 mgaudio**：Python 栈（numpy/numba/pedalboard）+ 56MB 采样不在 heron 依赖边界内；`lib/audio` 收录只为「同一 cue 表双读」的方法样本。heron 音频仍走 `BeatAnalysis`/BGM 现有链路。
- **不搬 demo 的可渲染性**：收录副本按仓库根路径引用 `/assets/*`、`/node_modules/*`，字体上游本就不在仓库——**收录目录不可直接渲染**，这是有意的（参考母本不是渲染模板）。
- **单镜头 ≠ 多镜叙事**：mg-styles 没有多镜状态、跨镜实体、分镜叙事，这些失败点不从本仓库借鉴，不硬凑。
- **风格不是 heron 产品线**：像素/合成波/玻璃拟态/拼贴这类强风格是「表达方式」候选，导演按题材选；不构成新的产线或固定 Profile（与 Vibe「一条产品线、多种表达」的定位一致）。

## §5 建工路径（对应 visual-recipe-field-design §四）

从参考母本到 recipeCards 实现母本的优先序（按 §1 表）：
1. **第一批**：19-paperclip（逐句驱动+图表生长）、18-hanazi（竖屏花字层）、01-flat-vector（弹性入场纪律）、09-bauhaus（节拍驱动）——每张卡按 template.md 的标准重写 Signature features（带参数、可检验），画幅/色板/字体全换 heron 令牌。
2. **第二批**：02-line-art、05-cel-boil、08-morph（转场与连续性词汇）。
3. **备查不入卡**：04-3d-render、06-collage、10-synthwave、12-aurora-glass、20-pixel——手法价值记录在本笔记，出现具体卡片缺口时再回上游源码。

验收口径沿用学习计划 §6：每条吸收都标注了对应的失败点或闸；对不上的已标「备查」，未硬凑。
