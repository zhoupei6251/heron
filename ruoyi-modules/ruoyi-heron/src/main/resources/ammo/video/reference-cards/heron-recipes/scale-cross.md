---
name: scale-cross
一句话: 尺度穿越：宏观层大幅放大并淡出，微观层从大缩回原大并淡入，一次配合交接出「镇入另一个尺度」的感觉
适用: 从宏观讲到微观、从整体讲到细节的转折镜头；用一个镜头承担「再深一层」的叙事
时长: 3 到 5 秒
能量: 中高
标签: heron-recipes, scale-cross, 尺度, 穿越, PUSH, PULL, FADE
runtime: gsap
portability: direct
---
## 意图
同一个主体框里叠两层：宏观层越放越大直至淡出，微观层从超大缩回正常大小并淡入。两层的缩放在同一时刻交接，
观众读到的是连续的「走进去」，而不是两张图切换。治「画面静止」。

## 用法
```html
<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8"><link rel="stylesheet" href="tokens.css">
<script src="vendor/gsap.min.js"></script><script src="vendor/heron-kit.js"></script></head><body>
<div id="root" data-composition-id="shot" data-width="1080" data-height="1920" data-duration="4.2"></div>
<style>
html,body{margin:0;width:100%;height:100%}
#root{position:relative;width:100%;height:100%;background:var(--bg);color:var(--fg);font-family:var(--font-body);overflow:hidden}
#lens{position:relative;width:100%;height:100%;overflow:hidden;border-radius:24px}
.layer{position:absolute;left:0;top:0;right:0;bottom:0;display:flex;align-items:center;justify-content:center}
.ring{position:absolute;border:6px solid var(--fg);border-radius:50%}
.r1{width:92%;height:66%}
.r2{width:62%;height:44%;border-color:var(--accent)}
.r3{width:30%;height:21%}
#grid{display:grid;grid-template-columns:repeat(6,1fr);gap:22px;width:78%}
#grid span{display:block;aspect-ratio:1;border-radius:50%;background:var(--accent)}
#grid span:nth-child(3n){background:var(--fg)}
.chip{position:absolute;left:18px;top:18px;padding:8px 20px;border-radius:8px;background:var(--bg);color:var(--fg);font-size:40px;font-weight:700;z-index:20}
</style>
<script>
var tl = gsap.timeline({ paused: true });
var k = HeronKit.begin({ root: "#root", durationMs: 4200 });
k.backdrop();
var host = k.subject();
var dots = "";
for (var i = 0; i < 30; i++) { dots += "<span></span>"; }
host.innerHTML = '<div id="lens">'
  + '<div class="layer" id="macro" data-layout-allow-overflow><div class="ring r1"></div><div class="ring r2"></div><div class="ring r3"></div></div>'
  + '<div class="layer" id="micro" data-layout-allow-overflow><div id="grid">' + dots + '</div></div>'
  + '<div class="chip">放大 100 倍</div></div>';
var macro = host.querySelector("#macro");
var micro = host.querySelector("#micro");
// 两层在同一时刻交接：宏观继续放大并淡出，微观从 3 倍大缩回 1 倍并淡入
k.motion(macro, "PUSH", { atMs: 900, durMs: 1700, amount: 3 });
k.motion(macro, "FADE", { atMs: 900, durMs: 1700, from: 1, to: 0 });
k.motion(micro, "PULL", { atMs: 900, durMs: 1700, amount: 2 });
k.motion(micro, "FADE", { atMs: 900, durMs: 1700, from: 0, to: 1 });
k.sweep({ atMs: 2300, durMs: 900 });
k.mount(tl);
window.__timelines["shot"] = tl;
</script></body></html>
```

把 `.ring` 换成本镜的宏观主体，`#grid` 换成微观主体；交接时刻要留有 0.9 秒左右的前段，让观众先认出宏观。

## 已知坑
- 宏观放大 4 倍会超出主体框，靠 `#lens` 的 `overflow:hidden` 裁住，这一层必须保留。两个图层上的
  `data-layout-allow-overflow` 也不能删，否则版式检查会把这次有意的超出当成错误。
- 同一层同时有 `PUSH`/`PULL` 和 `FADE` 是设计内的用法：kit 把缩放与透明度合并写在同一个写者里。不要再用 gsap 动这两层。
- 标签 `chip` 用实心底色，是为了在彩色圆环上保持 4.5:1 对比。去掉底色会在交接的几帧里对比不足。
- 30 个圆点用 `aspect-ratio` 撑高：部分老内核不支持这个属性时，圆点会塌成一条线，请先用 `hyperframes check` 确认再进正式镜头。
- 「穿越」靠的是同时刻的反向缩放。两层错开时刻开始会露出「两张图在切」的感觉。

## 验证
`node data/tools/benchmark/verify-recipes.mjs`：骨架过 `hyperframes check`，再渲染 draft 并测帧间差与最长近静止。

验证记录：2026-12-01，kit sha256:2b8e752289aa（hyperframes 0.10.4 / gsap 3.15.1），check 通过，draft 渲染帧间差 1.27、最长近静止 0.57s、时长 4.2s。
