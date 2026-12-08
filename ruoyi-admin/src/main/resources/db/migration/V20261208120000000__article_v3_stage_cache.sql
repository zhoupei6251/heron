-- 图文 V3.1：阶段产物缓存与影子对比。
-- 1. 缓存键只由项目、阶段、输入 SHA 与配置 SHA 决定；不缓存需要新版本身份的冻结阶段。
-- 2. 影子 Run 与正式 Run 分开记录；对比报告只做观测，不参与发布准入。
CREATE TABLE IF NOT EXISTS heron_article_stage_cache (
    id           bigint       NOT NULL COMMENT '主键',
    project_id   bigint       NOT NULL COMMENT '图文项目',
    stage_key    varchar(48)  NOT NULL COMMENT '阶段键：editorial.plan/draft.compose/visual.acquire/quality.audit',
    input_hash   char(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '阶段输入 SHA-256',
    config_hash  char(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '提示词/模型/阶段配置 SHA-256',
    artifact_id  bigint       NOT NULL COMMENT '阶段输出产物',
    output_json  json         NOT NULL COMMENT '阶段输出快照，供恢复时直接复用',
    status       varchar(20)  NOT NULL DEFAULT 'AVAILABLE' COMMENT 'AVAILABLE/EXPIRED',
    create_dept  bigint       NULL,
    create_by    bigint       NULL,
    create_time  datetime(3)  NOT NULL,
    update_by    bigint       NULL,
    update_time  datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_article_stage_cache_key (project_id, stage_key, input_hash, config_hash),
    KEY idx_article_stage_cache_artifact (artifact_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '图文阶段产物缓存';

ALTER TABLE heron_article_auto_run
    ADD COLUMN shadow_execution_run_id bigint NULL COMMENT 'SHADOW 模式并行的 V3 执行 Run' AFTER topic_reservation_id,
    ADD COLUMN shadow_report_json json NULL COMMENT 'LEGACY 与 SHADOW 的对比报告，只做观测' AFTER failure_reason;
