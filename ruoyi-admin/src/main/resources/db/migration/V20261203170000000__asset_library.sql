-- M4 视觉资产库：资产主档、不可变版本与 Run 使用关系。
-- 数据可清空，不做历史回填。

CREATE TABLE heron_asset (
  id                 bigint       NOT NULL COMMENT '主键',
  asset_type         varchar(16)  NOT NULL COMMENT 'CHARACTER/SCENE/PROP/STYLE/BGM/VOICE',
  code               varchar(64)  NOT NULL COMMENT '资产编码，同类型内唯一',
  name               varchar(100) NOT NULL,
  description        varchar(1000) NULL,
  status             varchar(16)  NOT NULL DEFAULT 'active' COMMENT 'active/archived',
  current_version_id bigint       NULL COMMENT '当前版本',
  cover_artifact_id  bigint       NULL COMMENT '封面产物',
  tags               varchar(500) NULL,
  create_dept        bigint NULL,
  create_by          bigint NULL,
  create_time        datetime(3) NOT NULL,
  update_by          bigint NULL,
  update_time        datetime(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_asset_type_code (asset_type, code),
  KEY ix_asset_type_status (asset_type, status),
  CONSTRAINT ck_asset_type CHECK (asset_type IN ('CHARACTER','SCENE','PROP','STYLE','BGM','VOICE')),
  CONSTRAINT ck_asset_status CHECK (status IN ('active','archived'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='视觉资产主档';

CREATE TABLE heron_asset_version (
  id                  bigint       NOT NULL COMMENT '主键',
  asset_id            bigint       NOT NULL,
  version_no          int          NOT NULL,
  prompt              text         NULL,
  generation_config   json         NULL,
  manifest_json       json         NULL,
  preview_artifact_id bigint       NULL,
  license             varchar(64)  NULL,
  source              varchar(512) NULL,
  compatibility       varchar(255) NULL COMMENT '适用画幅/镜头/动作范围',
  content_hash        char(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  status              varchar(16)  NOT NULL DEFAULT 'active' COMMENT 'active/archived',
  create_dept         bigint NULL,
  create_by           bigint NULL,
  create_time         datetime(3) NOT NULL,
  update_by           bigint NULL,
  update_time         datetime(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_asset_version_no (asset_id, version_no),
  KEY ix_asset_version_status (asset_id, status),
  CONSTRAINT ck_asset_version_status CHECK (status IN ('active','archived')),
  CONSTRAINT ck_asset_version_hash CHECK (content_hash IS NULL OR content_hash REGEXP '^[0-9a-fA-F]{64}$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='资产不可变版本';

CREATE TABLE heron_run_asset (
  id                bigint      NOT NULL COMMENT '主键',
  run_id            bigint      NOT NULL COMMENT 'Run ID',
  asset_id          bigint      NOT NULL,
  asset_version_id  bigint      NOT NULL,
  usage_role        varchar(48) NOT NULL DEFAULT 'general' COMMENT '角色/场景/道具等使用位置',
  shot_ref          varchar(160) NULL COMMENT '镜头引用',
  selection_mode    varchar(16) NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO/PREFERRED/PINNED',
  override_snapshot json        NULL,
  create_dept       bigint NULL,
  create_by         bigint NULL,
  create_time       datetime(3) NOT NULL,
  update_by         bigint NULL,
  update_time       datetime(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_run_asset_role (run_id, asset_id, usage_role),
  KEY ix_run_asset_run (run_id),
  KEY ix_run_asset_asset (asset_id),
  CONSTRAINT ck_run_asset_mode CHECK (selection_mode IN ('AUTO','PREFERRED','PINNED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Run 使用的资产版本与约束';

INSERT INTO sys_menu
  (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
   visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 1761400000000002160, '视觉资产', 1761400000000002000, 11, 'asset-library', 'heron/asset/library/index', '',
  'N', 'Y', 'C', '0', '0', 'heron:asset:list', 'picture-filled', NULL, 1761000000000000103,
  sysdate(), null, null, '角色/场景/道具/风格/BGM/配音资产库'
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 1761400000000002000);

INSERT INTO sys_menu
  (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
   visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 1761400000000002161, '资产查询', 1761400000000002160, 1, '', '', '', 'N', 'Y', 'F',
  '0', '0', 'heron:asset:query', '#', NULL, 1761000000000000103, sysdate(), null, null, ''
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 1761400000000002160);

INSERT INTO sys_menu
  (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
   visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 1761400000000002162, '资产新增', 1761400000000002160, 2, '', '', '', 'N', 'Y', 'F',
  '0', '0', 'heron:asset:add', '#', NULL, 1761000000000000103, sysdate(), null, null, ''
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 1761400000000002160);

INSERT INTO sys_menu
  (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
   visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 1761400000000002163, '资产编辑', 1761400000000002160, 3, '', '', '', 'N', 'Y', 'F',
  '0', '0', 'heron:asset:edit', '#', NULL, 1761000000000000103, sysdate(), null, null, ''
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 1761400000000002160);
