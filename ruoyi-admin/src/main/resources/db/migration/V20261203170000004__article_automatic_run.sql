-- 图文自动槽位与真实/沙箱回执；不复用视频或人工沙箱尝试。
CREATE TABLE heron_article_auto_run (
    id               bigint NOT NULL,
    slot_time        datetime(3) NOT NULL COMMENT 'UTC 槽位分钟',
    account          varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    candidate_id     bigint NULL,
    source_id        bigint NULL,
    evidence_url     varchar(2048) NULL,
    evidence_host    varchar(255) NULL,
    evidence_sha256  char(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    work_id          bigint NULL,
    version_id       bigint NULL,
    content_sha256   char(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    bundle_sha256    char(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    archive          mediumblob NULL,
    review_quote     varchar(240) NULL,
    status           varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    publish_source   varchar(20) CHARACTER SET ascii COLLATE ascii_bin NULL,
    platform_url     varchar(2048) NULL,
    receipt_json     json NULL,
    failure_code     varchar(64) NULL,
    failure_reason   varchar(1000) NULL,
    create_dept      bigint NULL,
    create_by        bigint NULL,
    create_time      datetime(3) NOT NULL,
    update_by        bigint NULL,
    update_time      datetime(3) NOT NULL,
    active_account   varchar(64) CHARACTER SET ascii COLLATE ascii_bin GENERATED ALWAYS AS (
        CASE WHEN status IN ('producing','ready','submitting','unknown','submitted') THEN account ELSE NULL END) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uk_article_auto_slot (slot_time),
    UNIQUE KEY uk_article_auto_candidate (candidate_id),
    UNIQUE KEY uk_article_auto_active_account (active_account),
    KEY ix_article_auto_gray (account, source_id, status),
    CONSTRAINT ck_article_auto_status CHECK (status IN ('producing','ready','skipped','failed','need_reauth','sandbox_completed','submitting','unknown','submitted','published','not_published')),
    CONSTRAINT ck_article_auto_archive CHECK (archive IS NULL OR OCTET_LENGTH(archive) BETWEEN 1 AND 8388608),
    CONSTRAINT ck_article_auto_platform CHECK (
        (status = 'published' AND publish_source IS NOT NULL AND publish_source = 'toutiao-browser' AND platform_url IS NOT NULL AND receipt_json IS NOT NULL)
        OR (status <> 'published' AND platform_url IS NULL)),
    CONSTRAINT ck_article_auto_sandbox CHECK (status <> 'sandbox_completed' OR (publish_source IS NOT NULL AND publish_source = 'sandbox' AND receipt_json IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='图文自动产出与发布槽位账本';

-- 回滚口径：先停自动槽位并核对真实后台的未决稿件，备份回执/档案，再移除本表；不回滚图文工作单。
