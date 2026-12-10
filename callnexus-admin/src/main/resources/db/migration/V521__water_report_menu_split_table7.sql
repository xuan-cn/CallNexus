-- Split 统计报表 into 现网习惯 / 方案表7; add flow + agent; rename AI.

SET @g_stats = '2096700000000000020';
SET @g_legacy = '2096700000000000030';
SET @g_plan = '2096700000000000031';
SET @m_flow = '2096700000000000014';
SET @m_agent = '2096700000000000015';

-- directory: 现网习惯报表
INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @g_legacy, '\u5ba2\u670d\u4e1a\u52a1\u62a5\u8868', @g_stats, 1, 'legacy', 'ParentView', '',
       1, 0, 'M', '0', '0', '', 'list', 103, 1, SYSDATE(), NULL, NULL, 'customer ops sheets'
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @g_stats)
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @g_legacy);

-- directory: 方案统计报表
INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @g_plan, '\u8fd0\u8425\u5206\u6790\u62a5\u8868', @g_stats, 2, 'plan', 'ParentView', '',
       1, 0, 'M', '0', '0', '', 'chart', 103, 1, SYSDATE(), NULL, NULL, 'ops analytics reports'
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @g_stats)
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @g_plan);

-- move legacy four
UPDATE sys_menu SET parent_id = @g_legacy, path = 'traffic', order_num = 1
WHERE menu_id = '2096700000000000001';
UPDATE sys_menu SET parent_id = @g_legacy, path = 'detail', order_num = 2
WHERE menu_id = '2096700000000000002';
UPDATE sys_menu SET parent_id = @g_legacy, path = 'ticket', order_num = 3
WHERE menu_id = '2096700000000000003';
UPDATE sys_menu SET parent_id = @g_legacy, path = 'daily', order_num = 4
WHERE menu_id = '2096700000000000004';

-- move / add plan six
UPDATE sys_menu SET parent_id = @g_plan, path = 'ops', order_num = 1,
    menu_name = '\u8bdd\u52a1\u8fd0\u8425'
WHERE menu_id = '2096700000000000011';

UPDATE sys_menu SET parent_id = @g_plan, path = 'ai', order_num = 2,
    menu_name = 'AI\u6548\u80fd\u5206\u6790'
WHERE menu_id = '2096700000000000005';

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @m_flow, '\u5de5\u5355\u5206\u7c7b\u4e0e\u6d41\u8f6c', @g_plan, 3, 'flow', 'water-hotline/report/DetailView', '',
       1, 0, 'C', '0', '0', 'callcenter:water-hotline:flow', 'tree-table', 103, 1, SYSDATE(), NULL, NULL, 'table7 flow'
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @g_plan)
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @m_flow OR (parent_id = @g_plan AND path = 'flow'));

UPDATE sys_menu SET parent_id = @g_plan, path = 'sla', order_num = 4
WHERE menu_id = '2096700000000000012';
UPDATE sys_menu SET parent_id = @g_plan, path = 'topic', order_num = 5
WHERE menu_id = '2096700000000000013';

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @m_agent, '\u5750\u5e2d\u7ee9\u6548', @g_plan, 6, 'agent', 'water-hotline/report/DetailView', '',
       1, 0, 'C', '0', '0', 'callcenter:water-hotline:agent', 'peoples', 103, 1, SYSDATE(), NULL, NULL, 'table7 agent'
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @g_plan)
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @m_agent OR (parent_id = @g_plan AND path = 'agent'));

-- screen stays under 统计报表
UPDATE sys_menu SET parent_id = @g_stats, path = 'screen', order_num = 3
WHERE menu_id = '2096700000000000006';

INSERT IGNORE INTO sys_role_menu(role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
CROSS JOIN sys_menu m
WHERE r.role_key IN ('superadmin', 'admin')
  AND m.menu_id IN (@g_legacy, @g_plan, @m_flow, @m_agent);
