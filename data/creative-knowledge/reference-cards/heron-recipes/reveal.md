---
name: reveal
一句话: 揭示：答案被一块遮罩盖住，遮罩划开的同一刻数字跳出来并落一次脉冲，治「悬念拍画面静止」
适用: 悬念拍、反直觉结论的揭晓；要让观众先等、再看到「最终那个数」的镜头
时长: 3 到 5 秒
能量: 中
标签: heron-recipes, reveal, 揭示, 悬念, count, PULSE
runtime: gsap
portability: direct
---
## 意图
「先隐藏答案，再通过动画逐步揭开」。遮罩不只是转场，它让观众在前 1.2 秒默认有东西被藏起来，
揭开那一刻的数字跳动与脉冲才显得是一件事。只用 HeronKit 现有原语：`subject`、`motion`、`count`、`sweep`。

## 用法
```html
<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8"><link rel="stylesheet" href="tokens.css">
<script src="vendor/gsap.min.js"></script><script src="vendor/heron-kit.js"></script></head><body>
<div id="root" data-composition-id="shot" data-width="1080" data-height="1920" data-duration="4.2"></div>
<style>
html,body{margin:0;width:100%;height:100%}
#root{position:relative;width:100%;height:100%;background:var(--bg);color:var(--fg);font-family:var(--font-body);overflow:hidden}
#frame{position:relative;width:100%;height:100%;overflow:hidden;border-radius:16px}
#answer{position:absolute;left:0;top:0;right:0;bottom:0;display:flex;flex-direction:column;align-items:center;justify-content:center}
#answer .num{font-size:210px;font-weight:900;line-height:1;color:var(--accent);white-space:nowrap}
#answer .cap{margin-top:28px;font-size:46px;font-weight:700;color:var(--fg)}
#cover{position:absolute;left:0;top:0;right:0;bottom:0;background:var(--fg);border-radius:16px}
</style>
<script>
var tl = gsap.timeline({ paused: true });
var k = HeronKit.begin({ root: "#root", durationMs: 4200 });
k.backdrop();
var host = k.subject();
host.innerHTML = '<div id="frame"><div id="answer" data-layout-allow-occlusion><div class="num">0</div><div class="cap">真正的答案</div></div><div id="cover" data-layout-allow-occlusion></div></div>';
var num = host.querySelector(".num");
var answer = host.querySelector("#answer");
var cover = host.querySelector("#cover");
// 遮罩划开：向右移出 1.05 倍宽度，由 frame 的 overflow:hidden 裁掉
k.motion(cover, "SHIFT_X", { atMs: 1200, durMs: 700, amount: 1.05 });
// 答案从暗到亮，揭开后带一次脉冲
k.motion(answer, "FADE", { atMs: 1100, durMs: 600, from: 0.15, to: 1 });
k.motion(answer, "PULSE", { atMs: 1900, durMs: 500, amount: 0.12 });
k.count(num, { from: 0, to: 62, atMs: 1300, durMs: 1500, suffix: "%" });
k.sweep({ atMs: 2600, durMs: 900 });
k.mount(tl);
window.__timelines["shot"] = tl;
</script></body></html>
```

把 `62`、`%` 和两处文字换成本镜的结论即可；时间点按本镜时长等比调，揭开要落在镜头前 1/3 到 1/2。

## 已知坑
- 遮罩故意盖住答案，`data-layout-allow-occlusion` 要写在**两边**：`#answer` 和 `#cover` 都带。实测版式检查只认遮挡物
  及其祖先上的属性，对比度检查只认文字侧的属性，只写一边过不了全部检查（先写一边、报错、再补另一边的来回已替你踩过）。
  只在确实有意遮住文字的这一组元素上写，不要写到根上。
- 遮罩和答案都交给了 `k.motion`，两者的 transform 从此归 kit 写；不要再对它们调 gsap 的 x/y/scale。
- 遮罩没有被裁住就会露在主体框外：`#frame` 的 `overflow:hidden` 不能删。
- `PULSE` 的幅度会被 kit 抓到下限 10%，要更轻的脉冲请改用 `PUSH` 加短时长，不要传 0.05。
- 数字字号 210px 时 `62%` 约占宽 380px，三位数以上请同比例缩小，否则会撑出主体框。
- 这是一个骨架而不是成品：配色全部读令牌，世界换了骨架不用改。

## 验证
`node data/tools/benchmark/verify-recipes.mjs`：骨架过 `hyperframes check`，再渲染 draft 并测帧间差与最长近静止。结果见文末记录。

验证记录：2026-12-01，kit sha256:2b8e752289aa（hyperframes 0.10.4 / gsap 3.15.1），check 通过，draft 渲染帧间差 0.745、最长近静止 0.67s、时长 4.2s。
