---
name: entropy
一句话: 有序到混乱：规整网格按序号确定性地散开，读数从 0 涨到 100，用「秩序崩塌」讲熵、趋势、失控
适用: 展开拍里讲「一开始整齐，慢慢失控」的过程：熵增、信息过载、组织膨胀、审美疲劳
时长: 3 到 5 秒
能量: 中高
标签: heron-recipes, entropy, 熵, 混乱, SHIFT_X, SHIFT_Y, ROTATE, count
runtime: gsap
portability: direct
---
## 意图
48 个小方块从整齐的网格出发，各自带着由序号算出来的坐标与角度散开，起步时刻错开。下方的读数同步从 0 涨到 100。
所有位置都是序号的纯函数，不用随机数，这样任意帧 seek 结果一致、重渲染不漂。

## 用法
```html
<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8"><link rel="stylesheet" href="tokens.css">
<script src="vendor/gsap.min.js"></script><script src="vendor/heron-kit.js"></script></head><body>
<div id="root" data-composition-id="shot" data-width="1080" data-height="1920" data-duration="4.2"></div>
<style>
html,body{margin:0;width:100%;height:100%}
#root{position:relative;width:100%;height:100%;background:var(--bg);color:var(--fg);font-family:var(--font-body);overflow:hidden}
#wrap{display:flex;flex-direction:column;width:100%;height:100%}
#field{position:relative;flex:1;display:grid;grid-template-columns:repeat(6,1fr);grid-template-rows:repeat(8,1fr);gap:10px}
#field i{display:block;border-radius:8px;background:var(--fg)}
#field i:nth-child(5n){background:var(--accent)}
#readout{height:130px;display:flex;align-items:center;justify-content:center;gap:16px;font-size:64px;font-weight:900;color:var(--fg)}
#readout .lab{font-size:42px;font-weight:700;color:var(--accent)}
</style>
<script>
var tl = gsap.timeline({ paused: true });
var k = HeronKit.begin({ root: "#root", durationMs: 4200 });
k.backdrop();
var host = k.subject();
var cells = "";
for (var n = 0; n < 48; n++) { cells += "<i></i>"; }
host.innerHTML = '<div id="wrap"><div id="field">' + cells + '</div>'
  + '<div id="readout"><span class="lab">无序度</span><span id="val">0</span></div></div>';
var field = host.querySelector("#field");
var items = field.querySelectorAll("i");
var fw = field.offsetWidth;
var fh = field.offsetHeight;
// 序号的纯函数：不用 Math.random，任意帧 seek 结果一致
function h(i, salt) { var x = Math.sin(i * 12.9898 + salt * 78.233) * 43758.5453; return x - Math.floor(x); }
for (var i = 0; i < items.length; i++) {
  var cell = items[i];
  var cw = cell.offsetWidth;
  var ch = cell.offsetHeight;
  var col = i % 6;
  var row = Math.floor(i / 6);
  // 目标位置落在网格区域内，不会出主体框
  var dx = (h(i, 1) * (fw - cw) - col * (cw + 10)) / cw;
  var dy = -((h(i, 2) * (fh - ch) - row * (ch + 10)) / ch);
  var at = 600 + Math.round(h(i, 3) * 900);
  k.motion(cell, "SHIFT_X", { atMs: at, durMs: 1500, amount: dx });
  k.motion(cell, "SHIFT_Y", { atMs: at, durMs: 1500, amount: dy });
  k.motion(cell, "ROTATE", { atMs: at, durMs: 1500, amount: (h(i, 4) - 0.5) * 3 });
}
k.count(host.querySelector("#val"), { from: 0, to: 100, atMs: 600, durMs: 2400, suffix: "%" });
k.mount(tl);
window.__timelines["shot"] = tl;
</script></body></html>
```

网格行列数和 48 个格子要一致；想讲「只有一部分失控」就把不散的格子跳过循环里的 `k.motion`。

## 已知坑
- 位移幅度用像素换算成格子自身尺寸的倍数；格子宽高必须在调用 `k.motion` 前已有布局，所以先写 `innerHTML` 再量尺寸。
- 48 个格子 × 3 个动作 = 144 条动作，每帧都重算。上浮到 100 个以上之前先量一下渲染时间。
- 格子目标会相互重叠，这就是「混乱」；但读数行在网格区域之外，文字不会被盖住，不要把读数行摆进 `#field`。
- 不要换成 `Math.random`：不确定的位置会让每次渲染的成片都不一样，返工和缓存都会失效。
- 只用了 `SHIFT_X/SHIFT_Y/ROTATE`。想让散开的格子变暗，再加 `FADE`，但透明度驱动要先确认读数与格子的对比仍然达标。

## 验证
`node data/tools/benchmark/verify-recipes.mjs`：骨架过 `hyperframes check`，再渲染 draft 并测帧间差与最长近静止。

验证记录：2026-12-01，kit sha256:2b8e752289aa（hyperframes 0.10.4 / gsap 3.15.1），check 通过，draft 渲染帧间差 1.049、最长近静止 0.57s、时长 4.2s。
