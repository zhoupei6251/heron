---
一句话: mg-styles-15 — 15 套 Motion Design 风格参考母本（2026-12-02 收录）
runtime: three-rAF
portability: reference-only
---

# mg-styles-15 — 15 套 Motion Design 风格参考母本（2026-12-02 收录）

来源：[Vincentwei1021/mg-styles-15](https://github.com/Vincentwei1021/mg-styles-15)
@ upstream `main` commit `51703de5019bd945e8b1ffe1417f425615f9c144`（2026-11-29）。
15 套 MG 风格，每套 = 一支 10 秒成片 + 一份完整生成提示词 + 全部源码（画面网页 + audio.py 配乐 + cues.json 帧级 cue 表），全部由 Claude 写码产出。学习笔记见 `docs/plans/2026-12-02-mg-styles-15-study.md`。

**定位：参考母本，不是可直接渲染的模板。** 与本库其他三家同等待遇——导演/镜头创作从这里读手法，采纳必须适配 heron 的 `VisualDesignProfile` 令牌与 9:16 竖屏，禁止硬编码色值/字号/画幅。

## 结构

| 路径 | 内容 |
| --- | --- |
| `LICENSE` | 上游 MIT 许可副本（版权 Vincentwei1021） |
| `upstream-README.md` | 上游 README 原文（收录时改名避免与库内文档混淆） |
| `rubric.md` | 上游「AI 评审提示词」：contact sheet 采样 + 7 维打分 + 带时间码与具体参数的 fix 清单 |
| `template.md` | 上游「写一种新风格提示词」的四段模板（Style / Output / Route / Seed / Signature features） |
| `prompts/<style>.md` | 15 份完整提示词，每份 = 通用段（How to work / Rules / Craft checklist / 自评 / Deliver）+ 该风格专属的 Signature features |
| `demos/<style>/` | 每套风格源码：`index.html`（+ 部分套有 `js/`）、`audio.py`、`cues.json`、素材生成脚本（`tools/` / `work/` / `blender/`） |
| `harness/render.mjs` | 上游确定性渲染器：puppeteer-core 无头 Chrome 逐帧截屏 + ffmpeg 合成（页面需实现 `window.renderAt(t)` 纯函数契约） |
| `harness/preview.html` | 浏览器内逐帧 scrub 预览 |
| `lib/audio/` | mgaudio 音频合成库代码（numpy/numba，确定性输出；**不含** 56MB 的 VCSL 乐器样本 `samples/`） |
| `assets/fonts/` | 字体清单（README + fonts.css）；字体文件上游就不在仓库，本目录也不收录 |

## 每套风格目录一览

`01-flat-vector`（扁平矢量）、`02-line-art`（线条自描绘）、`03-isometric`（等轴 2.5D）、
`04-3d-render`（Blender 3D）、`05-cel-boil`（逐帧手绘/线条沸腾）、`06-collage`（拼贴剪贴）、
`07-liquid`（液态流动）、`08-morph`（形变）、`09-bauhaus`（几何构成/节拍驱动）、
`10-synthwave`（80s 复古/VHS）、`12-aurora-glass`（弥散渐变/玻璃拟态）、`18-hanazi`（综艺花字，**唯一 9:16 原生**）、
`19-paperclip`（回形针式贴纸科普）、`20-pixel`（像素风）、`22-hud`（赛博 HUD/FUI）。

## 与上游的差异（收录时剔除）

- `demos/*/assets/`（贴图、音效 wav、3D PLY 字形网格等演示素材）与 `demos/*/out/`（渲染时序调试 JSON）不收录。
- `lib/audio/samples/`（56MB CC0 VCSL 乐器样本）不收录。
- `videos/`（421MB 成片与封面）、`docs/`（README 配图）、`site/`（展示页）、`index.html`（展示页入口）不收录。
- 后果：**demo 源码在本目录不可直接渲染**——页面按仓库根路径引用 `/assets/*` 与 `/node_modules/*`（后者需在上游按其 `package.json` 安装），且字体上游本就缺。要跑原片请 clone 上游仓库。

## 许可

- 本目录源码、提示词、rubric/template：**MIT**（LICENSE 副本随目录收录；使用保留版权声明）。
- 上游第三方资产（VCSL 采样 CC0、HDRI、照片、Natural Earth 地图、SIL OFL 字形轮廓、highlight.js BSD-3）**未随目录收录**；如需取用回上游仓库按其 README「License」节核对。
- 字体文件上游不在仓库，各字体授权不同，不收录；`assets/fonts/README.md` 是清单。
