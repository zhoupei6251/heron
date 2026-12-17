-- 去掉图文线与 Topic 中遗留的版本化命名：表、索引、列、判别值与存储元数据统一为当前语义名。
-- 冻结输入 input_json、审计日志与历史工件正文保留原样，避免改写快照哈希与历史证据；这里只改当前生效的结构与判别字段。

-- 1) 图文 Claim 审计表：heron_article_v2_audit -> heron_article_claim_audit
RENAME TABLE heron_article_v2_audit TO heron_article_claim_audit;

ALTER TABLE heron_article_claim_audit
    RENAME INDEX uk_article_v2_version TO uk_article_claim_version,
    RENAME INDEX ix_article_v2_work TO ix_article_claim_work,
    DROP CHECK ck_article_v2_status,
    ADD CONSTRAINT ck_article_claim_audit_status CHECK (status IN ('PASS','FAIL')),
    COMMENT = '图文 Claim 编译审计';

UPDATE heron_article_claim_audit
SET schema_version = 'heron-article-claim-report'
WHERE schema_version = 'heron-article-v2-report/2';

UPDATE heron_article_claim_audit
SET report_json = JSON_SET(report_json, '$.schema', 'heron-article-claim-report')
WHERE report_json IS NOT NULL
  AND JSON_CONTAINS_PATH(report_json, 'one', '$.schema')
  AND JSON_UNQUOTE(JSON_EXTRACT(report_json, '$.schema')) = 'heron-article-v2-report/2';

UPDATE heron_article_claim_audit
SET report_json = JSON_SET(report_json, '$.summary',
        REPLACE(JSON_UNQUOTE(JSON_EXTRACT(report_json, '$.summary')), 'V2 门禁', '证据门禁'))
WHERE report_json IS NOT NULL
  AND JSON_CONTAINS_PATH(report_json, 'one', '$.summary')
  AND JSON_UNQUOTE(JSON_EXTRACT(report_json, '$.summary')) LIKE '%V2 门禁%';

-- 2) 离线盲评：基线与候选版本列 / 标签约束 / 已存标签值
ALTER TABLE heron_article_eval_case
    DROP CHECK ck_article_eval_label;

ALTER TABLE heron_article_eval_case
    RENAME COLUMN v1_version_id TO baseline_version_id,
    RENAME COLUMN v2_version_id TO candidate_version_id;

UPDATE heron_article_eval_case
SET blind_label = CASE blind_label WHEN 'V1' THEN 'BASELINE' WHEN 'V2' THEN 'CANDIDATE' ELSE blind_label END
WHERE blind_label IN ('V1', 'V2');

UPDATE heron_article_eval_case
SET human_label = JSON_SET(human_label, '$.preferred',
        CASE JSON_UNQUOTE(JSON_EXTRACT(human_label, '$.preferred'))
            WHEN 'V1' THEN 'BASELINE' WHEN 'V2' THEN 'CANDIDATE'
            ELSE JSON_UNQUOTE(JSON_EXTRACT(human_label, '$.preferred')) END)
WHERE human_label IS NOT NULL
  AND JSON_CONTAINS_PATH(human_label, 'one', '$.preferred')
  AND JSON_UNQUOTE(JSON_EXTRACT(human_label, '$.preferred')) IN ('V1', 'V2');

ALTER TABLE heron_article_eval_case
    MODIFY COLUMN blind_label varchar(16) NULL COMMENT 'BASELINE/CANDIDATE/TIE/UNLABELED',
    ADD CONSTRAINT ck_article_eval_label CHECK (blind_label IS NULL OR blind_label IN ('BASELINE','CANDIDATE','TIE','UNLABELED'));

-- 3) 共享执行：生产线、任务类型、请求键、图版本与历史错误码
UPDATE heron_production_lane
SET biz_type = 'article_line'
WHERE biz_type = 'article_v3';

UPDATE heron_production_task
SET biz_type = 'article_line',
    request_key = REPLACE(request_key, 'article-v3-', 'article-line-')
WHERE biz_type = 'article_v3';

UPDATE heron_production_task
SET graph_version = 'article-dag'
WHERE graph_version = 'article-v3/2';

UPDATE heron_production_task
SET graph_version = 'article-legacy'
WHERE graph_version = 'article-v3/1';

UPDATE heron_production_task
SET error_code = REPLACE(error_code, 'article_v3_artifact_', 'article_artifact_')
WHERE error_code LIKE 'article_v3_artifact_%';

UPDATE heron_run_task
SET error_code = REPLACE(error_code, 'article_v3_artifact_', 'article_artifact_')
WHERE error_code LIKE 'article_v3_artifact_%';

UPDATE heron_task_attempt
SET error_code = REPLACE(error_code, 'article_v3_artifact_', 'article_artifact_')
WHERE error_code LIKE 'article_v3_artifact_%';

UPDATE heron_run_event
SET payload = REPLACE(payload, 'article_v3_artifact_', 'article_artifact_')
WHERE payload LIKE '%article_v3_artifact_%';

-- 4) 图文工件元数据与视觉规格中的模板版本
UPDATE heron_article_artifact
SET metadata_json = REPLACE(
        REPLACE(metadata_json, '"article-v3"', '"article-line"'),
        '"article-v2-audit"', '"article-claim-audit"')
WHERE metadata_json LIKE '%article-v3%'
   OR metadata_json LIKE '%article-v2-audit%';

UPDATE heron_article_visual
SET spec_json = REPLACE(spec_json, '"article-visual-v2"', '"article-visual"')
WHERE spec_json LIKE '%article-visual-v2%';

-- 5) Topic：路由键、策略版本、信号版本与决策/快照项内的可读说明
UPDATE heron_topic_decision
SET route_key = 'article_line:article',
    reason_json = REPLACE(REPLACE(reason_json, 'article_v3:article', 'article_line:article'),
        'default-v2', 'default')
WHERE route_key = 'article_v3:article'
   OR reason_json LIKE '%article_v3:article%'
   OR reason_json LIKE '%default-v2%';

UPDATE heron_topic_snapshot
SET strategy_version = 'topic'
WHERE strategy_version = 'topic-v3';

UPDATE heron_topic_snapshot_item
SET score_explanation = REPLACE(REPLACE(score_explanation, 'article_v3:article', 'article_line:article'),
        'default-v2', 'default'),
    features_json = REPLACE(features_json, 'default-v2', 'default')
WHERE score_explanation LIKE '%article_v3:article%'
   OR score_explanation LIKE '%default-v2%'
   OR features_json LIKE '%default-v2%';

UPDATE heron_topic_signal
SET version = 'topic-ingest'
WHERE version = 'topic-ingest-v3';
