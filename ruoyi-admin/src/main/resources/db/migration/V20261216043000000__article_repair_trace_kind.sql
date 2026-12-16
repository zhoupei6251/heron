-- 事实修复终态记录也要落审计产物；旧 CHECK 未包含 REPAIR_TRACE。
-- 必须保留此前各迁移已放行的 RESEARCH_CORPUS / RESEARCH_BRIEF 等 kind，否则已有行会让 ALTER 失败。
ALTER TABLE heron_article_artifact
    DROP CHECK ck_article_artifact_kind,
    ADD CONSTRAINT ck_article_artifact_kind CHECK (kind IN (
        'EVIDENCE_SNAPSHOT','PLAN','DOCUMENT','QUALITY','REVIEW','SEMANTIC',
        'VISUAL_SPEC','VISUAL','DRAFT','RENDER','PUBLISH_RECEIPT',
        'RAW_SOURCE','RESEARCH_PACKAGE','RESEARCH_CORPUS','RESEARCH_BRIEF','REPAIR_TRACE'));
