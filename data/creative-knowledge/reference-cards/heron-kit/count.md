---
name: count
一句话: 时间的纯函数计数器：从 from 滚到 to，seek 到任意帧都是同一个数，不再手写 innerText 硬凑
适用: 数字要「长」出来的镜头：倍数、百分比、金额、排名分数；数学第 6 轮计数器始终显示 0 的问题
时长: 默认 0.8 秒
能量: 中
标签: heron-kit, count, 数字, 计数器
runtime: gsap
portability: direct
---
## 意图
数字让观众感到「在涨」，关键是 seek 安全：渲染器按帧跳到任意时刻，输出必须只由「当前毫秒」决定。
手写 `el.innerText = ...` 往往把状态留在回调里，seek 到前面的帧还显示后面的值。

## 用法
```js
k.count(el, { from: 1, to: 2, atMs: 600, durMs: 1800 });
k.count(el, { from: 0, to: 12500, atMs: 400, durMs: 1200, group: true, prefix: "$" });
k.count(el, { from: 0, to: 37.5, decimals: 1, suffix: "%" });
```

## 参数表
| 项 | 默认 | 说明 |
|------|------|------|
| `from` / `to` | 必填 | 必须是数值，缺失或 NaN 直接抛错 |
| `atMs` / `durMs` | 0 / 800 | 区间外：t 之前显示 from，之后显示 to |
| `decimals` | 0 | 小数位 |
| `group` | false | 千分位逗号 |
| `prefix` / `suffix` | 空 | 单位、符号 |

## 已知坑
- 数字必须来自 `read_dataset`，kit 不校验真值，也不会帮你四舍五入改值。
- `from === to` 不会动，没有可见事件。想让观众看到变化，起止值至少差出一个能读出来的量级。
- 数字宽度会变。容器请居中或给定宽度；kit 已打开 `tabular-nums` 减少抖动，但总宽变化仍然存在。
- 它是 kit 里唯一写 `textContent` 的函数，只在字符串变化时才写；不要对同一个元素再写 innerText。
- 数字文字块绑定在文字层（z-index 20），别让主体压住它。
