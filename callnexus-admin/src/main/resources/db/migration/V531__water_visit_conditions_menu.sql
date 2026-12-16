-- Independent menu: 分流条件 (shared pool + master AI switch)
-- ASCII-only SQL; Chinese via UNHEX.

SET @biz := (
  SELECT parent_id FROM sys_menu
  WHERE (
      component = 'callcenter/water-business-config/index'
      OR path = 'business-config'
      OR menu_id = '2099000000000000180'
    )
    AND menu_type = 'C'
  ORDER BY menu_id
  LIMIT 1
);
SET @biz := IFNULL(
  @biz,
  (SELECT menu_id FROM sys_menu WHERE menu_id = '2096700000000000021' LIMIT 1)
);
SET @biz := IFNULL(
  @biz,
  (SELECT menu_id FROM sys_menu WHERE parent_id = '0' AND path = 'water-manage' AND menu_type = 'M' LIMIT 1)
);

SET @cond_menu := '2099000000000000201';

INSERT INTO sys_menu (
  menu_id, menu_name, parent_id, order_num, path, component, query_param,
  is_frame, is_cache, menu_type, visible, status, perms, icon,
  create_dept, create_by, create_time, remark
)
SELECT
  @cond_menu,
  CONVERT(UNHEX('E58886E6B581E69DA1E4BBB6') USING utf8mb4),
  @biz,
  2,
  'visit-conditions',
  'callcenter/water-visit-conditions/index',
  '',
  1, 0, 'C', '0', '0',
  'callcenter:water:visit-conditions',
  'list',
  103, 1, SYSDATE(),
  'shared visit conditions pool with author attribution'
FROM DUAL
WHERE @biz IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @cond_menu);

UPDATE sys_menu
SET parent_id = IFNULL(@biz, parent_id),
    order_num = 2,
    path = 'visit-conditions',
    component = 'callcenter/water-visit-conditions/index',
    menu_type = 'C',
    visible = '0',
    status = '0',
    perms = 'callcenter:water:visit-conditions',
    icon = 'list',
    menu_name = CONVERT(UNHEX('E58886E6B581E69DA1E4BBB6') USING utf8mb4),
    remark = 'shared visit conditions pool with author attribution'
WHERE menu_id = @cond_menu;

UPDATE sys_menu
SET order_num = 1
WHERE parent_id = @biz
  AND (
    component = 'callcenter/water-business-config/index'
    OR path = 'business-config'
    OR menu_id = '2099000000000000180'
  );

UPDATE sys_menu
SET order_num = 3
WHERE parent_id = @biz
  AND (
    component = 'callcenter/water-integration/index'
    OR path = 'water-integration'
    OR menu_id = '2099000000000000172'
  );

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, @cond_menu
FROM sys_role_menu rm
INNER JOIN sys_menu m ON CAST(m.menu_id AS CHAR) = CAST(rm.menu_id AS CHAR)
WHERE (
    m.component = 'callcenter/water-business-config/index'
    OR m.perms = 'callcenter:water:biz-config'
    OR m.menu_id = '2099000000000000180'
  )
  AND NOT EXISTS (
    SELECT 1 FROM sys_role_menu x
    WHERE CAST(x.role_id AS CHAR) = CAST(rm.role_id AS CHAR)
      AND CAST(x.menu_id AS CHAR) = CAST(@cond_menu AS CHAR)
  );
