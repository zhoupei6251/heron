---
name: sweep
一句话: 扫光条：一条令牌色斜光带横扫主体容器，裁在容器内，只动 transform 与 opacity
适用: 「正在解析/校验/扫描」的过程镜头、揭示前的引导、重点高亮；“scan/sweep”在历史镜头里重写了 30 份
时长: 默认 1.0 秒
能量: 中低
标签: heron-kit, sweep, 扫光, 高亮
runtime: gsap
portability: direct
---
## 意图
用一条光「读」过主体：光带从左到右平滑走一趧，透明度按正弦起伏，进入和离开都不突兀。

## 用法
```js
k.sweep({ atMs: 1500, durMs: 1000 });                 // 最近一个 subject 的 host
k.sweep({ host: el, atMs: 800, widthRatio: 0.3, opacity: 0.5 });
```

## 参数表
| 项 | 默认 | 说明 |
|------|------|------|
| `host` | 最近的 `subject()` host，没有则根节点 | 光带裁在它里面 |
| `atMs` / `durMs` | 0 / 1000 | 扫一趧的起止 |
| `widthRatio` | 0.22 | 光带宽度占 host 宽的比例 |
| `opacity` | 0.4 | 峰值不透明度 |
| `clip` | true | 给 host 加 overflow:hidden |

## 已知坑
- 光带永远裁在 host 内。默认会给 host 加 `overflow:hidden`，需要溢出的子元素（阳影、引线）不要放在同一个 host；确实需要就传 `clip:false`。
- 一次调用只扫一趧。要往复多趧就多次调用并错开 `atMs`。
- 光带 z-index 14，低于文字层（20），不会压住字；但如果文字写在 host 里面且 z-index 低于 14，会被扫光盖住。
- 扫光不算「改变主体本身的动作」（≥ 10% 尺寸、位置或数量），仍要配 `motion`；只靠扫光审片会判「静止」。
- host 宽度在调用时测量，内容放好再调；光带颜色用 `var(--accent)`，不要再写死色值。
