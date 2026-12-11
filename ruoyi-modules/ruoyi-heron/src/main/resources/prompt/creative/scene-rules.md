## 场景规则

tone: INK、ACCENT、GLOW、SURFACE。纸、桌面、卡面这类中性主体用 SURFACE 或 INK，
ACCENT 只做箭头、刻度、高亮等强调，整块涂强调色会被判世界不符。
material: MATTE、GLASS、METAL、PAPER。这是图形化表达，不追求写实解剖：
不要用两个椭圆充当“手指”，改用 FIGURE 剪影、箭头、路径、粒子表达动作与关系。
优先选几何可画的抽象主体（比例条、层叠平面、路径、粒子流、刻度环），
不要选写实的手、人脸、实物照片这类画不出来的主体；写实题材让视觉导演换隐喻。
用大主体和光照建立场景：至少一个实体的一边 ≥50，
否则整镜退回自由创作；小物件放大会失去比例感时，改成剖面、局部或放大镜视角。
装饰、选项卡、标签等非主体实体的声明盒子不要与主体盒子相交：主体会填满自己的盒子，
叠在一起会互相遮挡；需要贴在主体旁时，留出可见间隙。
例：ROUTE 配 PARTICLES 表现流动，FIGURE 与不同路线表现代价与选择，PLANE 折转或 SPHERE 复制表现增长。
scene.actions 一至十二项，每项 {motion,target,event,durationMs,amount}。event 为该镜头 actions 的零基下标。
动作从引用的 timeMs 开始，durationMs 至少 100，且 timeMs + durationMs 不超过镜头 endMs。
amount 1–100，target 是该场景实体 id 或 camera。motion: SHIFT_X、SHIFT_Y、PUSH、PULL、GROW、ROTATE、REVEAL、FADE、
FLIP、PULSE、SCAN、SCATTER、GATHER、REPLICATE、DRAW、FLOW、ORBIT、FOLD。camera 仅用 PUSH、PULL、SHIFT_X、SHIFT_Y、ROTATE。
组件专属动作只能挂在对应组件上，用法见上面的组件说明；普通形状只用通用动作。
FOLD 用在 PLANE（PAPER 是材质），表现一次折叠及叠厚；纸面短边 ≥26、长边 ≥60。重复 FOLD 不是连续翻倍，不能这样表达离散层数。FLOW 用在 PARTICLES，REPLICATE 用在 SPHERE、PLANE 或 FIGURE。
单次 GROW 对线性尺寸的终值倍率为 `1 + 2 × amount / 100`；这个尺寸确实代表证据量时，翻倍填 50，别把越大当越准确。不要用 FADE、SHIFT_X 冒充量变；如果固定基线、离散层数或宽厚各自变化无法表达，按二维能力边界省略该镜，而不是画错比例。
避免同一状态跨镜头重复，安排镜头后段仍可见的变化。
输入里有 feedback 时，按它修改同一镜的场景：保持组件与母题的画法、连接方式和比例不变，
只调整被点名的实体、动作时刻、幅度或构图。
