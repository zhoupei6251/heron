-- Topic Engine V3：快照保存完整冻结输入；认领增加“已消费”唯一键。
-- 开发阶段直接升级，不做双写；回滚见文件末尾。
-- 背景：旧快照只有 input_artifact_id，artifact 又要求 project_id/run_id，
-- 导致 topic 快照无法保存完整输入，也无法用同一份输入复算 hash。

ALTER TABLE heron_topic_snapshot
    ADD COLUMN input_json mediumtext NULL COMMENT '冻结输入 JSON：完整有序主题/来源/信号/评分' AFTER input_artifact_id;

ALTER TABLE heron_topic_reservation
    ADD COLUMN consumed_key varchar(255) CHARACTER SET ascii COLLATE ascii_bin
        GENERATED ALWAYS AS (
            CASE WHEN status = 'CONSUMED'
                THEN CONCAT(topic_id, ':', line, ':', account_id, ':', angle_hash) END) STORED
        COMMENT '已消费认领唯一键：同主题同角度只能消费一次',
    ADD UNIQUE KEY uk_topic_reservation_consumed (consumed_key);

-- 旧 active_key 只覆盖 ACTIVE；消费后键变 NULL，两个请求仍可能同时消费。
-- 该唯一键把 CONSUMED 也纳入约束，配合条件更新实现“消费一次”。
-- 回滚：
-- ALTER TABLE heron_topic_reservation DROP INDEX uk_topic_reservation_consumed,
--     DROP COLUMN consumed_key;
-- ALTER TABLE heron_topic_snapshot DROP COLUMN input_json;
