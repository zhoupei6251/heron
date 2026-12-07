-- 审稿独立性只信任服务端冻结的作者身份和审稿来源；历史 reviewer_identity/independent 不可用于 ENFORCE 自动发布。
ALTER TABLE heron_article_version
    ADD COLUMN author_identity varchar(128) NULL COMMENT '服务端作者身份：model:<实际请求模型> 或 user:<用户ID>' AFTER content_sha256;

ALTER TABLE heron_article_review
    ADD COLUMN review_origin varchar(32) NOT NULL DEFAULT 'LEGACY' COMMENT 'MODEL/HUMAN/SYSTEM/LEGACY 审稿来源' AFTER reviewer_identity;

CREATE INDEX idx_article_review_origin ON heron_article_review (version_id, review_origin);
