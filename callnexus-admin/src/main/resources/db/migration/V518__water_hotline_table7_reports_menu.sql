-- Add Table-7 aligned report menus under water-hotline.

SET @wh_root = COALESCE(
    (SELECT menu_id FROM sys_menu WHERE menu_id = '2096700000000000000' LIMIT 1),
    (SELECT menu_id FROM sys_menu WHERE parent_id = '0' AND path = 'water-hotline' AND menu_type = 'M' LIMIT 1)
);

SET @wh_ops = '2096700000000000011';
SET @wh_sla = '2096700000000000012';
SET @wh_topic = '2096700000000000013';

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @wh_ops, '话务运营', @wh_root, 2, 'report/ops', 'water-hotline/report/DetailView', '',
       1, 0, 'C', '0', '0', 'callcenter:water-hotline:ops', 'chart', 103, 1, SYSDATE(), NULL, NULL, '表7话务运营日报/月报'
WHERE @wh_root IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @wh_ops OR (parent_id = @wh_root AND path = 'report/ops'));

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @wh_sla, '处置时效与回访', @wh_root, 5, 'report/sla', 'water-hotline/report/DetailView', '',
       1, 0, 'C', '0', '0', 'callcenter:water-hotline:sla', 'time', 103, 1, SYSDATE(), NULL, NULL, '表7处置时效与回访'
WHERE @wh_root IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @wh_sla OR (parent_id = @wh_root AND path = 'report/sla'));

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @wh_topic, '业务专题', @wh_root, 6, 'report/topic', 'water-hotline/report/DetailView', '',
       1, 0, 'C', '0', '0', 'callcenter:water-hotline:topic', 'list', 103, 1, SYSDATE(), NULL, NULL, '表7业务专题（水费/停水）'
WHERE @wh_root IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @wh_topic OR (parent_id = @wh_root AND path = 'report/topic'));

INSERT IGNORE INTO sys_role_menu(role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
CROSS JOIN sys_menu m
WHERE r.role_key IN ('superadmin', 'admin')
  AND m.menu_id IN (@wh_ops, @wh_sla, @wh_topic);
