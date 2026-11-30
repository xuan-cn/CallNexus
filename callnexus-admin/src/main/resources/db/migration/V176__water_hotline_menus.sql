-- 供水热线菜单

SET @wh_root = '2096700000000000000';
SET @wh_traffic = '2096700000000000001';
SET @wh_detail = '2096700000000000002';
SET @wh_ticket = '2096700000000000003';
SET @wh_daily = '2096700000000000004';
SET @wh_ai = '2096700000000000005';
SET @wh_screen = '2096700000000000006';

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @wh_root, '供水热线', '0', 12, 'water-hotline', NULL, '',
       1, 0, 'M', '0', '0', '', 'phone', 103, 1, SYSDATE(), NULL, NULL, '西宁供水热线报表与大屏'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @wh_root OR (parent_id = '0' AND path = 'water-hotline' AND menu_type = 'M'));

SET @wh_root = COALESCE(
    (SELECT menu_id FROM sys_menu WHERE menu_id = '2096700000000000000' LIMIT 1),
    (SELECT menu_id FROM sys_menu WHERE parent_id = '0' AND path = 'water-hotline' AND menu_type = 'M' LIMIT 1)
);

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @wh_traffic, '话务量一览', @wh_root, 1, 'report/traffic', 'water-hotline/report/DetailView', '',
       1, 0, 'C', '0', '0', 'callcenter:water-hotline:traffic', 'chart', 103, 1, SYSDATE(), NULL, NULL, '话务量统计一览'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @wh_traffic OR (parent_id = @wh_root AND path = 'report/traffic'));

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @wh_detail, '办理事项详单', @wh_root, 2, 'report/detail', 'water-hotline/report/DetailView', '',
       1, 0, 'C', '0', '0', 'callcenter:water-hotline:detail', 'table', 103, 1, SYSDATE(), NULL, NULL, '办理事项详单'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @wh_detail OR (parent_id = @wh_root AND path = 'report/detail'));

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @wh_ticket, '交办事项一览', @wh_root, 3, 'report/ticket', 'water-hotline/report/DetailView', '',
       1, 0, 'C', '0', '0', 'callcenter:water-hotline:ticket', 'form', 103, 1, SYSDATE(), NULL, NULL, '交办事项一览'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @wh_ticket OR (parent_id = @wh_root AND path = 'report/ticket'));

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @wh_daily, '客服日报', @wh_root, 4, 'report/daily', 'water-hotline/report/DetailView', '',
       1, 0, 'C', '0', '0', 'callcenter:water-hotline:daily', 'time', 103, 1, SYSDATE(), NULL, NULL, '客服日报'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @wh_daily OR (parent_id = @wh_root AND path = 'report/daily'));

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @wh_ai, '智能客服概况', @wh_root, 5, 'report/ai', 'water-hotline/report/DetailView', '',
       1, 0, 'C', '0', '0', 'callcenter:water-hotline:ai', 'guide', 103, 1, SYSDATE(), NULL, NULL, '智能客服概况'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @wh_ai OR (parent_id = @wh_root AND path = 'report/ai'));

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @wh_screen, '热线数据大屏', @wh_root, 6, 'screen', 'screen/ScreenLaunch', '{"screenPath":"/water-hotline-screen"}',
       1, 1, 'C', '0', '0', 'callcenter:water-hotline:screen', 'monitor', 103, 1, SYSDATE(), NULL, NULL, '客服热线数据大屏'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @wh_screen OR (parent_id = @wh_root AND path = 'screen'));

-- 授权给超级管理员 / 管理员
INSERT IGNORE INTO sys_role_menu(role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
CROSS JOIN sys_menu m
WHERE r.role_key IN ('superadmin', 'admin')
  AND (
    m.menu_id = @wh_root
    OR m.parent_id = @wh_root
    OR m.perms LIKE 'callcenter:water-hotline:%'
  );
