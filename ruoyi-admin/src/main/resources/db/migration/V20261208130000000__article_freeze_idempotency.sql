-- 图文 V3.1.1：冻结阶段幂等。
-- 一个执行任务最多产生一个正式版本；历史版本 production_task_id 为 null，唯一键允许多个 null。
ALTER TABLE heron_article_version
    ADD COLUMN production_task_id bigint NULL COMMENT '生成该版本的执行任务，冻结重试幂等键' AFTER project_id,
    ADD UNIQUE KEY uk_article_version_production_task (production_task_id);
