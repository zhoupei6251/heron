-- 图文审核中间产物落盘需要新的产物类型：审核轨迹、审稿原文、最佳候选稿/视觉、候选质量报告。
-- 保留此前各迁移已放行的全部 kind，否则已有行会让 ALTER 失败。
ALTER TABLE heron_article_artifact
    DROP CHECK ck_article_artifact_kind,
    ADD CONSTRAINT ck_article_artifact_kind CHECK (kind IN (
        'EVIDENCE_SNAPSHOT','PLAN','DOCUMENT','QUALITY','REVIEW','SEMANTIC',
        'VISUAL_SPEC','VISUAL','DRAFT','RENDER','PUBLISH_RECEIPT',
        'RAW_SOURCE','RESEARCH_PACKAGE','RESEARCH_CORPUS','RESEARCH_BRIEF','REPAIR_TRACE',
        'AUDIT_TRACE','AUDIT_REVIEW','AUDIT_CANDIDATE','AUDIT_VISUAL','QUALITY_CANDIDATE'));
