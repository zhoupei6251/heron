# 图文 P0 单篇交付记录

范围为后端 dev 5a12ced0a、前端 dev 2863f39。只改图文和必要的共用入口、项目及任务，不动生产配置，不发布。验收限定本机 heron_dev 的一个新增项目。每次调用核对耗时、输入输出、失败和费用，有缺项不按零计算。

## 审计与改动顺序

```text
选题池 / 决策 / 认领 ─ TopicArticleLaunchService ─┐
工作台手工建项目 ─ ArticleProjectController ─────┴─ ArticleLaunchService
       → production_task → run_task → DagRunWorker → ArticleStageService
       → research.fetch → editorial.plan → draft.compose → visual.acquire
       → quality.audit → bundle.freeze → ArticlePublishAdmissionService
       → 头条发布任务 / Outbox（本次止于准入）
共用取材与执行内核 → vibe_video → 独立导演、分镜、渲染与审片（只核对边界）
```

- 图谱定位后核对源码。工作台原先创建旧七段账本，共享决策走 V3。手工入口改接 V3，复用四种来源和现有档案选择器，显式选择优先，冻结编辑意图。保留视频独立入口。
- 开发库只读基线有 39 个失败和 2 个取消的图文 Run 对应项目仍标记 RUNNING。核对终态释放、心跳、租约与重试互斥，禁止批量改旧记录。
- 六阶段中 quality.audit 失败 16 次，平均 1344 秒，成功 7 次，平均 867 秒。旧跑批 n01 用时 1155 秒后图片 429，n02 用时 1529 秒后编辑修复无变化。前者属于素材可用性，后者有重复信息损失，需局部改动，均不增加事实审核器。
- 保留事实、证据、图权、平台契约和格式档案的现有分数及权重。准入与优秀等级独立，停止无变化复审和达标后额外付费润色，保留完整独立复核。跟踪 usage 及每次模型请求。
- 验证按失败复现、针对性 JUnit、前端检查、隔离的真实单题、冻结包与准入核对实施。没有真实产物和重复性证据不宣告 P0 稳定。回退以源码差异为单元，不删除验收记录。

