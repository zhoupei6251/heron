-- 本地沙箱的不可变发布包和独立尝试账本，不共享真实发布状态或视频字段。
CREATE TABLE heron_article_sandbox_bundle (
    id             bigint NOT NULL COMMENT '主键',
    work_id        bigint NOT NULL COMMENT '图文工作单 ID',
    version_id     bigint NOT NULL COMMENT '图文稿件版本 ID',
    content_sha256 char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    bundle_sha256  char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    archive        mediumblob NOT NULL COMMENT '沙箱用不可变 ZIP，最多 8 MiB',
    create_dept    bigint NULL,
    create_by      bigint NULL,
    create_time    datetime(3) NOT NULL,
    update_by      bigint NULL,
    update_time    datetime(3) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_article_sandbox_bundle (version_id, bundle_sha256),
    CONSTRAINT ck_article_sandbox_bundle_size CHECK (OCTET_LENGTH(archive) BETWEEN 1 AND 8388608)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='图文发布沙箱冻结包';

CREATE TABLE heron_article_sandbox_attempt (
    id                bigint NOT NULL COMMENT '主键',
    work_id           bigint NOT NULL,
    version_id        bigint NOT NULL,
    bundle_id         bigint NOT NULL,
    content_sha256    char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    bundle_sha256     char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    account           varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '沙箱账号别名，不是凭据',
    source_id         bigint NOT NULL COMMENT '冻结候选线索中本次选定的来源 ID',
    slot_key          varchar(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status            varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    receipt_json      json NULL,
    failure_code      varchar(64) NULL,
    resolved_by       bigint NULL,
    resolved_at       datetime(3) NULL,
    resolution_reason varchar(1000) NULL,
    create_dept       bigint NULL,
    create_by         bigint NULL,
    create_time       datetime(3) NOT NULL,
    update_by         bigint NULL,
    update_time       datetime(3) NOT NULL,
    active_account    varchar(64) CHARACTER SET ascii COLLATE ascii_bin GENERATED ALWAYS AS (
        CASE WHEN status IN ('started','unknown') THEN account ELSE NULL END) STORED,
    guarded_work_id   bigint GENERATED ALWAYS AS (
        CASE WHEN status IN ('started','unknown','sandbox_completed') THEN work_id ELSE NULL END) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uk_article_sandbox_slot (account, slot_key),
    UNIQUE KEY uk_article_sandbox_active_account (active_account),
    UNIQUE KEY uk_article_sandbox_guarded_work (guarded_work_id),
    KEY ix_article_sandbox_work_version (work_id, version_id, id),
    CONSTRAINT ck_article_sandbox_attempt_status CHECK (status IN ('started','unknown','sandbox_completed','not_submitted')),
    CONSTRAINT ck_article_sandbox_attempt_receipt CHECK ((status = 'sandbox_completed') = (receipt_json IS NOT NULL)),
    CONSTRAINT ck_article_sandbox_attempt_resolved CHECK (
        status <> 'not_submitted' OR (resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND resolution_reason IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='图文发布沙箱账本';

-- 单独分配能力，不给任何角色自动开权限，也不依赖未实现的菜单页面。
INSERT INTO sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
     visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 1761400000000002184, '图文发布沙箱', menu_id, 22, '', '', '', 'N', 'Y', 'F',
    '0', '0', 'heron:articleWork:publishSandbox', '#', NULL, create_by, SYSDATE(), NULL, NULL, '只允许本地沙箱，不会真实发布'
FROM sys_menu WHERE menu_id = 1761400000000002000;

-- 回滚口径：先关闭沙箱并备份冻结包和账本，再移除权限角色关系、权限、尝试表与包表（按此顺序）。
