# 上限样片：无穷级数收敛（ceiling-math）

状态：2026-12-01 立。目的不是产出可用成片，而是量出「HTML/SVG/CSS/GSAP + HeronKit 能到哪」，
给验收一条「上限」线。好不好看以人工并排对比为准，自评不算数。

## 这条片是什么

- 题材：数学——`1/2 + 1/4 + 1/8 + … = 1`（无穷级数收敛）。纯几何表达，不需要素材图。
- 结构：24 秒竖屏 1080×1920，单 composition，情绪曲线按 35 → 55 → 72 → 100 → 30 走：
  悬念（0–4.5s 标题提问）→ 展开（4.6–13.4s 正方形逐块细分，读数推进）→ 高潮（14.5s「1」落定）→ 沉淀（17.6s 起收束一句）。
- 视觉手法：正方形按确定性几何无穷细分（第 i 块取剩余区域右半/上半，不用随机数，任意帧 seek 一致）、
  角光渐起、相机推近收敛角（kit PULL 5.2s）、背景双环慢转防静帧、kit sweep 扫光、窗口式多段 count。
- 音频：BGM《若如初见》（data/audio/bgm，media-start 12s 起播 24s，fade in/out），11 条 SFX 对齐动作时刻
  （whoosh 对入场、click 对每块落下、impact-bass 对「1」落定、chime 对揭晓、sparkle 对收束）。
  首版实测 −10.1 LUFS 超标，全线降 volume 后 −12.9，仍在 ±1 之外；BGM 0.55 已是下限，说明 SFX 还要再压。

## 怎么验证

```powershell
node data/tools/benchmark/measure.mjs data/benchmark/ceiling-math/ceiling-math.mp4 --gate
node data/benchmark/ceiling-math/snapshots.mjs data/benchmark/ceiling-math/ceiling-math.mp4 data/benchmark/ceiling-math/shots
```

`hyperframes check` 全段 0 错误；运动与响度门槛用 `measure.mjs --gate`（阈值见 docs/architecture/visual-benchmark.md）。

## 教训（已反馈回配方卡/后续镜头）

- **kit 必须 `k.mount(tl)`**：首版漏了这行，kit 的动作与计数全部停在 t=0，画面只有文字在动，
  帧间差 0.054。配方卡骨架里都有，手写新片时最容易漏。
- **同一元素只挂一条 `k.count`**：多条 count 每帧都在写 textContent，注册序在后的永远赢——
  12 条台阶式 count 叠加后，读数从第 0 帧就显示末值 0.9995。全程滚动用一条 from/to 表达。
- **`SHIFT_X/Y` 的 amount 是终点位移不是滑入**：动画结束元素停在偏移处。「从旁边滑进来」
  用它写会永久错位；元素入场用 FADE（kit 动词里没有「从偏移回到原位」，PULL 只管缩放）。
- `data-layout-allow-occlusion` 两套审计器读的方向不同：版式审计认**遮挡物**侧，对比度审计认**文字**侧，
  有意遮挡要两边都写（见 heron-recipes/reveal.md 已知坑）。
- 文字淡入用 `fromTo`（随机 seek 稳），压暗/退场用 `to`（避免 immediateRender 把末态提到 t=0）。
- **帧间差口径要分片型**：参考片 0.837 靠全画面快运动+硬切；慢节奏知识片全画面慢运动只有 0.3~0.4。
  0.6 这条线对「慢节奏单主体」的片会误伤，硬凑噪点只会让画面发脏。最终实测：本片 0.398（24s，
  最长近静止 0.43s、响度 −14.5 都达标；check 全段 0 错误）。

## 边界

- 这是人工手写样片，**不代表流水线能力**；它的价值是给出「这套渲染栈上限在哪」的对照物。
- 评审维度（构图/质感/节奏）在 docs/architecture/visual-benchmark.md 的 100 分表里，只作人工报告口径。
