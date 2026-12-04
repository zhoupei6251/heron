-- Topic Engine：主题、来源、信号、冻结快照、决策结果与唯一认领。
-- 只新增表；旧新闻候选/研究表保持可读，由适配器生成 Topic，不做破坏性回填。
-- 回滚：先删除 heron_topic_reservation / heron_topic_snapshot_item / heron_topic_snapshot /
--       heron_topic_signal / heron_topic_source / heron_topic。

CREATE TABLE heron_topic (
    id              bigint        NOT NULL COMMENT '主键',
    canonical_key   varchar(191)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '规范化主题唯一键',
    title           varchar(300)  NOT NULL COMMENT '主题标题',
    category        varchar(64)   NULL COMMENT '题材分类',
    entity_keys     json          NULL COMMENT '主体/实体键集合',
    status          varchar(24)   NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/MERGED/HOLD/REJECTED/ARCHIVED',
    first_seen_at   datetime(3)   NOT NULL,
    last_seen_at    datetime(3)   NOT NULL,
    create_dept     bigint        NULL,
    create_by       bigint        NULL,
    create_time     datetime(3)   NOT NULL,
    update_by       bigint        NULL,
    update_time     datetime(3)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_topic_canonical_key (canonical_key),
    KEY ix_topic_status_last_seen (status, last_seen_at),
    KEY ix_topic_category_last_seen (category, last_seen_at),
    CONSTRAINT ck_topic_status CHECK (status IN ('ACTIVE','MERGED','HOLD','REJECTED','ARCHIVED')),
    CONSTRAINT ck_topic_title CHECK (CHAR_LENGTH(TRIM(title)) > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='可复用的主题根对象';

CREATE TABLE heron_topic_source (
    id              bigint        NOT NULL COMMENT '主键',
    topic_id        bigint        NOT NULL COMMENT '所属主题',
    source_item_id  varchar(191)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '来源条目稳定 ID',
    source_type     varchar(32)   NOT NULL COMMENT 'HOT/RSS/KNOWLEDGE/DATA/SEARCH/MANUAL',
    title           varchar(500)  NULL,
    url             varchar(2048) NULL,
    publisher       varchar(200)  NULL,
    rank_no         int           NULL COMMENT '原站排行，未知为空',
    published_at    datetime(3)   NULL,
    body_status     varchar(24)   NOT NULL DEFAULT 'UNKNOWN' COMMENT 'UNKNOWN/TOPIC_ONLY/FETCHED/FAILED',
    raw_artifact_id bigint        NULL COMMENT '原始抓取件 Artifact',
    create_dept     bigint        NULL,
    create_by       bigint        NULL,
    create_time     datetime(3)   NOT NULL,
    update_by       bigint        NULL,
    update_time     datetime(3)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_topic_source_item (source_type, source_item_id),
    KEY ix_topic_source_topic (topic_id, published_at),
    CONSTRAINT ck_topic_source_type CHECK (source_type IN ('HOT','RSS','KNOWLEDGE','DATA','SEARCH','MANUAL')),
    CONSTRAINT ck_topic_source_body CHECK (body_status IN ('UNKNOWN','TOPIC_ONLY','FETCHED','FAILED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='主题的来源条目；原文不可信，只作证据输入';

CREATE TABLE heron_topic_signal (
    id                bigint        NOT NULL COMMENT '主键',
    topic_id          bigint        NOT NULL COMMENT '所属主题',
    signal_type       varchar(48)   NOT NULL COMMENT 'HEAT/RANK/GROWTH/FRESHNESS/EVIDENCE/VISUAL/RISK/SATURATION',
    observed_at       datetime(3)   NOT NULL COMMENT '观测时刻',
    raw_value         decimal(20,6) NULL COMMENT '来源原始值，不覆盖历史',
    normalized_value  decimal(12,6) NULL COMMENT '按版本归一化后的值',
    window_key        varchar(32)   NOT NULL COMMENT '采集窗口，如 1h/24h/7d',
    version           varchar(32)   NOT NULL COMMENT '归一化/评分版本',
    metadata_json     json          NULL COMMENT '来源、口径与缺口',
    create_dept       bigint        NULL,
    create_by         bigint        NULL,
    create_time       datetime(3)   NOT NULL,
    update_by         bigint        NULL,
    update_time       datetime(3)   NOT NULL,
    PRIMARY KEY (id),
    KEY ix_topic_signal_topic_time (topic_id, observed_at),
    KEY ix_topic_signal_type_window (signal_type, window_key, observed_at),
    CONSTRAINT ck_topic_signal_type CHECK (signal_type IN ('HEAT','RANK','GROWTH','FRESHNESS','EVIDENCE','VISUAL','RISK','SATURATION'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='主题信号原始观测与归一化值';

CREATE TABLE heron_topic_snapshot (
    id                bigint        NOT NULL COMMENT '主键',
    snapshot_hash     char(64)      CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '完整有序输入的 SHA-256',
    input_artifact_id bigint        NULL COMMENT '冻结输入 Artifact',
    strategy_version  varchar(48)   NOT NULL COMMENT '评分与决策策略版本',
    item_count        int           NOT NULL DEFAULT 0,
    created_at        datetime(3)   NOT NULL,
    create_dept       bigint        NULL,
    create_by         bigint        NULL,
    create_time       datetime(3)   NOT NULL,
    update_by         bigint        NULL,
    update_time       datetime(3)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_topic_snapshot_hash (snapshot_hash),
    KEY ix_topic_snapshot_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='建池时冻结的选题快照';

CREATE TABLE heron_topic_snapshot_item (
    id                 bigint        NOT NULL COMMENT '主键',
    snapshot_id        bigint        NOT NULL COMMENT '所属快照',
    topic_id           bigint        NOT NULL COMMENT '主题',
    features_json       json          NOT NULL COMMENT '特征原值、归一化值、来源和版本',
    score               decimal(12,6) NOT NULL,
    decision            varchar(16)   NOT NULL COMMENT 'ARTICLE/VIDEO/HOLD/REJECT',
    angle               varchar(500)  NULL COMMENT '只讲一个可证实判断',
    reader_promise      varchar(500)  NULL,
    evidence_budget     json          NULL,
    visual_potential    decimal(12,6) NULL,
    risk_flags          json          NULL,
    score_explanation   json          NULL COMMENT '特征贡献与否决原因',
    reject_code         varchar(64)   NULL,
    created_at          datetime(3)   NOT NULL,
    create_dept         bigint        NULL,
    create_by           bigint        NULL,
    create_time         datetime(3)   NOT NULL,
    update_by           bigint        NULL,
    update_time         datetime(3)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_topic_snapshot_item (snapshot_id, topic_id),
    KEY ix_topic_snapshot_item_decision (snapshot_id, decision, score),
    CONSTRAINT ck_topic_snapshot_decision CHECK (decision IN ('ARTICLE','VIDEO','HOLD','REJECT'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='快照内的主题评分与路由决策';

CREATE TABLE heron_topic_reservation (
    id              bigint        NOT NULL COMMENT '主键',
    topic_id        bigint        NOT NULL COMMENT '主题',
    line            varchar(24)   NOT NULL COMMENT 'ARTICLE/VIDEO',
    account_id      varchar(64)   NOT NULL COMMENT '账号别名',
    angle_hash      char(64)      CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '角度摘要',
    status          varchar(16)   NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/CONSUMED/RELEASED/EXPIRED',
    expires_at      datetime(3)   NOT NULL,
    project_id      bigint        NULL,
    create_dept     bigint        NULL,
    create_by       bigint        NULL,
    create_time     datetime(3)   NOT NULL,
    update_by       bigint        NULL,
    update_time     datetime(3)   NOT NULL,
    active_key      varchar(255)  CHARACTER SET ascii COLLATE ascii_bin GENERATED ALWAYS AS (
        CASE WHEN status = 'ACTIVE' THEN CONCAT(topic_id, ':', line, ':', account_id, ':', angle_hash) END) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uk_topic_reservation_active (active_key),
    KEY ix_topic_reservation_topic (topic_id, status),
    KEY ix_topic_reservation_expiry (status, expires_at),
    CONSTRAINT ck_topic_reservation_line CHECK (line IN ('ARTICLE','VIDEO')),
    CONSTRAINT ck_topic_reservation_status CHECK (status IN ('ACTIVE','CONSUMED','RELEASED','EXPIRED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='同账号同产品线同主题角度的唯一活动认领';

-- 回滚口径：删除上述表；旧候选、研究、知识包不受影响。
