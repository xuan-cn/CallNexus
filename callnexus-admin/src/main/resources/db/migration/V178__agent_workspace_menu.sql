-- 来电坐席工作台菜单 + 授权给操作员

SET @ws_menu = 2096700000000000102;
SET @op_role = COALESCE(
    (SELECT role_id FROM sys_role WHERE role_key = 'operator' LIMIT 1),
    2096700000000000100
);

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, remark
)
SELECT @ws_menu, '坐席工作台', '0', 2, 'agent-workspace', 'callcenter/agent-workspace/index', '',
       1, 1, 'C', '0', '0', 'callcenter:agent-workspace:view', 'phone',
       103, 1, SYSDATE(), '来电弹屏 / 坐席受理'
WHERE NOT EXISTS (
    SELECT 1 FROM sys_menu
    WHERE menu_id = @ws_menu
       OR component = 'callcenter/agent-workspace/index'
       OR (parent_id = '0' AND path = 'agent-workspace')
);

SET @ws_menu = COALESCE(
    (SELECT menu_id FROM sys_menu WHERE menu_id = 2096700000000000102 LIMIT 1),
    (SELECT menu_id FROM sys_menu WHERE component = 'callcenter/agent-workspace/index' LIMIT 1)
);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.role_id, @ws_menu
FROM sys_role r
WHERE r.role_key IN ('operator', 'superadmin', 'admin', 'gly', 'gly1')
  AND @ws_menu IS NOT NULL;
