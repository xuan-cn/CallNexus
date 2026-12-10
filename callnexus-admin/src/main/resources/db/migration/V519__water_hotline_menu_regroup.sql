-- Regroup water-hotline menus: stats reports vs business management.
-- Applied manually on callhub-xngsj; keep for other envs.

SET @wh_root = COALESCE(
    (SELECT menu_id FROM sys_menu WHERE menu_id = '2096700000000000000' LIMIT 1),
    (SELECT menu_id FROM sys_menu WHERE parent_id = '0' AND path = 'water-hotline' AND menu_type = 'M' LIMIT 1)
);
SET @g_stats = '2096700000000000020';
SET @g_biz = '2096700000000000021';

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @g_stats, '\u7edf\u8ba1\u62a5\u8868', @wh_root, 1, 'report', 'ParentView', '',
       1, 0, 'M', '0', '0', '', 'chart', 103, 1, SYSDATE(), NULL, NULL, 'water-hotline stats group'
WHERE @wh_root IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @g_stats);

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @g_biz, '\u4e1a\u52a1\u7ba1\u7406', @wh_root, 2, 'manage', 'ParentView', '',
       1, 0, 'M', '0', '0', '', 'tool', 103, 1, SYSDATE(), NULL, NULL, 'water-hotline biz group'
WHERE @wh_root IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @g_biz);

UPDATE sys_menu SET parent_id = @g_stats, path = 'traffic', order_num = 1 WHERE menu_id = '2096700000000000001';
UPDATE sys_menu SET parent_id = @g_stats, path = 'ops', order_num = 2 WHERE menu_id = '2096700000000000011';
UPDATE sys_menu SET parent_id = @g_stats, path = 'detail', order_num = 3 WHERE menu_id = '2096700000000000002';
UPDATE sys_menu SET parent_id = @g_stats, path = 'ticket', order_num = 4 WHERE menu_id = '2096700000000000003';
UPDATE sys_menu SET parent_id = @g_stats, path = 'sla', order_num = 5 WHERE menu_id = '2096700000000000012';
UPDATE sys_menu SET parent_id = @g_stats, path = 'topic', order_num = 6 WHERE menu_id = '2096700000000000013';
UPDATE sys_menu SET parent_id = @g_stats, path = 'daily', order_num = 7 WHERE menu_id = '2096700000000000004';
UPDATE sys_menu SET parent_id = @g_stats, path = 'ai', order_num = 8 WHERE menu_id = '2096700000000000005';
UPDATE sys_menu SET parent_id = @g_stats, path = 'screen', order_num = 9 WHERE menu_id = '2096700000000000006';

UPDATE sys_menu SET parent_id = @g_biz, path = 'water-outage', order_num = 1 WHERE menu_id = '2099000000000000183';
UPDATE sys_menu SET parent_id = @g_biz, path = 'business-config', order_num = 2 WHERE menu_id = '2099000000000000180';
UPDATE sys_menu SET parent_id = @g_biz, path = 'water-integration', order_num = 3 WHERE menu_id = '2099000000000000172';
