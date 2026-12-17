---
name: stage
一句话: 安全区主体容器与分层常量：主体框落在平台安全区内、宽 58%，一行拿到「主体足够大又不被平台界面盖住」的构图
适用: 每个镜头的起手式；主体过小、小图钉、文字压主体、面板出画布这些返工原因的预防
时长: 与镜头同长
能量: 中
标签: heron-kit, stage, 主体, 安全区, 分层
runtime: gsap
portability: direct
---
## 意图
把「主体横或竖至少占画面一半、不压字幕带」变成构造保证，而不是靠模型自觉。
货架里所有器件都结合它来用：先 `k.subject()` 得到主体容器，再把本镜独有的图形画进去。

## 用法
```html
<script src="vendor/gsap.min.js"></script>
<script src="vendor/heron-kit.js"></script>
<script>
var tl = gsap.timeline({ paused: true });
var k = HeronKit.begin({ root: "#root", durationMs: 4200 });
k.backdrop();
var host = k.subject();
var bar = document.createElement("div");
bar.style.cssText = "width:36%;height:60%;background:var(--accent);border-radius:12px";
host.appendChild(bar);
k.motion(bar, "GROW", { atMs: 600, durMs: 1800, amount: 1 });
k.mount(tl);
window.__timelines["shot"] = tl;
</script>
```

## 参数表
| 项 | 值 | 说明 |
|------|------|------|
| 主体框 | 左 12.5%、上 18%、宽 58%、高 46% | 1080x1920 下约 X 135..762、Y 346..1229。hyperframes 竖屏安全区是 X 120..780、Y 288..1248，顶边多留 ~60px：思源字体字形内容区比行框高，贴顶大字会探出约 24px。底边低于字幕带 Y≥1280 |
| `HeronKit.Z` | bg 0、deco 2、subject 10、fx 14、text 20 | 文字层永远高于主体与特效 |
| host | 内层容器，高宽 100%，flex 居中 | 你的主体图形放进这里 |

## 已知坑
- **t=0 是硬边界：不要把「初始就位」放进 `tl.add(fn, 0)`。** 渲染器抓首帧时 seek 到精确 0，GSAP 对时长为 0 位置的 add 回调不执行——回调里再读值就是 `Number(undefined)=NaN`（历史镜头 356 条 `<circle> attribute cx: NaN` 全来自这一条）。初始姿态要么在 HTML/CSS 里写死，要么在注册时间线之前用 `gsap.set` 直接设，要么交给 kit（`mount()` 先渲染首帧）。这条对声明式编译器同样适用。
- `subject()` 返回的是内层 host，外层归 kit；把 host 交给 `k.motion` 动的是外层。镜头自己的 gsap 只能动 host 里面的子元素，不要对外层再写 transform。
- host 里的图形用百分比或相对尺寸，不要写死 1080px/1920px，否则会出画布。**容器宽 58% 只解决「容器够大」；主体图形自己要撑满容器（宽高 ≥80%），否则审片仍会判主体过小。**
- 关键信息不要放到 Y≥1280 的字幕带（画面下三分之一）。
- 文字块 z-index 用 20，不要低于主体的 10，否则文字被主体压住，会被判 `text_occluded`。
- `motion` 在调用时测量元素尺寸，先把内容放进元素再调。
- kit 是外链脚本，HyperFrames lint 看不到它的内部；它没有验证你写进 host 的内容是否真有主体，空 host 仍然是空画面。
