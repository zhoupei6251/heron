-- M4 产物目录：Task/Run 产生的文件与结构化结果索引；文件本体仍在本地/OSS。
-- 数据可清空，不做历史回填。

CREATE TABLE heron_artifact (
  id            bigint        NOT NULL COMMENT '主键',
  artifact_id   varchar(128)  NOT NULL COMMENT '逻辑产物标识，如 mp4/contact_sheet',
  project_id    bigint        NOT NULL COMMENT '所属项目',
  run_id        bigint        NOT NULL COMMENT '所属 Run（heron_production_task.id）',
  run_task_id   bigint        NULL COMMENT '所属子任务',
  version_id    bigint        NULL COMMENT '交付版本',
  artifact_type varchar(48)   NOT NULL COMMENT '产物类型',
  file_name     varchar(255)  NOT NULL COMMENT '文件名',
  media_type    varchar(128)  NOT NULL COMMENT 'MIME',
  storage_key   varchar(768)  NOT NULL COMMENT '本地/OSS 存储定位，仅内部使用',
  bytes         bigint        NOT NULL COMMENT '字节数',
  sha256        char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '内容指纹',
  status        varchar(20)   NOT NULL DEFAULT 'available' COMMENT 'temporary/finalized/available/expired',
  metadata      json          NULL COMMENT '结构化附加信息',
  create_dept   bigint NULL,
  create_by     bigint NULL,
  create_time   datetime(3) NOT NULL,
  update_by     bigint NULL,
  update_time   datetime(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_artifact_run_name (run_id, artifact_id),
  KEY ix_artifact_project_time (project_id, create_time),
  KEY ix_artifact_run_type (run_id, artifact_type),
  KEY ix_artifact_task (run_task_id),
  KEY ix_artifact_version (version_id),
  KEY ix_artifact_sha (sha256),
  CONSTRAINT ck_artifact_sha CHECK (sha256 REGEXP '^[0-9a-fA-F]{64}$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='产物目录';
