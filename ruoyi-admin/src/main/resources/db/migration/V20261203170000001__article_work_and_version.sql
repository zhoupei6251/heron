-- 图文工作单和不可变稿件版本，不占用原视频工作单和候选发布状态。
CREATE TABLE heron_article_work (
    id                bigint       NOT NULL COMMENT '主键',
    candidate_id      bigint       NOT NULL COMMENT '热点候选 ID',
    owner_id          bigint       NOT NULL COMMENT '工作单所有者',
    candidate_title   varchar(200) NOT NULL COMMENT '建单时的候选标题',
    evidence_snapshot json         NOT NULL COMMENT '候选线索，不是已证实新闻正文',
    latest_version_id bigint       NULL COMMENT '最新稿件版本',
    create_dept       bigint       NULL,
    create_by         bigint       NULL,
    create_time       datetime(3)  NOT NULL,
    update_by         bigint       NULL,
    update_time       datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_article_work_candidate (candidate_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='热点图文工作单';

CREATE TABLE heron_article_version (
    id               bigint       NOT NULL COMMENT '主键',
    work_id          bigint       NOT NULL COMMENT '图文工作单 ID',
    version_no       int          NOT NULL COMMENT '工作单内递增版本号',
    content_snapshot mediumtext   NOT NULL COMMENT '原样持久化序列化后的 JSON，避免 JSON 列重排造成指纹不符',
    content_sha256   char(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    review_status    varchar(16)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'pending',
    review_sha256    char(64)     CHARACTER SET ascii COLLATE ascii_bin NULL,
    review_by        bigint       NULL,
    review_at        datetime(3)  NULL,
    review_reason    varchar(1000) NULL,
    create_dept      bigint       NULL,
    create_by        bigint       NULL,
    create_time      datetime(3)  NOT NULL,
    update_by        bigint       NULL,
    update_time      datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_article_work_version (work_id, version_no),
    CONSTRAINT ck_article_version_no CHECK (version_no > 0),
    CONSTRAINT ck_article_version_content CHECK (JSON_VALID(content_snapshot) AND OCTET_LENGTH(content_snapshot) <= 65536),
    CONSTRAINT ck_article_version_sha CHECK (content_sha256 REGEXP '^[0-9a-f]{64}$'),
    CONSTRAINT ck_article_version_review CHECK (
        (review_status = 'pending' AND review_sha256 IS NULL AND review_by IS NULL AND review_at IS NULL AND review_reason IS NULL)
        OR (review_status IN ('sandbox_approved','sandbox_rejected') AND review_sha256 IS NOT NULL
            AND review_sha256 = content_sha256 AND review_by IS NOT NULL AND review_at IS NOT NULL
            AND (review_status <> 'sandbox_rejected' OR (review_reason IS NOT NULL AND CHAR_LENGTH(TRIM(review_reason)) > 0)))
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='图文稿件与沙箱审稿版本';

-- 回滚口径：停用图文接口并备份/确认可删除图文工作单后，依赖顺序先移除 heron_article_version，再移除 heron_article_work。
