# 选题去重闸（永久 × 已发布作品）

**日期**：2026-12-02  
**范围**：`ruoyi-heron` 新闻/Vibe 选题与自动建池  
**背景**：业务规格 §3.4 要求「已发布过的去重键不进入选题」；原 `OpportunityGate` 用「近 14 天」窗口不合理。

## 决策

1. **比对全集**：凡 `heron_video_version.publish_at` 非空的版本，参与去重（无时间窗）。
2. **判据**（沿用）：`dedup_key` 相同，或标题 bigram Jaccard ≥ 0.8 → `duplicate_published`（原 `duplicate_recent` 更名）。
3. **硬挡默认开**：`heron.news.opportunity-scoring.pool-gate-enforced` 默认 `true`。
   - 自动 `buildPool`：BLOCK 不进 `EditorialCandidatePool`。
   - 人工/自动认领：`claimAs` 前 `assertTopicGate` → 409 `duplicate_topic`。
4. **不删候选行**：仅不进池、不可认领；运营仍可在列表看见（除非另行清理）。
5. **局限**：bigram 拦不住同义改写；向量去重单独立项。

## 组件

| 类 | 职责 |
|---|---|
| `PublishedTopicCatalog` | 加载已发布作品列表 + `gateCandidate` 便捷方法 |
| `OpportunityGate` | 对 `publishedWorks` 全量比对 |
| `NewsAutoService` | `filterCandidatesByGate` / `filterOpportunitiesByGate` |
| `NewsWorkServiceImpl` | `assertTopicGate` on claim |

## 配置

```yaml
heron:
  news:
    opportunity-scoring:
      enabled: false          # 仅观察评分时开
      pool-gate-enforced: true # 硬挡去重（默认 true）
```

## 验收

- `OpportunityGateTest`：永久撞题、`duplicate_published` 文案。
- 已发布计数为 0 时：任意新选题可进池、可认领。
- 有已发布且标题/键撞题：自动池不含该候选；认领 409。
