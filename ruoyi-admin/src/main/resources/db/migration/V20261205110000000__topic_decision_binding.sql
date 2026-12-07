-- Topic V3：来源身份、信号口径与认领决策绑定。
-- 开发阶段直接增量；旧行允许为空，不伪造历史决策。

ALTER TABLE heron_topic_source
    ADD COLUMN legacy_candidate_id bigint NULL COMMENT '旧新闻候选 ID，用于影子对账与回滚去重',
    ADD KEY ix_topic_source_legacy (legacy_candidate_id);

ALTER TABLE heron_topic_signal
    ADD COLUMN topic_source_id bigint NULL COMMENT '信号所属来源条目',
    ADD COLUMN metric_key varchar(64) NULL COMMENT '原始指标键，如 heat/rank/reads',
    ADD COLUMN unit varchar(32) NULL COMMENT '原始指标单位；缺单位不计算速度',
    ADD KEY ix_topic_signal_source_metric (topic_source_id, metric_key, observed_at);

ALTER TABLE heron_topic_reservation
    ADD COLUMN snapshot_id bigint NULL COMMENT '冻结快照',
    ADD COLUMN snapshot_item_id bigint NULL COMMENT '快照内主题项',
    ADD COLUMN decision_id bigint NULL COMMENT '消费的选题决策',
    ADD KEY ix_topic_reservation_decision (decision_id);

-- 回滚：
-- ALTER TABLE heron_topic_reservation DROP INDEX ix_topic_reservation_decision,
--   DROP COLUMN decision_id, DROP COLUMN snapshot_item_id, DROP COLUMN snapshot_id;
-- ALTER TABLE heron_topic_signal DROP INDEX ix_topic_signal_source_metric,
--   DROP COLUMN unit, DROP COLUMN metric_key, DROP COLUMN topic_source_id;
-- ALTER TABLE heron_topic_source DROP INDEX ix_topic_source_legacy, DROP COLUMN legacy_candidate_id;
