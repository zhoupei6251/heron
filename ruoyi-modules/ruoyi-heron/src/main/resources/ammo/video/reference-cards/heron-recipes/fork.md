---
name: fork
一句话: 分叉：两条路径向相反方向拉开，各自计数并长出不同高度的柱，用「差距」讲机会成本、复利、分叙的选择
适用: 展开拍里要把「选 A 还是选 B」讲成「越走越远」的镜头；两组数据起点相同、终点悬殊
时长: 3 到 5 秒
能量: 中高
标签: heron-recipes, fork, 分叉, 对比, GROW, SHIFT_X, count
runtime: gsap
portability: direct
---
## 意图
两个选择从同一个起点出发，数字从同一个值起跑，柱子一高一低、整列向两侧拉开。观众看到的是「差距在变大」，
而不是两个孤立的终值。治「主体过小」：柱子自己擑满主体框，不靠图标充数。

## 用法
```html
<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8"><link rel="stylesheet" href="tokens.css">
<script src="vendor/gsap.min.js"></script><script src="vendor/heron-kit.js"></script></head><body>
<div id="root" data-composition-id="shot" data-width="1080" data-height="1920" data-duration="4.2"></div>
<style>
html,body{margin:0;width:100%;height:100%}
#root{position:relative;width:100%;height:100%;background:var(--bg);color:var(--fg);font-family:var(--font-body);overflow:hidden}
#fork{display:flex;width:100%;height:100%}
.col{flex:1;display:flex;flex-direction:column;align-items:center;justify-content:space-between}
.head{text-align:center}
.num{font-size:92px;font-weight:900;line-height:1;white-space:nowrap}
.lab{margin-top:10px;font-size:40px;font-weight:700}
.bar{width:60%;height:30%;border-radius:12px}
#a .num,#a .lab{color:var(--accent)}
#a .bar{background:var(--accent)}
#b .bar{background:var(--fg)}
</style>
<script>
var tl = gsap.timeline({ paused: true });
var k = HeronKit.begin({ root: "#root", durationMs: 4200 });
k.backdrop();
var host = k.subject();
host.innerHTML = '<div id="fork">'
  + '<div class="col" id="a"><div class="head"><div class="num">0</div><div class="lab">选 A</div></div><div class="bar"></div></div>'
  + '<div class="col" id="b"><div class="head"><div class="num">0</div><div class="lab">选 B</div></div><div class="bar"></div></div>'
  + '</div>';
var a = host.querySelector("#a");
var b = host.querySelector("#b");
// 两列向两侧拉开（SHIFT_X 的幅度是自身宽度的比例，负为左）
k.motion(a, "SHIFT_X", { atMs: 600, durMs: 2400, amount: -0.12 });
k.motion(b, "SHIFT_X", { atMs: 600, durMs: 2400, amount: 0.12 });
// 柱子沿底边长高：一快一慢，终高比约 2.2 : 1.3
k.motion(a.querySelector(".bar"), "GROW", { atMs: 600, durMs: 2400, amount: 1.2 });
k.motion(b.querySelector(".bar"), "GROW", { atMs: 600, durMs: 2400, amount: 0.3 });
k.count(a.querySelector(".num"), { from: 100, to: 380, atMs: 600, durMs: 2400, suffix: "万" });
k.count(b.querySelector(".num"), { from: 100, to: 140, atMs: 600, durMs: 2400, suffix: "万" });
k.sweep({ atMs: 3000, durMs: 900, host: a });
k.mount(tl);
window.__timelines["shot"] = tl;
</script></body></html>
```

把标签、起始值、终值和两个 `GROW` 幅度换成本镜的数据；幅度比应大致等于终值比，否则柱子和数字会“说谎”。

## 已知坑
- `GROW` 的幅度是相对柱子自身高度的倍数，柱子初始高 30% × 终高 2.2 倍 ≈ 主体框 66%；调大初始高或幅度前先算一下，
  长过主体框会与顶部数字相撞。数字和柱子布局用 `space-between`，数字在顶、柱子在底，柱子向上长。
- 两列和列里的柱子都走 `k.motion`，它们是两个不同元素、各有一个写者，没有双写。不要再用 gsap 动列或柱子的 transform。
- `92px` 的「380万」约 270px 宽，列宽约 313px。终值位数多时按比例缩小字号。
- 比较的两侧不要用颜色以外的信息区分（选 A/B 标签已经提供），否则色弱观众会分不清。
- 两组数据起始值必须一致。起始值不同就不是「分叉」而是普通对比。

## 验证
`node data/tools/benchmark/verify-recipes.mjs`：骨架过 `hyperframes check`，再渲染 draft 并测帧间差与最长近静止。

验证记录：2026-12-01，kit sha256:2b8e752289aa（hyperframes 0.10.4 / gsap 3.15.1），check 通过，draft 渲染帧间差 0.327、最长近静止 0.33s、时长 4.2s。
