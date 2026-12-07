-- 共享执行内核 V3：Run 增加项目类型；图文自动槽位与项目补 Topic/Execution 身份。
-- 开发阶段直接升级，不保留双写；回滚只删新增列/索引，不删数据。

ALTER TABLE heron_production_task
    ADD COLUMN project_type varchar(16) NOT NULL DEFAULT 'VIDEO' COMMENT 'ARTICLE/VIDEO' AFTER biz_type;

-- 旧唯一键只按 project_id + run_no；图文/视频两套项目表可能出现相同 ID。
ALTER TABLE heron_production_task
    DROP INDEX uk_production_task_project_run,
    ADD UNIQUE KEY uk_production_task_type_project_run (project_type, project_id, run_no),
    ADD KEY ix_production_task_type_project_time (project_type, project_id, create_time);

ALTER TABLE heron_artifact
    ADD COLUMN project_type varchar(16) NOT NULL DEFAULT 'VIDEO' COMMENT 'ARTICLE/VIDEO' AFTER project_id,
    ADD KEY ix_artifact_type_project (project_type, project_id, create_time);

ALTER TABLE heron_article_project
    ADD COLUMN topic_snapshot_id bigint NULL COMMENT '冻结选题快照',
    ADD COLUMN topic_decision_id bigint NULL COMMENT '选题决策',
    ADD COLUMN topic_reservation_id bigint NULL COMMENT '消费的认领';

ALTER TABLE heron_video_project
    ADD COLUMN topic_snapshot_id bigint NULL COMMENT '冻结选题快照',
    ADD COLUMN topic_decision_id bigint NULL COMMENT '选题决策',
    ADD COLUMN topic_reservation_id bigint NULL COMMENT '消费的认领',
    ADD COLUMN account_id varchar(64) NULL COMMENT '账号别名',
    ADD COLUMN angle_hash char(64) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '角度摘要',
    ADD KEY ix_video_project_account (account_id, update_time);

ALTER TABLE heron_article_auto_run
    ADD COLUMN execution_run_id bigint NULL COMMENT '共享执行 Run（heron_production_task.id）',
    ADD COLUMN topic_reservation_id bigint NULL COMMENT '选题认领',
    ADD KEY ix_article_auto_execution (execution_run_id);

-- V3 项目工作单不再来自热点候选：允许候选/候选线索为空，并记录项目归属。
ALTER TABLE heron_article_work
    MODIFY candidate_id bigint NULL COMMENT '热点候选 ID；V3 项目工作单可为空',
    MODIFY evidence_snapshot json NULL COMMENT '候选线索；V3 项目工作单可为空',
    ADD COLUMN project_id bigint NULL COMMENT 'V3 图文项目' AFTER candidate_id,
    ADD KEY ix_article_work_project (project_id);

-- 独立语义复核结果也是可审计产物；旧 CHECK 没有 SEMANTIC，V3 落库会被数据库拒绝。
ALTER TABLE heron_article_artifact
    DROP CHECK ck_article_artifact_kind,
    ADD CONSTRAINT ck_article_artifact_kind CHECK (kind IN (
        'EVIDENCE_SNAPSHOT','PLAN','DOCUMENT','QUALITY','REVIEW','SEMANTIC',
        'VISUAL_SPEC','RENDER','PUBLISH_RECEIPT','RAW_SOURCE'));

CREATE TABLE heron_topic_decision (
    id               bigint       NOT NULL COMMENT '主键',
    snapshot_id      bigint       NOT NULL COMMENT '冻结快照',
    snapshot_item_id bigint       NOT NULL COMMENT '快照内主题项',
    topic_id         bigint       NOT NULL COMMENT '主题',
    line             varchar(16)  NOT NULL COMMENT 'ARTICLE/VIDEO',
    account_id       varchar(64)  NOT NULL COMMENT '账号别名',
    angle            varchar(500) NULL,
    angle_hash       char(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '角度摘要',
    score            decimal(12,6) NOT NULL,
    decision         varchar(16)  NOT NULL COMMENT 'ELIGIBLE/HOLD/REJECT',
    reader_promise   varchar(500) NULL,
    risk_flags       json         NULL,
    reason_json      json         NULL COMMENT '评分依据、否决原因和规则版本',
    create_dept      bigint       NULL,
    create_by        bigint       NULL,
    create_time      datetime(3)  NOT NULL,
    update_by        bigint       NULL,
    update_time      datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_topic_decision (snapshot_item_id, line, account_id, angle_hash),
    KEY ix_topic_decision_topic (topic_id, line, account_id, create_time),
    CONSTRAINT ck_topic_decision_line CHECK (line IN ('ARTICLE','VIDEO')),
    CONSTRAINT ck_topic_decision_status CHECK (decision IN ('ELIGIBLE','HOLD','REJECT'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='按产品线/账号/角度冻结的选题决策';

-- 回滚：
-- DROP TABLE heron_topic_decision;
-- ALTER TABLE heron_article_auto_run DROP INDEX ix_article_auto_execution,
--   DROP COLUMN topic_reservation_id, DROP COLUMN execution_run_id;
-- ALTER TABLE heron_video_project DROP INDEX ix_video_project_account,
--   DROP COLUMN angle_hash, DROP COLUMN account_id, DROP COLUMN topic_reservation_id,
--   DROP COLUMN topic_decision_id, DROP COLUMN topic_snapshot_id;
-- ALTER TABLE heron_article_project DROP COLUMN topic_reservation_id,
--   DROP COLUMN topic_decision_id, DROP COLUMN topic_snapshot_id;
-- ALTER TABLE heron_artifact DROP INDEX ix_artifact_type_project, DROP COLUMN project_type;
-- ALTER TABLE heron_production_task DROP INDEX ix_production_task_type_project_time,
--   DROP INDEX uk_production_task_type_project_run,
--   ADD UNIQUE KEY uk_production_task_project_run (project_id, run_no),
--   DROP COLUMN project_type;
