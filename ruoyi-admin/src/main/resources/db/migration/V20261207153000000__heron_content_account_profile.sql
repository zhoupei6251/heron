-- 跨图文与 Vibe 的版本化账号画像。旧 heron_article_voice_profile 保留为只读兼容：
-- 运行时新代码只读新表，不再双写旧表；本迁移做一次性搬迁，可重复执行（唯一键冲突忽略）。
-- 回滚：删除 heron_content_account_profile 与 heron_article_version 新增列；旧表未被改动、未改名、未 DROP。

CREATE TABLE heron_content_account_profile (
    id                              bigint        NOT NULL COMMENT '主键',
    account_id                      varchar(64)   NOT NULL COMMENT '账号别名，与图文自动槽位、选题决策同源',
    version                         varchar(32)   NOT NULL COMMENT '画像版本号，同账号内唯一',
    status                          varchar(20)   NOT NULL DEFAULT 'ACTIVE' COMMENT 'DRAFT/ACTIVE/ARCHIVED',
    platforms_json                  json          NULL COMMENT '目标平台列表 JSON 数组',
    audience                        varchar(500)  NULL COMMENT '读者画像描述',
    topics_json                     json          NULL COMMENT '栏目/选题方向列表 JSON 数组',
    voice                           varchar(2000) NULL COMMENT '表达文风规则，只约束表达方式',
    red_lines_json                  json          NULL COMMENT '红线禁止项 JSON 数组，只做限制',
    visual_identity                 varchar(2000) NULL COMMENT '视觉身份约束',
    successful_patterns_json        json          NULL COMMENT '已验证有效表达范式列表 JSON 数组',
    negative_examples_json          json          NULL COMMENT '反例列表 JSON 数组',
    content_hash                    char(64)      CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '快照内容哈希，不含时间戳等易变字段',
    positive_corpus_artifact_id      bigint        NULL COMMENT '遗留正例语料产物引用，只读兼容',
    negative_corpus_artifact_id     bigint        NULL COMMENT '遗留反例语料产物引用，只读兼容',
    create_dept                     bigint        NULL,
    create_by                       bigint        NULL,
    create_time                     datetime(3)   NOT NULL,
    update_by                       bigint        NULL,
    update_time                     datetime(3)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_content_account_profile_version (account_id, version),
    KEY ix_content_account_profile_active (account_id, status, create_time),
    CONSTRAINT ck_content_account_profile_status CHECK (status IN ('DRAFT','ACTIVE','ARCHIVED')),
    CONSTRAINT ck_content_account_profile_hash CHECK (content_hash IS NULL OR content_hash REGEXP '^[0-9a-f]{64}$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='跨图文与Vibe的版本化账号画像';

ALTER TABLE heron_article_version
    ADD COLUMN account_profile_version varchar(32) NULL COMMENT '冻结的账号画像版本',
    ADD COLUMN account_profile_hash    char(64) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '冻结的账号画像内容哈希';

-- 一次性搬迁：旧文风规则的 prompt 落到 voice；读者/栏目/平台/红线等新画像字段为空，由后续编辑补齐。
-- INSERT IGNORE 使本脚本可重复执行：已存在 (account_id, version) 的行跳过，不覆盖新表已有内容。
INSERT IGNORE INTO heron_content_account_profile (
    id, account_id, version, status, platforms_json, audience, topics_json,
    voice, red_lines_json, visual_identity, successful_patterns_json, negative_examples_json,
    content_hash, positive_corpus_artifact_id, negative_corpus_artifact_id,
    create_dept, create_by, create_time, update_by, update_time
)
SELECT
    v.id,
    v.account_id,
    v.version,
    v.status,
    NULL,
    NULL,
    NULL,
    NULLIF(JSON_UNQUOTE(JSON_EXTRACT(v.rules_json, '$.prompt')), 'null'),
    NULL,
    NULL,
    NULL,
    NULL,
    NULL,
    v.positive_corpus_artifact_id,
    v.negative_corpus_artifact_id,
    v.create_dept,
    v.create_by,
    v.create_time,
    v.update_by,
    v.update_time
FROM heron_article_voice_profile v;
