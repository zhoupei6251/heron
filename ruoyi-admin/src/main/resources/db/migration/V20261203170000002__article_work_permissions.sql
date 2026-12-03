-- 接入基座角色分配，不自动授予任何角色，也不添加未实现的前端页面。
INSERT INTO sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
     visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT actions.menu_id, actions.menu_name, parent.menu_id, actions.order_num, '', '', '', 'N', 'Y', 'F',
    '0', '0', actions.perms, '#', NULL, parent.create_by, SYSDATE(), NULL, NULL, '热点图文沙箱接口权限'
FROM sys_menu parent
CROSS JOIN (
    SELECT 1761400000000002180 AS menu_id, '图文查询' AS menu_name, 18 AS order_num, 'heron:articleWork:query' AS perms
    UNION ALL SELECT 1761400000000002181, '图文建单', 19, 'heron:articleWork:add'
    UNION ALL SELECT 1761400000000002182, '图文另存版本', 20, 'heron:articleWork:edit'
    UNION ALL SELECT 1761400000000002183, '图文沙箱审稿', 21, 'heron:articleWork:review'
) actions
WHERE parent.menu_id = 1761400000000002000;

-- 回滚口径：先删除上述四个菜单 ID 对应的 sys_role_menu 关联，再删除 sys_menu 权限行。
