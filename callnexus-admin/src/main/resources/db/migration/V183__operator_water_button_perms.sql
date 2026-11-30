-- 操作员按 perms 补授供水业务按钮（不依赖写死 menu_id）
-- 覆盖：查户/账单等 query、二级推送/二次操作 dispatch

SET @op_role = COALESCE(
    (SELECT role_id FROM sys_role WHERE role_key = 'operator' LIMIT 1),
    2096700000000000100
);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT @op_role, m.menu_id
FROM sys_menu m
WHERE @op_role IS NOT NULL
  AND m.perms IN (
    'callcenter:water:query',
    'callcenter:water:dispatch'
  )
  AND m.status = '0';

-- 坐席工作台若尚未绑定操作员，一并补上
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT @op_role, m.menu_id
FROM sys_menu m
WHERE @op_role IS NOT NULL
  AND (
    m.component = 'callcenter/agent-workspace/index'
    OR (m.parent_id = '0' AND m.path = 'agent-workspace')
  )
  AND m.status = '0';
