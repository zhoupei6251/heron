## 场景规则

tone: INK、ACCENT、GLOW、SURFACE。纸、桌面、卡面这类中性主体用 SURFACE 或 INK，ACCENT 只做箭头、刻度、高亮等强调，整块涂强调色会被判世界不符。
material: MATTE、GLASS、METAL、PAPER。这是图形化表达，不追求写实解剖：不要用两个椭圆充当“手指”，改用 FIGURE 剪影、箭头、路径、粒子表达动作与关系。
优先选几何可画的抽象主体（比例条、层叠平面、路径、粒子流、刻度环），不要选写实的手、人脸、实物照片这类画不出来的主体；写实题材让视觉导演换隐喻。
主体实体（被 actions 作用的实体）至少一边 ≥50，否则该镜退回镜头导演自由创作；底板不算主体。小物件放大会失去比例感时，改成剖面、局部或放大镜视角。
装饰、选项卡、标签等非主体实体的声明盒子不要与主体盒子相交：主体会填满自己的盒子，叠在一起会互相遮挡；需要贴在主体旁时，留出可见间隙。
例：ROUTE 配 PARTICLES 表现流动，FIGURE 与不同路线表现代价与选择，PLANE 折转或 SPHERE 复制表现增长。
motion: SHIFT_X、SHIFT_Y、PUSH、PULL、GROW、ROTATE、REVEAL、FADE、FLIP、PULSE、SCAN、SCATTER、GATHER、REPLICATE、DRAW、FLOW、ORBIT、FOLD。camera 仅用 PUSH、PULL、SHIFT_X、SHIFT_Y、ROTATE。
组件专属动作只能挂在对应组件上，用法见上面的组件说明；普通形状只用通用动作。
FOLD 用在 PLANE（PAPER 是材质），表现一次折叠及叠厚；纸面短边 ≥26、长边 ≥60。重复 FOLD 不是连续翻倍，不能这样表达离散层数。FLOW 用在 PARTICLES，REPLICATE 用在 SPHERE、PLANE 或 FIGURE。
单次 GROW 对线性尺寸的终值倍率为 `1 + 2 × amount / 100`；这个尺寸确实代表证据量时，翻倍填 50，别把越大当越准确。不要用 FADE、SHIFT_X 冒充量变；如果固定基线、离散层数或宽厚各自变化无法表达，按二维能力边界省略该镜，而不是画错比例。
避免同一状态跨镜头重复；镜头后段仍要有可见变化，停留时长按验收单 A4。
演出对照（示例仅示范句型，事实只能来自证据；与上面规则冲突时以规则为准）：
- 正例（数字对比）：左右两个同形 SPHERE，主体用 SURFACE，只让较大一侧 GROW，amount 按证据倍率换算；差距处用一条 ACCENT 细刻度标出，与主体留出间隙——差多少由尺寸演出来，不靠读数。
- 正例（结论强调）：camera PUSH 推近被作用的主体，ACCENT 只落在关键接触点或刻度线上——强调来自镜头和局部高亮，不来自新加的字。
- 反例：主体整块涂 ACCENT，再连续 PULSE 表示「重要」——整块强调色会被判世界不符，PULSE 不算主体变化，观众只看到闪烁。
