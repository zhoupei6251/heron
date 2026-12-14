-- P2：平台发布账号注册表、审批、会话；P3：attempt 作为 outbox 的字段。
-- 口径：系统用户是 owner_id；平台发布账号是 publish_account_id；当前只落一条 TOUTIAO。
-- 回滚：先停 heron.publish.toutiao.enabled，再删除新增表与新增列；旧 attempt 仍可按旧字段读取。

CREATE TABLE heron_publish_account (
    id                    bigint       NOT NULL,
    owner_id              bigint       NOT NULL COMMENT '系统用户 ID',
    publish_account_id    varchar(64)  NOT NULL COMMENT '平台账号别名，如 toutiao-main',
    platform              varchar(32)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'TOUTIAO',
    display_name          varchar(128) NULL,
    status                varchar(20)  NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/ACTIVE/PAUSED/REVOKED',
    profile_ref           varchar(128) NOT NULL COMMENT 'profile 目录键，不是绝对路径',
    expected_identity     varchar(191) NOT NULL DEFAULT '' COMMENT '平台后台显示的身份原文',
    identity_match        varchar(16)  NOT NULL DEFAULT 'EXACT' COMMENT 'EXACT/CONTAINS/REGEX',
    live_enabled          tinyint(1)   NOT NULL DEFAULT 0,
    daily_quota           int          NOT NULL DEFAULT 2,
    min_interval_minutes  int          NOT NULL DEFAULT 60,
    last_publish_at       datetime(3)  NULL COMMENT '最近一次平台受理或确认发布的时间',
    paused_until          datetime(3)  NULL COMMENT '风控/登录失效后的冷却截止',
    pause_reason          varchar(64)  NULL,
    create_dept           bigint       NULL,
    create_by             bigint       NULL,
    create_time           datetime(3)  NOT NULL,
    update_by             bigint       NULL,
    update_time           datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_publish_account_alias (owner_id, platform, publish_account_id),
    UNIQUE KEY uk_publish_account_profile (profile_ref),
    KEY ix_publish_account_owner_status (owner_id, status),
    CONSTRAINT ck_publish_account_status CHECK (status IN ('DRAFT','ACTIVE','PAUSED','REVOKED')),
    CONSTRAINT ck_publish_account_identity CHECK (identity_match IN ('EXACT','CONTAINS','REGEX')),
    CONSTRAINT ck_publish_account_quota CHECK (daily_quota BETWEEN 1 AND 20),
    CONSTRAINT ck_publish_account_interval CHECK (min_interval_minutes BETWEEN 5 AND 1440)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='平台发布账号资源；一行就是一个平台账号';

CREATE TABLE heron_publish_approval (
    id                    bigint       NOT NULL,
    publish_account_id    varchar(64)  NOT NULL COMMENT '平台账号别名',
    scope                 varchar(24)  NOT NULL COMMENT 'PUBLISH/TAKEDOWN',
    evidence_artifact_id  bigint       NULL,
    approved_by           bigint       NOT NULL,
    approved_at           datetime(3)  NOT NULL,
    expires_at            datetime(3)  NOT NULL,
    revoked_at            datetime(3)  NULL,
    note                  varchar(1000) NULL,
    create_dept           bigint       NULL,
    create_by             bigint       NULL,
    create_time           datetime(3)  NOT NULL,
    update_by             bigint       NULL,
    update_time           datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    KEY ix_publish_approval_active (publish_account_id, scope, expires_at, revoked_at),
    CONSTRAINT ck_publish_approval_scope CHECK (scope IN ('PUBLISH','TAKEDOWN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='按平台账号记录授权与可下架确认';

CREATE TABLE heron_publish_session (
    id                 bigint       NOT NULL,
    publish_account_id varchar(64)  NOT NULL COMMENT '平台账号别名',
    generation         int          NOT NULL DEFAULT 1,
    status             varchar(16)  NOT NULL COMMENT 'VALID/EXPIRED/UNKNOWN',
    last_verified_at   datetime(3)  NULL,
    last_result_code   varchar(64)  NULL,
    browser_version    varchar(64)  NULL,
    profile_updated_at datetime(3)  NULL,
    create_dept        bigint       NULL,
    create_by          bigint       NULL,
    create_time        datetime(3)  NOT NULL,
    update_by          bigint       NULL,
    update_time        datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_publish_session_account (publish_account_id),
    CONSTRAINT ck_publish_session_status CHECK (status IN ('VALID','EXPIRED','UNKNOWN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='平台账号当前登录态；不保存 Cookie 明文';

ALTER TABLE heron_article_publish_attempt
    ADD COLUMN channel varchar(16) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL/AUTO' AFTER account_alias,
    ADD COLUMN bundle_sha256 char(64) CHARACTER SET ascii COLLATE ascii_bin NULL AFTER payload_hash,
    ADD COLUMN attempts int NOT NULL DEFAULT 0 AFTER error_code,
    ADD COLUMN next_attempt_at datetime(3) NULL AFTER attempts,
    ADD COLUMN session_generation int NULL AFTER next_attempt_at,
    ADD KEY ix_article_publish_due (status, next_attempt_at);

UPDATE heron_article_publish_attempt
SET bundle_sha256 = payload_hash
WHERE bundle_sha256 IS NULL;

ALTER TABLE heron_article_publish_attempt
    DROP CHECK ck_article_publish_status,
    ADD CONSTRAINT ck_article_publish_status CHECK (status IN
        ('PREPARED','SUBMITTING','SUBMITTED','PUBLISHED','UNKNOWN','FAILED','RECONCILING','RESOLVED','NOT_PUBLISHED'));

ALTER TABLE heron_article_auto_run
    ADD COLUMN publish_attempt_id bigint NULL COMMENT '当前槽位对应的发布尝试' AFTER version_id,
    ADD UNIQUE KEY uk_article_auto_publish_attempt (publish_attempt_id);

-- 回滚口径：先删除 uk_article_auto_publish_attempt 和 publish_attempt_id，再删除 attempt 新列，
-- 最后删除 heron_publish_session / heron_publish_approval / heron_publish_account。
