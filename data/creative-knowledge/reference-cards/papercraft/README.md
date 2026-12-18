---
一句话: papercraft — 纸艺立体书（pop-up diorama）风格参考母本（2026-12-18 收录）
runtime: three-js+canvas-2d
portability: reference-only
---

# papercraft — 纸艺立体书风格参考母本（2026-12-18 收录）

来源：[xikhar/papercraft](https://github.com/xikhar/papercraft) @ upstream `main` commit
`0419b9c66057f4aa0a2a6e32846393755433b123`（Release 0.8.0，2026-12-15）。
一套「印刷卡纸剪出、沿合页从纸页上立起」的立体书风格：哑光纸、分层印刷、暗切边 + 受光亮唇边、
世界色软阴影、微距俯视镜头、合页过冲与纸感声音。产自一款已发行的 three.js 纸艺游戏。

**定位：参考母本，不是可直接渲染的模板。** 与 `mg-styles-15` 同等待遇——导演/镜头创作从这里读手法，
采纳必须适配 heron 的 `VisualDesignProfile` 令牌与 9:16 竖屏，禁止硬编码色值/字号/画幅。
首个可执行落地是 `data/creative-knowledge/recipes/paper-diorama/`（Canvas 2D 配方，不引本包运行时）。

## 结构

| 路径 | 内容 |
| --- | --- |
| `LICENSE` | 上游 MIT 许可副本（版权 xikhar） |
| `upstream-README.md` | 上游 README 原文（收录时改名避免与库内文档混淆） |
| `SKILL.md` | 方法总纲：材质模型 12 条、取材方向、纸艺规格、路由、工作流与检查 |
| `references/` | 17 份按需加载的风格圣经：`look`（材质/光/镜头）、`structures`（结构类型）、`mechanisms`（机构）、`motion`（合页运动）、`palettes`（配色）、`worlds`、`procedural-art`、`paper-ui`、`sound`、`formats`（画幅/安全区/导出）、`three-js`、`web-2d`、`engines`、`process`、`gallery`、`image-gen`、`media-generation` |
| `assets/lib/` | 6 个自包含运行时：`paperkit-2d.js`（Canvas 2D 纸面/切边/层印，无依赖）、`paperkit-3d.js`（three.js 纸材质/合页/PCSS 软阴影/微距后处理）、`paper-motion.js`、`paper-sound.js`、`paper-music.js`、`paper-life.js` |
| `assets/templates/` | `popup-3d`（three.js 固定骨架，可拍电影）、`popup-2d`（Canvas 2D 行走世界）、`structures.html`（合页结构样例） |
| `assets/examples/` | `countryside.js`、`built-ground.js` 两个完整场景，供阅读 |
| `assets/lights.json` | 按光照条件的灯光预设（key/fill/阴影色/雾） |
| `scripts/` | 6 个参考脚本：`capture.py`（无头截帧与 MP4）、`review_video.py`（联系表/循环接缝）、`measure.py`（外观量测）、`extract_cutouts.py`（色键抠图）、`ab_sheet.py`、`paper_textures.py`。**只作方法参考，不接入 heron 工具链** |

## 与上游的差异（收录时剔除）

- `assets/gallery/`（五套世界样片、range 方向帧、motion 转场 webp/mp4，约 15MB 演示媒体）不收录；
  `references/gallery.md` 中的样片路径因此失效，要跑原片或看样张请回上游仓库。
- 仓库根 `tests/`（Node/Python 浏览器测试，依赖 Playwright）不收录；heron 不运行这套运行时。
- `.gitattributes` / `.gitignore` 不收录。

## 许可

- 代码、文档、提示词：**MIT**（`LICENSE` 副本随目录收录；使用保留版权声明）。
- 上游第三方资产（演示图/视频、字体等）未随目录收录；如需取用回上游仓库核对各自许可。
- 本包未接入生产渲染链；`paper-diorama` 配方为 heron 自有实现（取法 paperkit-2d），归属见该配方 NOTES。
