-- PR10：版本化内容策略实验(ContentStrategyExperiment)与账号分配(Assignment)。
-- 只加表/加索引，不 DROP、不改已执行脚本；实验身份随冻结包/发布回执追溯，发布后不可重写。
-- 样本阈值、观察窗口与放量规则先按确定性占位落账，后续用真实基线校准。
-- 回滚见末尾注释（Flyway 社区版不自动回滚）。

-- 1. 实验定义：同账号一次只比较少量变量；一次只改一个约定变量。
--    状态机 DRAFT → APPROVED → RUNNING → FROZEN / STOPPED；
--    只有人工 APPROVED 的实验才能进入 RUNNING；进入 RUNNING 后冻结变量与版本快照。
CREATE TABLE heron_content_strategy_experiment (
    id                  bigint       NOT NULL,
    name                varchar(128) NOT NULL COMMENT '实验名称',
    line                varchar(16)  NOT NULL COMMENT 'article/news',
    variable_key        varchar(64)  NOT NULL COMMENT '约定变量键（单变量，白名单维度）',
    variable_value      varchar(500) NOT NULL COMMENT '实验组取值',
    control_value       varchar(500) NOT NULL COMMENT '对照组沿用的已批准策略取值',
    status              varchar(16)  NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/APPROVED/RUNNING/FROZEN/STOPPED',
    experiment_version  int          NOT NULL DEFAULT 1 COMMENT '实验版本快照；进入 RUNNING 后冻结',
    sample_threshold    int          NOT NULL DEFAULT 30 COMMENT '样本阈值；未达阈值只出描述性报告',
    observation_window  varchar(32)  NOT NULL COMMENT '观察窗口：24h/72h/7d',
    approved_by         bigint       NULL COMMENT '人工批准人',
    approved_at         datetime(3)  NULL,
    approve_reason      varchar(500) NULL COMMENT '批准结论与原因',
    created_by          bigint       NULL,
    created_at          datetime(3)  NOT NULL,
    PRIMARY KEY (id),
    KEY ix_content_strategy_experiment_status (status, line),
    CONSTRAINT ck_content_strategy_experiment_line CHECK (line IN ('article','news')),
    CONSTRAINT ck_content_strategy_experiment_status CHECK (status IN ('DRAFT','APPROVED','RUNNING','FROZEN','STOPPED')),
    CONSTRAINT ck_content_strategy_experiment_window CHECK (observation_window IN ('24h','72h','7d'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='内容策略实验：版本化单变量对照，人工批准后才可启动';

-- 2. 账号分配：确定性哈希分配，落库为准；同账号同实验同版本只有一个分配。
--    assignment_key = experimentId:experimentVersion:accountId 的稳定哈希；
--    publication_ref 非空即已有发布回执，此后实验变量与分配身份不得重写。
CREATE TABLE heron_content_strategy_assignment (
    id                  bigint       NOT NULL,
    experiment_id       bigint       NOT NULL,
    experiment_version  int          NOT NULL COMMENT '分配时冻结的实验版本快照',
    account_id          varchar(64)  NOT NULL,
    arm                 varchar(16)  NOT NULL COMMENT 'CONTROL/TREATMENT',
    assignment_key      varchar(191) NOT NULL COMMENT '确定性分配键：experimentId:version:accountId 稳定哈希',
    assigned_at         datetime(3)  NOT NULL,
    frozen_at           datetime(3)  NULL COMMENT '实验身份冻结时点',
    publication_ref     varchar(191) NULL COMMENT '发布回执/冻结包引用；非空后禁止重写身份',
    PRIMARY KEY (id),
    UNIQUE KEY uk_content_strategy_assignment (experiment_id, experiment_version, account_id),
    UNIQUE KEY uk_content_strategy_assignment_key (assignment_key),
    KEY ix_content_strategy_assignment_account (account_id, arm),
    CONSTRAINT ck_content_strategy_assignment_arm CHECK (arm IN ('CONTROL','TREATMENT'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='实验账号分配：落库为准，发布后身份不可重写';

-- 回滚：
-- DROP TABLE heron_content_strategy_assignment;
-- DROP TABLE heron_content_strategy_experiment;
