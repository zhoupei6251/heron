-- 平台发布账号管理权限：审批、激活、bootstrap、verify-session。
-- 不自动授予角色；由管理员在角色管理里勾选。
INSERT INTO sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type,
     visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 1761400000000002246, '发布账号管理', 1761400000000002205, 6, '', '', '', 'N', 'Y', 'F',
       '0', '0', 'heron:articlePublish:manage', '#', NULL, 1761000000000000103, SYSDATE(), NULL, NULL,
       '平台账号审批、激活、登录 bootstrap 与会话检查'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu existing WHERE existing.menu_id = 1761400000000002246);

-- 回滚口径：先删除 sys_role_menu 中该 menu_id 的关联，再删除 sys_menu 行。
