---
name: motion
一句话: 主体动作词汇：10 个动词、只动 transform 与 opacity、幅度自动钛到 10% 以上，治「画面静止」与「没有可见事件」
适用: 让主体有尺寸、位置、角度或透明度变化的所有镜头；审片高频意见「帧间几乎一样」「节拍闪烁不算事件」
时长: 每个动作 0.1 秒起，默认 0.6 秒
能量: 中高
标签: heron-kit, motion, 动作, GROW, PUSH, SHIFT
runtime: gsap
portability: direct
---
## 意图
把「至少一个动作让主体发生 ≥10% 的尺寸、位置或数量变化」变成构造保证。动作词汇与声明式场景的 Motion 同名同义，
所以从声明式退回 HTML 时写法不用换脑子。

## 用法
```js
var actual = k.motion(el, "GROW", { atMs: 600, durMs: 1800, amount: 1 });
k.motion(el, "FADE", { atMs: 2400, durMs: 600, from: 1, to: 0.2 });
```
`amount` 是主体尺寸的比例（带符号）。返回值是实际幅度，调用处可以打日志或断言。

## 动词
| 动词 | 效果 | amount 的含义 |
|------|------|------|
| SHIFT_X / SHIFT_Y | 横移 / 上移 | 相对元素自身宽 / 高的比例 |
| PUSH | 放大 | 1+amount 倍 |
| PULL | 从大缩到原大 | 起始放大 1+amount 倍 |
| GROW | 沿底边向上长 | 1+amount 倍，底边锁定，柱条、堆叠体必用 |
| ROTATE | 旋转 | amount=1 为 180 度 |
| FLIP | 水平翻面 | amount=1 为完整翻转 |
| PULSE | 来回跳一下 | 峰值放大 1+amount 倍 |
| ORBIT | 绕弧线走一圈 | 半径相对元素宽高 |
| FADE | 透明度渐变 | 用 `from` / `to`，差值低于 0.1 自动拉到 0.1 |

## 已知坑
- 交给 `k.motion` 的元素从此归 kit 写 transform。在同一元素上再写 gsap 的 x/y/scale/rotate 会变成双写者，结果互相覆盖，而且 lint 看不到（kit 是外链脚本）。需要额外动画就动元素里面的子元素。
- 同一元素多个动作按时间叠加：位移相加、缩放相乘。两个 GROW 重叠会复合成过大的倍数，分段请错开 atMs。
- 动词固定十个，写错会抛错，不会静默忽略。不要自造动词。
- `atMs + durMs` 超过片长时自动截短到片尾，最短 100ms；最后一个动作要落在片尾前 1 秒内，否则结尾会静止。
- 元素尺寸在调用时测量（offsetWidth/offsetHeight），内容必须已经放进元素、元素已有布局再调。
- 节拍闪烁、标签换字、纯装饰移动不算可见事件；要动的是承载知识变化的那个主体本身。
