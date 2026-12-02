-- 参考卡工作台：草稿与已上架正文独立，版本用于防止编辑覆盖。
ALTER TABLE heron_reference_card
    ADD COLUMN version INT NOT NULL DEFAULT 0 COMMENT '调和与上架操作的乐观锁版本';

INSERT INTO sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type,
     visible, status, perms, icon, create_dept, create_by, create_time, remark)
SELECT 1761400000000002140, '参考卡', menu_id, 14, 'referenceCard', 'heron/referenceCard/index',
       'N', 'Y', 'C', '0', '0', 'heron:referenceCard:list', 'list', NULL, 1761000000000000103,
       UTC_TIMESTAMP(), '查阅参考出处、调和草稿和管理导演货架'
FROM sys_menu WHERE menu_id = 1761400000000002000;

INSERT INTO sys_menu
    (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type,
     visible, status, perms, icon, create_dept, create_by, create_time)
SELECT actions.id, actions.label, menu.menu_id, actions.sort_no, '', 'N', 'Y', 'F', '0', '0',
       actions.permission, '#', NULL, 1761000000000000103, UTC_TIMESTAMP()
FROM sys_menu menu
CROSS JOIN (
    SELECT 1761400000000002141 AS id, '调和参考卡' AS label, 1 AS sort_no, 'heron:referenceCard:edit' AS permission
    UNION ALL SELECT 1761400000000002142, '上架或下架参考卡', 2, 'heron:referenceCard:curate'
) actions
WHERE menu.menu_id = 1761400000000002140;
