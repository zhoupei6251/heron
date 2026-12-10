-- V3.2 取证阶段冻结研究语料和研究简报，保留原有产物类型约束。
ALTER TABLE heron_article_artifact
    DROP CHECK ck_article_artifact_kind,
    ADD CONSTRAINT ck_article_artifact_kind CHECK (kind IN (
        'EVIDENCE_SNAPSHOT','PLAN','DOCUMENT','QUALITY','REVIEW','SEMANTIC',
        'VISUAL_SPEC','VISUAL','DRAFT','RENDER','PUBLISH_RECEIPT',
        'RAW_SOURCE','RESEARCH_PACKAGE','RESEARCH_CORPUS','RESEARCH_BRIEF'));
