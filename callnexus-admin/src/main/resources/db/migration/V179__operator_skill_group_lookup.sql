-- 操作员客户列表挂载会调用技能组下拉（callcenter:skill-group:list），
-- 不授予「呼入呼出组」管理页，只补隐藏按钮权限。

SET @sg_lookup = 2096700000000000103;
SET @op_role = COALESCE(
    (SELECT role_id FROM sys_role WHERE role_key = 'operator' LIMIT 1),
    2096700000000000100
);

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, remark
)
SELECT @sg_lookup, '技能组下拉', 9004, 8, '', '', '',
       1, 0, 'F', '1', '0', 'callcenter:skill-group:list', '#',
       103, 1, SYSDATE(), '客户/工单页技能组下拉，不开放技能组管理菜单'
WHERE NOT EXISTS (
    SELECT 1 FROM sys_menu
    WHERE menu_id = @sg_lookup
       OR (parent_id = 9004 AND perms = 'callcenter:skill-group:list' AND menu_type = 'F')
);

SET @sg_lookup = COALESCE(
    (SELECT menu_id FROM sys_menu WHERE menu_id = 2096700000000000103 LIMIT 1),
    (SELECT menu_id FROM sys_menu WHERE parent_id = 9004 AND perms = 'callcenter:skill-group:list' AND menu_type = 'F' LIMIT 1)
);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT @op_role, @sg_lookup
WHERE @op_role IS NOT NULL AND @sg_lookup IS NOT NULL;

-- 查询详情接口用 query，一并授予（仍不开放管理页）
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT @op_role, 9131
WHERE @op_role IS NOT NULL
  AND EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 9131);
