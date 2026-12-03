-- 回访列表菜单（侧栏由 sys_menu 控制；本脚本可重复执行）
-- 挂在「工单列表」同级父菜单下

SET @visit_parent_id = (
    SELECT parent_id FROM sys_menu
    WHERE component = 'callcenter/ticket/index' AND menu_type = 'C' AND parent_id <> 0
    ORDER BY menu_id
    LIMIT 1
);

SET @visit_parent_id = COALESCE(
    @visit_parent_id,
    (SELECT menu_id FROM sys_menu WHERE menu_name = '工单管理' AND menu_type = 'M' ORDER BY menu_id LIMIT 1)
);

SET @visit_menu_id = (SELECT COALESCE(MAX(menu_id), 0) + 1 FROM sys_menu);

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache,
    menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT
    @visit_menu_id,
    '回访列表',
    @visit_parent_id,
    15,
    'ticket-visit',
    'callcenter/ticket/visit/index',
    NULL,
    1,
    1,
    'C',
    '0',
    '0',
    'callcenter:ticket-visit:list',
    'phone',
    103,
    1,
    SYSDATE(),
    NULL,
    NULL,
    '工单回访列表与回访状态'
WHERE @visit_parent_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM sys_menu
      WHERE perms = 'callcenter:ticket-visit:list'
         OR (path = 'ticket-visit' AND component = 'callcenter/ticket/visit/index')
  );

-- 给已有「工单列表」权限的角色同步回访列表
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT source.role_id, target.menu_id
FROM sys_role_menu source
JOIN sys_menu old_menu
  ON old_menu.menu_id = source.menu_id
 AND (old_menu.component = 'callcenter/ticket/index' OR old_menu.perms LIKE 'callcenter:ticket:%')
JOIN sys_menu target
  ON target.perms = 'callcenter:ticket-visit:list';
