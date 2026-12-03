SET @sample_parent_id = (
    SELECT parent_id FROM sys_menu
    WHERE component = 'callcenter/ticket/index' AND menu_type = 'C' AND parent_id <> 0
    ORDER BY menu_id LIMIT 1
);
SET @sample_menu_id = (SELECT COALESCE(MAX(menu_id), 0) + 1 FROM sys_menu);

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache,
    menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @sample_menu_id, '工单样本库', @sample_parent_id, 3, 'ticket-samples', 'callcenter/ticket-samples/index',
       '', 1, 0, 'C', '0', '0', 'callcenter:ticket-sample:manage', 'list', 103, 1, SYSDATE(), NULL, NULL, ''
WHERE @sample_parent_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:ticket-sample:manage');

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT source.role_id, target.menu_id
FROM sys_role_menu source
JOIN sys_menu old_menu ON old_menu.menu_id = source.menu_id AND old_menu.perms = 'callcenter:ticket-routing:manage'
JOIN sys_menu target ON target.perms = 'callcenter:ticket-sample:manage';

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT grant_row.role_id, target.parent_id
FROM sys_role_menu grant_row
JOIN sys_menu target ON target.menu_id = grant_row.menu_id AND target.perms = 'callcenter:ticket-sample:manage'
WHERE target.parent_id <> 0;
