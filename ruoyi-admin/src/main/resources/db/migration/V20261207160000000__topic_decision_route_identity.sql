-- PR3：Topic Decision 路由身份落列；Project 回填 Topic 身份索引；视频项目允许 topic 来源。
-- 开发阶段直接增量；旧行与手工项目身份列保持为空，不伪造历史决策。
-- 本脚本只加列/索引/扩展 CHECK，不 DROP 表、不改已执行脚本；回滚见末尾注释。

-- 1. 决策表：把冻结进 reasonJson 的路由身份拆成可读列。启动链路只认决策记录，
--    不能再从请求里的 URL/sourceId/bizType 反推走哪条生产路径。
ALTER TABLE heron_topic_decision
    ADD COLUMN route_key            varchar(64)  NULL COMMENT '冻结路由键，如 article_v3:article / vibe_video:news',
    ADD COLUMN source_type          varchar(32)  NULL COMMENT '冻结来源类型，如 NEWS/DATASET/TREND/KNOWLEDGE',
    ADD COLUMN account_profile_version varchar(32) NULL COMMENT '冻结账号画像版本',
    ADD COLUMN account_profile_hash char(64) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '冻结账号画像内容哈希',
    ADD KEY ix_topic_decision_route (line, route_key);

-- 2. 视频项目：Topic 身份列（topic_snapshot_id/topic_decision_id/topic_reservation_id/
--    account_id/angle_hash）由基线 V20261205103000000 已加；本 PR 补决策/认领索引支撑幂等反查，
--    并放开 origin_type 的 topic 取值（Topic 决策直接发起的 Vibe 项目）。
ALTER TABLE heron_video_project
    ADD KEY ix_video_project_topic_decision (topic_decision_id),
    ADD KEY ix_video_project_topic_reservation (topic_reservation_id);

ALTER TABLE heron_video_project
    DROP CHECK ck_video_project_origin,
    ADD CONSTRAINT ck_video_project_origin CHECK (origin_type IN ('manual','candidate','research','scheduled','topic'));

-- 3. 图文项目：Topic 身份列由基线 V20261205103000000 已加；本 PR 补决策索引支撑幂等反查。
ALTER TABLE heron_article_project
    ADD KEY ix_article_project_topic_decision (topic_decision_id);

-- 回滚：
-- ALTER TABLE heron_article_project DROP INDEX ix_article_project_topic_decision;
-- ALTER TABLE heron_video_project DROP INDEX ix_video_project_topic_reservation,
--   DROP INDEX ix_video_project_topic_decision;
-- ALTER TABLE heron_video_project DROP CHECK ck_video_project_origin,
--   ADD CONSTRAINT ck_video_project_origin CHECK (origin_type IN ('manual','candidate','research','scheduled'));
-- ALTER TABLE heron_topic_decision DROP INDEX ix_topic_decision_route,
--   DROP COLUMN account_profile_hash, DROP COLUMN account_profile_version,
--   DROP COLUMN source_type, DROP COLUMN route_key;
