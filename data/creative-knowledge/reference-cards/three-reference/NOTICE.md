# three-reference · 归档的 3D 资产（非运行时依赖）

本目录存放 Heron 曾使用、现已退出渲染链路的三维资产。**任何生产代码都不得引用本目录**。

## 为什么归档

Heron 的渲染是 HyperFrames 逐帧 seek 的确定性管线：给定时刻算出一帧，冷 worker 重放必须完全一致。
WebGL 的 `WebGLRenderer` 由 `requestAnimationFrame` 驱动，与帧捕获脱节，会被
`requestanimationframe_in_composition` 直接判为 Error；每镜一个 WebGL context 在批量出片下显存不可控。

因此 3D 能力改由 `ruoyi-modules/ruoyi-heron/src/main/resources/director/creative-scene.js` 里的
手写透视投影（`project` 函数 + painter's algorithm 深度排序）承担：零依赖、纯函数、可 seek，
并与 2D 共用同一套组件库与审片闸。设计与取舍见
`docs/plans/2026-12-04-visual-capability-architecture.md` §5。

## 文件

| 文件 | 来源 | 许可 | 说明 |
| --- | --- | --- | --- |
| `three.min.js` | [three.js](https://threejs.org) 0.149.0 UMD 构建 | MIT | 608 KB。曾随 `data/profiles/_shared/vendor/` 分发；全仓已无生产引用 |
| `globe.js` | Heron 自研（旧模板线 `behaviors/`） | 仓库自有 | 12.9 KB。经纬点阵球体，Three.js 实现。手法可参考，实现须改写为 `project` 纯函数后才可用 |

## 什么条件下才会回来

只有当「geo 选题跨两支片出现、且审片明确判定 2D 地图画不出空间关系」时，才重新评估。届时优先扩
`creative-scene.js` 的投影能力与 `GLOBE` 组件，而不是把 WebGL 引回渲染链路。
