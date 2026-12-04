# 从 `renderAt(t)` / `seek(t)` 迁到 GSAP 时间轴

Heron 的镜头是**声明式场景 + 冻结时间轴**：`creative-scene.js` 读 `#scene-spec` 的 JSON，用 `gsap.timeline({paused:true})` 把每个动作挂上去，渲染器按时刻 `seek`。参考卡里的外部实现大多不是这个形状，直接照抄会被版式闸拦下。

## 两种契约差在哪

| 维度 | `renderAt(t)` / `seek(t)`（参考卡常见写法） | Heron 的 GSAP 时间轴 |
| --- | --- | --- |
| 驱动 | `requestAnimationFrame` 自己跑循环 | `timeline.seek(ms)`，由渲染器调用 |
| 时间源 | 读 `performance.now()` 或外部 `t` | 只用 `timeline` 的播放头，不读时钟 |
| 状态 | 全局变量累加，重复调用可能叠加 | 每个动作是 `fromTo`/`to`，同刻重复 seek 结果相同 |
| 文字 | 常在 canvas 里 `fillText` | 全部在 DOM 层，canvas 不画字 |
| 首帧 | 依赖第一次 rAF | 必须显式 seek 到 0 才有一帧 |

**硬红线**：出现 `requestAnimationFrame` 就是 Error（`requestanimationframe_in_composition`）。渲染器在冷 worker 里按时刻抓帧，rAF 驱动的画面永远追不上。

## 改写四步

1. **拆状态**：把 `renderAt(t)` 里的 `t` 换成「动作进度」。原来 `if (t > 0.4) x = lerp(...)` 这种分支，改成一条带 `durationMs` 的动作。
2. **换驱动**：删掉自己的 rAF 循环和 `performance.now()`；把每段变化写成 `timeline.to(state, {..., duration, ease}, startSeconds)`。
3. **对齐时刻**：`startSeconds` 来自 `Action.event` 对应的 `ShotPlan.actions[i].timeMs - shot.startMs`，除以 1000。不要自己估秒数。
4. **交出首帧**：保证 `seek(0)` 能画出完整初始状态；不要在 `window.onload` 之后再补一次绘制。

## 最小例子

参考卡的写法（不能直接用）：

```js
function renderAt(t) {
  requestAnimationFrame(() => renderAt(t + 0.016));
  ctx.clearRect(0, 0, w, h);
  const p = Math.min(1, t / 2);
  ctx.fillRect(0, h - 200 * p, 80, 200 * p);
}
renderAt(0);
```

改写成 Heron 的形状：

```js
var spec = JSON.parse(document.getElementById('scene-spec').textContent);
var timeline = gsap.timeline({ paused: true });
// 一个实体 = 一个状态对象；绘制只读状态，不读时钟。
var state = { grow: 1 };
timeline.to(state, { grow: 2.4, duration: 2, ease: 'power2.out' }, 0);
window.__timelines.shot = timeline;
```

绘制函数里用 `state.grow` 算高度，`seek(ms)` 时 `timeline.seek(ms / 1000)` 后重绘。这样同一时刻重复 seek 的像素完全一致，抽帧比对才立得住。

## 什么时候只能标 `reference-only`

参考卡如果满足任一条，就不要逐字抄，只读它的手法与坑清单：

- 出现 `requestAnimationFrame`、`performance.now()`、`setInterval`
- 依赖 CDN 外链（`three.min.js`、`lottie.min.js`、字体 CDN）
- 在 canvas 里 `fillText` 画正文
- 需要 WebGL / Shader / `PerspectiveCamera`

前三条对应 `portability: rewrite-required`（手法可用，实现重写）；第四条对应 `reference-only`（连实现思路都要换，只能借构图与节奏）。
