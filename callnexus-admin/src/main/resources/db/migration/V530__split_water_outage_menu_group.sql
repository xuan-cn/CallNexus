-- Split water-outage menus out of business-manage into top-level group.
-- Use a dedicated menu_id to avoid colliding with existing report groups.

SET @biz := (
  SELECT parent_id FROM sys_menu
  WHERE component = 'callcenter/water-outage/index' AND menu_type = 'C'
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

SET @outage_group := '2099000000000000200';

INSERT INTO sys_menu (
  menu_id, menu_name, parent_id, order_num, path, component, query_param,
  is_frame, is_cache, menu_type, visible, status, perms, icon,
  create_dept, create_by, create_time, remark
)
SELECT
  @outage_group,
  CONVERT(UNHEX('E5819CE6B0B4E4B89AE58AA1') USING utf8mb4),
  '0',
  12,
  'water-outage-biz',
  NULL,
  '',
  1, 0, 'M', '0', '0', '',
  'guide',
  103, 1, SYSDATE(),
  CONVERT(UNHEX('E5819CE6B0B4E7AEA1E79086E4B88EE6ACA0E8B4B9E5819CE6B0B4E5908DE58D95') USING utf8mb4)
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @outage_group);

UPDATE sys_menu
SET parent_id = '0',
    order_num = 12,
    path = 'water-outage-biz',
    component = NULL,
    menu_type = 'M',
    visible = '0',
    status = '0',
    icon = 'guide',
    menu_name = CONVERT(UNHEX('E5819CE6B0B4E4B89AE58AA1') USING utf8mb4)
WHERE menu_id = @outage_group;

UPDATE sys_menu
SET order_num = 13
WHERE menu_id = @biz
   OR (parent_id = '0' AND path = 'water-manage' AND menu_type = 'M');

UPDATE sys_menu
SET order_num = 11
WHERE menu_id = '2096700000000000020'
   OR (parent_id = '0' AND path = 'water-report' AND menu_type = 'M');

UPDATE sys_menu
SET parent_id = @outage_group,
    path = 'water-outage',
    order_num = 1
WHERE component = 'callcenter/water-outage/index' AND menu_type = 'C';

UPDATE sys_menu
SET parent_id = @outage_group,
    path = 'water-arrears-outage',
    order_num = 2
WHERE component = 'callcenter/water-arrears-outage/index' AND menu_type = 'C';

UPDATE sys_menu
SET order_num = 1
WHERE parent_id = @biz
  AND (
    component = 'callcenter/water-business-config/index'
    OR path = 'business-config'
    OR menu_id = '2099000000000000180'
  );

UPDATE sys_menu
SET order_num = 2
WHERE parent_id = @biz
  AND (
    component = 'callcenter/water-integration/index'
    OR path = 'water-integration'
    OR menu_id = '2099000000000000172'
  );

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, @outage_group
FROM sys_role_menu rm
INNER JOIN sys_menu m ON CAST(m.menu_id AS CHAR) = CAST(rm.menu_id AS CHAR)
WHERE m.component IN (
    'callcenter/water-outage/index',
    'callcenter/water-arrears-outage/index'
  )
  AND NOT EXISTS (
    SELECT 1 FROM sys_role_menu x
    WHERE CAST(x.role_id AS CHAR) = CAST(rm.role_id AS CHAR)
      AND CAST(x.menu_id AS CHAR) = CAST(@outage_group AS CHAR)
  );
