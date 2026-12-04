-- 图文 V2 编译审计：一个稿件版本最多一条，保存原文快照定位、Claim 与确定性门禁结果。
CREATE TABLE heron_article_v2_audit (
    id               bigint NOT NULL,
    work_id          bigint NOT NULL,
    version_id       bigint NOT NULL,
    schema_version   varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    snapshot_id      varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status           varchar(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'PASS/FAIL，仅确定性门禁',
    source_url       varchar(2048) NULL,
    source_sha256    char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    content_sha256   char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    snapshot_json    json NULL,
    claims_json      json NULL,
    report_json      json NULL,
    create_dept      bigint NULL,
    create_by        bigint NULL,
    create_time      datetime(3) NOT NULL,
    update_by        bigint NULL,
    update_time      datetime(3) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_article_v2_version (version_id),
    KEY ix_article_v2_work (work_id),
    CONSTRAINT ck_article_v2_status CHECK (status IN ('PASS','FAIL'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='图文 V2 编译审计';

-- 回滚口径：只移除审计表，不回滚稿件、工作单或已发布内容。
