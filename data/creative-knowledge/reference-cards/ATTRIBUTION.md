# 参考配方库（reference-cards）来源与授权

> 2026-11-26 收录。这里是**参考母本**，不是可直接渲染的模板——采纳路径见
> `docs/plans/obsolete/2026-11-26-visual-recipe-field-design.md` §四建工路径。

## 目录一览

| 目录 | 来源 | 许可 | 内容 |
| --- | --- | --- | --- |
| `hyperframes-registry/` | [heygen-com/hyperframes](https://github.com/heygen-com/hyperframes) 官方 registry（经 `hyperframes add` 拉取） | Apache-2.0 | 16 个 block + 15 个 component，自包含 HTML |
| `video-shotcraft/` | [Vincentwei1021/video-shotcraft](https://github.com/Vincentwei1021/video-shotcraft) `references/shots/` | Apache-2.0 | 125 张镜头配方卡（md）+ 分类体系 + 审美规则 |
| `huashu-art-motion/style-recipes/` | [alchaincyf/huashu-art-motion](https://github.com/alchaincyf/huashu-art-motion) `references/风格配方/` | MIT | 57 张艺术风格配方卡（每卡 = 风格提示词 + 代码实现记录 + 坑） |
| `huashu-art-motion/animation-grammar/` | 同上 `references/动画语法/` | MIT | 9 份解说语法（3b1b / Kurzgesagt / Vox / 白板 / kinetic type 等）；2026-12-02 复核上游 9febcec 无内容增量 |
| `mg-styles-15/` | [Vincentwei1021/mg-styles-15](https://github.com/Vincentwei1021/mg-styles-15) @ `51703de5`（2026-11-29） | MIT | 15 套 MG 风格参考母本：每套 = 完整生成提示词 + 全部源码（网页画面 + audio.py 配乐 + cues.json 帧级 cue 表），另含 AI 评审提示词（rubric.md）与风格提示词模板（template.md）；学习笔记 `docs/plans/2026-12-02-mg-styles-15-study.md` |
| `vibe-knowledge/` | [andyhuo520/vibe-knowledge](https://github.com/andyhuo520/vibe-knowledge) @ `c3a13a8`（2026-10-28） | MIT | know.js 组件参考母本、qa.py/fit_bgm.py/bgm_force.py 质检与音频工具、sources/facts JSON Schema、方法文档（六母版/精品标准/旁白对位/组件 API/时长/踩坑）；学习笔记 `docs/plans/2026-12-02-vibe-knowledge-study.md`。上游 NOTICE 排除的 still.jpg/示例视频/默认 BGM 未收录 |
| `papercraft/` | [xikhar/papercraft](https://github.com/xikhar/papercraft) @ `0419b9c`（2026-12-15，0.8.0） | MIT | 纸艺立体书风格参考母本：SKILL.md + 17 份 references + 6 个 JS 运行时（2D 无依赖 / 3D 需 three r187）+ 2D/3D 模板 + 参考脚本。剔除 assets/gallery 演示媒体（~15MB）与上游 tests；吸收判定见 `docs/architecture/github-reference-adoption.md` §9 |

## hyperframes-registry 子目录内容

blocks（整景，自画布尺寸）与 components（片段，继承宿主尺寸——**heron 竖屏优先看 components**，
见 `docs/plans/obsolete/2026-11-17-video-visual-upgrade-design.md` §4.6 的既定结论）：

- **数据类**：bar-chart-race、data-chart、chart-story、mk-line-graph、mk-progress-stat、
  animated-bar-chart、decline-chart、conic-progress-ring、count-up、number-wheel、world-map、us-map、spain-map
- **信息条 / 结尾卡**（talkcraft 人物互动卡的 Apache 等价物）：news-ticker、lower-third-bild、
  lt-clean-bar、lt-kicker-name、lt-side-rule、lt-soft-pill、lt-stack-bars、lt-dark-card、
  lt-accent-underline、social-proof-card、cta-lockup
- **对比 / 文本**：before-after-wipe、comparison-split、caption-pill-karaoke、beat-timeline、
  svg-stroke-trace、soft-blur-in、headline-slam

## 许可义务

- **Apache-2.0**（hyperframes、video-shotcraft）：保留 LICENSE 副本（已随目录收录）；
  改写后分发需保留版权与许可声明。产品代码使用无需开源 heron 本身。
- **MIT**（huashu-art-motion、mg-styles-15、vibe-knowledge、papercraft）：保留 LICENSE 副本（已随目录收录）；使用需保留版权声明。
  mg-styles-15 上游第三方资产（VCSL 采样、HDRI、照片、字体等）未随目录收录，取用前回上游仓库按其 README「License」节核对；
  vibe-knowledge 需遵守上游 NOTICE.md 排除清单（作者作品截图、默认 BGM、默认音色，均未收录）。
- **修改版 Apache-2.0**（hypit，附加多租户服务禁令与商业再分发禁令）：**不收录任何文件**，
  仅方法层借鉴（`docs/plans/2026-12-02-hypit-method-study.md`）；其核心卖点（换脸、搬运素材、复刻画面、文案洗稿）与 heron
  原创边界冲突，红线见该笔记。
- **禁收来源**：video-talkcraft 与 anything2explainer 为 **PolyForm Noncommercial 1.0.0**——
  商业使用需作者事先授权，**不收录其任何文件**。卡格式知识（字段集、已知坑写法、动效范围结构）
  属方法范畴，已通过设计文档消化（`2026-11-26-visual-recipe-field-design.md`）。

## 与 ADR 的关系

这些卡是 `data/recipes/*.json`（VisualRecipe）的**实现母本池**：建工 = 从这里选卡 → 按锚定模板
重皮 + 建内容接口 + 改时序 + 过骨架闸 → 同笔提交配方 JSON 与场景实现。components 继承宿主尺寸，
是竖屏模板的优先采纳形态；blocks 需要重排画布。
