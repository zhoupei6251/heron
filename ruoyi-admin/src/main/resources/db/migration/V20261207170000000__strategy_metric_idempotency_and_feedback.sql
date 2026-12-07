-- PR9：图文/视频指标幂等采集账 + 观察(Observation)/建议(Suggestion) 两档策略学习。
-- 只加列/加表/加索引，不 DROP、不改已执行脚本；旧行身份/窗口/来源留空，不伪造历史决策。
-- 回滚见末尾注释（Flyway 社区版不自动回滚）。

-- 1. 图文指标：补幂等键与原始响应摘要引用。
--    幂等键口径：article:{publicationId}:{window}:{采集时点桶}:{source}。
--    唯一约束兜底查重插入；历史行幂等键为空，MySQL 唯一索引允许多行 NULL，不影响旧数据。
ALTER TABLE heron_article_metric
    ADD COLUMN idempotency_key varchar(191) NULL COMMENT '幂等键：article:publicationId:window:bucket:source',
    ADD COLUMN raw_ref varchar(191) NULL COMMENT '原始响应引用/摘要（artifact 标识或 payload 引用），不存大字段',
    ADD UNIQUE KEY uk_article_metric_idempotency (idempotency_key);

-- 2. 视频指标：补采集窗口、来源、幂等键与原始响应引用；旧行窗口/来源留空，不回填。
--    幂等键口径：news:{versionId}:{window}:{采集时点桶}:{source}。
ALTER TABLE heron_news_metric
    ADD COLUMN window_key varchar(32) NULL COMMENT '采集窗口：24h/72h/7d',
    ADD COLUMN source_type varchar(24) NULL DEFAULT 'MANUAL' COMMENT 'API/EXPORT/MANUAL',
    ADD COLUMN idempotency_key varchar(191) NULL COMMENT '幂等键：news:versionId:window:bucket:source',
    ADD COLUMN raw_ref varchar(191) NULL COMMENT '原始响应引用/摘要，不存大字段',
    ADD UNIQUE KEY uk_news_metric_idempotency (idempotency_key),
    ADD KEY ix_news_metric_window (version_id, window_key);

-- 3. 策略观察(StrategyObservation)：确定性统计结果，可直接展示。
--    每个分组带样本量、中位数、P25/P75、缺失率、置信级别；
--    小样本只标 OBSERVATION_ONLY，表内不设因果结论文本字段。
CREATE TABLE heron_strategy_observation (
    id                 bigint       NOT NULL,
    line               varchar(16)  NOT NULL COMMENT 'article/news',
    dimension          varchar(32)  NOT NULL COMMENT '归因维度白名单键',
    bucket_value       varchar(128) NOT NULL COMMENT '分组取值',
    window_key         varchar(32)  NOT NULL COMMENT '采集窗口：24h/72h/7d',
    sample_size        int          NOT NULL COMMENT '样本量',
    median             double       NULL COMMENT '中位数',
    p25                double       NULL COMMENT 'P25 分位数',
    p75                double       NULL COMMENT 'P75 分位数',
    missing_rate      decimal(5,4) NOT NULL DEFAULT 0 COMMENT '缺失率 0-1',
    confidence_level   varchar(16)  NOT NULL COMMENT 'NO_DATA/LOW/MEDIUM/HIGH',
    scope              varchar(24)  NOT NULL COMMENT 'OBSERVATION_ONLY/DESCRIPTIVE',
    basis_json         json         NULL COMMENT '样本依据：版本/发布引用与口径摘要',
    generated_at       datetime(3)  NOT NULL,
    create_dept        bigint       NULL,
    create_by           bigint       NULL,
    create_time        datetime(3)  NOT NULL,
    update_by          bigint       NULL,
    update_time        datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_strategy_observation (line, dimension, bucket_value, window_key),
    CONSTRAINT ck_strategy_observation_scope CHECK (scope IN ('OBSERVATION_ONLY','DESCRIPTIVE')),
    CONSTRAINT ck_strategy_observation_confidence CHECK (confidence_level IN ('NO_DATA','LOW','MEDIUM','HIGH'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='策略观察：确定性统计，可直接展示，小样本不写因果';

-- 4. 策略建议(StrategySuggestion)：模型/规则提出的标题/Hook/结构/视觉建议。
--    入库即 PENDING；必须人工 approve 记录采纳人、原因、适用账号后才标记 APPROVED；
--    未审批建议不得被任何生产路径消费。生成由 heron.content.strategy-suggestion.enabled 开关控制，默认关闭。
CREATE TABLE heron_strategy_suggestion (
    id                     bigint       NOT NULL,
    schema_version         varchar(32)  NOT NULL,
    line                   varchar(16)  NOT NULL COMMENT 'article/news',
    suggestion_type       varchar(24)  NOT NULL COMMENT 'HEADLINE/HOOK/STRUCTURE/VISUAL',
    dimension              varchar(32)  NULL COMMENT '关联归因维度',
    bucket_value           varchar(128) NULL COMMENT '关联分组取值',
    claim_text             varchar(500) NOT NULL COMMENT '建议内容',
    basis_json             json         NULL COMMENT '生成依据：观察引用与样本口径',
    source                 varchar(200) NOT NULL COMMENT '模型/规则与提示词版本',
    applicable_account_id  varchar(64)  NULL COMMENT '适用账号；空表示不区分账号',
    status                 varchar(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/REJECTED',
    decided_by             bigint       NULL COMMENT '审批人',
    decided_at             datetime(3)  NULL,
    decide_reason          varchar(500) NULL COMMENT '审批结论与原因',
    created_by             bigint       NULL,
    created_at             datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    KEY ix_strategy_suggestion_status (status, line),
    CONSTRAINT ck_strategy_suggestion_line CHECK (line IN ('article','news')),
    CONSTRAINT ck_strategy_suggestion_type CHECK (suggestion_type IN ('HEADLINE','HOOK','STRUCTURE','VISUAL')),
    CONSTRAINT ck_strategy_suggestion_status CHECK (status IN ('PENDING','APPROVED','REJECTED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='策略建议：人工审批后才可被消费，未审批不进生产路径';

-- 回滚：
-- DROP TABLE heron_strategy_suggestion;
-- DROP TABLE heron_strategy_observation;
-- ALTER TABLE heron_news_metric DROP KEY ix_news_metric_window,
--   DROP KEY uk_news_metric_idempotency,
--   DROP COLUMN raw_ref, DROP COLUMN idempotency_key, DROP COLUMN source_type, DROP COLUMN window_key;
-- ALTER TABLE heron_article_metric DROP KEY uk_article_metric_idempotency,
--   DROP COLUMN raw_ref, DROP COLUMN idempotency_key;
