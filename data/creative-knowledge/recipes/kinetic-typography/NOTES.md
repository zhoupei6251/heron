# kinetic-typography 质量笔记

- 适合一句结论能拆成三拍的镜头。首拍横移确立阅读起点，次拍从自身行窗底部跃升，末拍借 `reveal` 的遮罩从左到右揭开；三行最终合读，不用动画修饰词替代真实语义。
- `firstWord`、`secondWord`、`finalWord` 各为 1–4 字，默认「看见变化／找到原因／记住结论」；`beatMs` 是相邻两拍的间距（820–1080，默认 960）。启动时读取 HyperFrames 变量；超长或空短语退回对应默认。避免四个特别宽的全角符号或复杂字形。
- 默认在 0.12、1.08、2.04 秒起拍，3.34 秒后保留整句。重点在字本身，不另加扫光或字幕重复末拍。
- 用 `tokens.css`、`vendor/gsap.min.js`、`vendor/heron-kit.js` 的本地 staging 约定，与 number-counter 相同。
