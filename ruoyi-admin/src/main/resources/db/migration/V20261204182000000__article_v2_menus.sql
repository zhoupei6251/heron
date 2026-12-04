-- 图文 V2 工作台菜单与按钮权限；不自动授予任何角色，沿用现有 Heron 菜单挂载点。
INSERT INTO sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
     visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT pages.menu_id, pages.menu_name, 1761400000000002000, pages.order_num, pages.path, pages.component,
       '', 'N', 'Y', 'C', '0', '0', pages.perms, pages.icon, NULL, 1761000000000000103, SYSDATE(), NULL, NULL, pages.remark
FROM (
    SELECT 1761400000000002201 AS menu_id, '选题雷达' AS menu_name, 31 AS order_num, 'topic-radar' AS path,
           'heron/topic/radar/index' AS component, 'heron:topic:query' AS perms, 'radar' AS icon,
           '主题来源、快照、评分与认领' AS remark
    UNION ALL SELECT 1761400000000002202, '图文工作台', 32, 'article-work', 'heron/article/work/index',
           'heron:articleProject:query', 'documentation', '项目、Run、阶段与版本'
    UNION ALL SELECT 1761400000000002203, '图文编辑台', 33, 'article-studio', 'heron/article/studio/index',
           'heron:articleReview:query', 'edit', '证据、Claim、审稿、文风与视觉'
    UNION ALL SELECT 1761400000000002204, '图文数据', 34, 'article-analytics', 'heron/article/analytics/index',
           'heron:articleMetric:query', 'chart', '发布表现、策略归因与样本量'
    UNION ALL SELECT 1761400000000002205, '图文发布', 35, 'article-publish', 'heron/article/publish/index',
           'heron:articlePublish:query', 'send', 'Prepare、Submit、Reconcile 与 Resolve'
    UNION ALL SELECT 1761400000000002206, '图文评测', 36, 'article-eval', 'heron/article/eval/index',
           'heron:articleEval:query', 'star', '离线盲评与人工基线'
) pages
WHERE NOT EXISTS (SELECT 1 FROM sys_menu existing WHERE existing.menu_id = pages.menu_id);

INSERT INTO sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
     visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT actions.menu_id, actions.menu_name, actions.parent_id, actions.order_num, '', '', '', 'N', 'Y', 'F',
       '0', '0', actions.perms, '#', NULL, 1761000000000000103, SYSDATE(), NULL, NULL, actions.remark
FROM (
    SELECT 1761400000000002211 AS menu_id, '主题接入' AS menu_name, 1761400000000002201 AS parent_id,
           1 AS order_num, 'heron:topic:add' AS perms, '来源条目写入主题' AS remark
    UNION ALL SELECT 1761400000000002212, '主题改判', 1761400000000002201, 2, 'heron:topic:decide', '人工改判生成派生快照'
    UNION ALL SELECT 1761400000000002213, '主题认领', 1761400000000002201, 3, 'heron:topic:reserve', '账号与角度唯一认领'
    UNION ALL SELECT 1761400000000002221, '项目查询', 1761400000000002202, 1, 'heron:articleProject:query', '读取项目与 Run'
    UNION ALL SELECT 1761400000000002222, '项目创建', 1761400000000002202, 2, 'heron:articleProject:add', '手工创建图文项目'
    UNION ALL SELECT 1761400000000002223, 'Run 创建', 1761400000000002202, 3, 'heron:articleProject:generate', '冻结输入并创建阶段任务'
    UNION ALL SELECT 1761400000000002224, '阶段推进', 1761400000000002202, 4, 'heron:articleProject:edit', '完成、重试或取消阶段'
    UNION ALL SELECT 1761400000000002231, '审稿查询', 1761400000000002203, 1, 'heron:articleReview:query', '读取审稿与 QualityDecision'
    UNION ALL SELECT 1761400000000002232, '提交审稿', 1761400000000002203, 2, 'heron:articleReview:submit', '事实、编辑、传播或人工审稿'
    UNION ALL SELECT 1761400000000002241, '发布查询', 1761400000000002205, 1, 'heron:articlePublish:query', '读取发布尝试与回执'
    UNION ALL SELECT 1761400000000002242, '发布准备', 1761400000000002205, 2, 'heron:articlePublish:prepare', '冻结发布载荷'
    UNION ALL SELECT 1761400000000002243, '真实提交', 1761400000000002205, 3, 'heron:articlePublish:submit', '白名单账号单次提交'
    UNION ALL SELECT 1761400000000002244, '发布对账', 1761400000000002205, 4, 'heron:articlePublish:reconcile', '只读核对平台结果'
    UNION ALL SELECT 1761400000000002245, '人工处置', 1761400000000002205, 5, 'heron:articlePublish:resolve', '确认已发布或未发布'
    UNION ALL SELECT 1761400000000002251, '指标查询', 1761400000000002204, 1, 'heron:articleMetric:query', '读取分窗指标与归因'
    UNION ALL SELECT 1761400000000002252, '指标写入', 1761400000000002204, 2, 'heron:articleMetric:add', '导入 API/导出/手工指标'
    UNION ALL SELECT 1761400000000002253, '归因刷新', 1761400000000002204, 3, 'heron:articleMetric:edit', '重算策略统计'
    UNION ALL SELECT 1761400000000002261, '评测查询', 1761400000000002206, 1, 'heron:articleEval:query', '读取盲评样本与汇总'
    UNION ALL SELECT 1761400000000002262, '评测样本', 1761400000000002206, 2, 'heron:articleEval:add', '冻结 V1/V2 对照样本'
    UNION ALL SELECT 1761400000000002263, '人工盲评', 1761400000000002206, 3, 'heron:articleEval:label', '写入偏好与维度评分'
) actions
WHERE NOT EXISTS (SELECT 1 FROM sys_menu existing WHERE existing.menu_id = actions.menu_id);

-- 回滚口径：先删除上述 menu_id 对应的 sys_role_menu 关联，再删除 sys_menu 行。
