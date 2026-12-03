-- 视频项目根对象与 Run 关联。
-- 当前数据策略为「清空重来」：本迁移只建表/加列，不做历史回填。
-- 回滚：删除本迁移新增的 sys_menu 行，然后 DROP TABLE heron_video_project，并移除下列 ALTER 新增列。

CREATE TABLE heron_video_project (
  id                  bigint        NOT NULL COMMENT '主键',
  owner_id            bigint        NOT NULL COMMENT '项目归属用户',
  title               varchar(200)  NOT NULL COMMENT '项目标题',
  topic               text          NULL COMMENT '选题与核心问题',
  description         text          NULL COMMENT '项目备注',
  origin_type         varchar(24)   NOT NULL DEFAULT 'manual' COMMENT 'manual/candidate/research/scheduled',
  origin_ref_id       bigint        NULL COMMENT '候选或研究来源引用',
  legacy_work_id      bigint        NULL COMMENT '迁移期关联 heron_news_work',
  status              varchar(24)   NOT NULL DEFAULT 'draft' COMMENT 'draft/ready/running/review_required/completed/archived',
  active_run_id       bigint        NULL COMMENT '当前活动 Run（heron_production_task.id）',
  current_version_id  bigint        NULL COMMENT '当前展示版本',
  project_config      json          NOT NULL COMMENT '可编辑默认配置，不作为已运行 Run 的真实输入',
  revision            bigint        NOT NULL DEFAULT 0 COMMENT 'CAS 乐观锁',
  create_dept         bigint        NULL,
  create_by           bigint        NULL,
  create_time         datetime(3)   NOT NULL,
  update_by           bigint        NULL,
  update_time         datetime(3)   NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_video_project_legacy_work (legacy_work_id),
  KEY ix_video_project_owner_update (owner_id, update_time),
  KEY ix_video_project_status_update (status, update_time),
  CONSTRAINT ck_video_project_origin CHECK (origin_type IN ('manual','candidate','research','scheduled')),
  CONSTRAINT ck_video_project_status CHECK (status IN ('draft','ready','running','review_required','completed','archived')),
  CONSTRAINT ck_video_project_title CHECK (CHAR_LENGTH(TRIM(title)) > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='视频项目根对象';

ALTER TABLE heron_production_task
  ADD COLUMN project_id     bigint      NULL COMMENT '所属视频项目',
  ADD COLUMN run_no         int         NULL COMMENT '项目内运行序号',
  ADD COLUMN run_kind       varchar(20) NULL COMMENT 'initial/rerun/repair/variation',
  ADD COLUMN parent_run_id  bigint      NULL COMMENT '派生自哪一轮 Run',
  ADD COLUMN context_id     bigint      NULL COMMENT '冻结上下文 heron_production_context.id',
  ADD COLUMN graph_version  varchar(32) NULL COMMENT 'DAG schema/planner 版本',
  ADD COLUMN plan_hash      char(64) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '本轮计划摘要',
  ADD UNIQUE KEY uk_production_task_project_run (project_id, run_no),
  ADD KEY ix_production_task_project_time (project_id, create_time);

ALTER TABLE heron_video_version
  ADD COLUMN project_id bigint NULL COMMENT '所属视频项目',
  ADD COLUMN context_id bigint NULL COMMENT '冻结上下文',
  ADD KEY ix_video_version_project (project_id, version_no);

ALTER TABLE heron_production_context
  ADD COLUMN project_id bigint NULL COMMENT '所属视频项目',
  ADD KEY ix_production_context_project (project_id, context_no);

-- 菜单：动态路由由 sys_menu 驱动，前端不写死业务路由。
INSERT INTO sys_menu
  (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
   visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 1761400000000002150, '视频项目', 1761400000000002000, 3, 'project', 'heron/project/index', '',
  'N', 'Y', 'C', '0', '0', 'heron:project:list', 'video', NULL, 1761000000000000103,
  sysdate(), null, null, '视频项目库：一个项目多条 Run'
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 1761400000000002000);

INSERT INTO sys_menu
  (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
   visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 1761400000000002151, '项目查询', 1761400000000002150, 1, '', '', '', 'N', 'Y', 'F',
  '0', '0', 'heron:project:query', '#', NULL, 1761000000000000103, sysdate(), null, null, ''
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 1761400000000002150);

INSERT INTO sys_menu
  (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
   visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 1761400000000002152, '项目新建', 1761400000000002150, 2, '', '', '', 'N', 'Y', 'F',
  '0', '0', 'heron:project:add', '#', NULL, 1761000000000000103, sysdate(), null, null, ''
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 1761400000000002150);

INSERT INTO sys_menu
  (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
   visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 1761400000000002153, '项目编辑', 1761400000000002150, 3, '', '', '', 'N', 'Y', 'F',
  '0', '0', 'heron:project:edit', '#', NULL, 1761000000000000103, sysdate(), null, null, ''
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 1761400000000002150);

INSERT INTO sys_menu
  (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
   visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 1761400000000002154, '发起运行', 1761400000000002150, 4, '', '', '', 'N', 'Y', 'F',
  '0', '0', 'heron:project:generate', '#', NULL, 1761000000000000103, sysdate(), null, null, ''
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 1761400000000002150);

INSERT INTO sys_menu
  (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
   visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 1761400000000002155, '项目工作室', 1761400000000002000, 93, 'project-studio', 'heron/project/studio', '',
  'N', 'Y', 'C', '1', '0', 'heron:project:query', 'video', NULL, 1761000000000000103,
  sysdate(), null, null, '项目身份进入现有工作室的隐藏路由'
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 1761400000000002000);
