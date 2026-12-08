-- V3.1.1 六阶段图新增 DRAFT/VISUAL 产物；非新闻 ResearchPackage 使用 RESEARCH_PACKAGE。
-- 旧 CHECK 未包含这三类，阶段执行会在 heron_article_artifact 首次落库时被数据库拒绝。
ALTER TABLE heron_article_artifact
    DROP CHECK ck_article_artifact_kind,
    ADD CONSTRAINT ck_article_artifact_kind CHECK (kind IN (
        'EVIDENCE_SNAPSHOT','PLAN','DOCUMENT','QUALITY','REVIEW','SEMANTIC',
        'VISUAL_SPEC','VISUAL','DRAFT','RENDER','PUBLISH_RECEIPT',
        'RAW_SOURCE','RESEARCH_PACKAGE'));

-- 回滚：
-- ALTER TABLE heron_article_artifact
--     DROP CHECK ck_article_artifact_kind,
--     ADD CONSTRAINT ck_article_artifact_kind CHECK (kind IN (
--         'EVIDENCE_SNAPSHOT','PLAN','DOCUMENT','QUALITY','REVIEW','SEMANTIC',
--         'VISUAL_SPEC','RENDER','PUBLISH_RECEIPT','RAW_SOURCE'));
