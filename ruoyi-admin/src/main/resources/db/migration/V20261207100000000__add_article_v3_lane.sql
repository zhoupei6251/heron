-- article_v3 是 V3 共享执行新增的产品线；没有 lane 行时 ProductionServiceImpl.lockLane
-- 会在自动槽位启动阶段直接抛“生产线未初始化”，Topic/手工入口都不可用。
-- 独立迁移而不是改已应用的 V20261205100000000，避免 Flyway checksum 漂移。
INSERT INTO heron_production_lane (biz_type, create_time, update_time)
VALUES ('article_v3', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))
ON DUPLICATE KEY UPDATE update_time = VALUES(update_time);
