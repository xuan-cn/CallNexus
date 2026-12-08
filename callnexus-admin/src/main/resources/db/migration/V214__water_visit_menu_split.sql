-- Split visit routing menu from water integration. ASCII-only SQL.
SET @wh_root := (
  SELECT menu_id FROM sys_menu
  WHERE path = 'water-hotline' AND menu_type = 'M'
  ORDER BY parent_id ASC
  LIMIT 1
);

UPDATE sys_menu
SET menu_name = CONVERT(UNHEX('E59B9EE8AEBFE58886E6B581') USING utf8mb4),
    remark = 'formal visit routing and simple callback config',
    order_num = 20,
    visible = '0',
    status = '0',
    parent_id = IFNULL(@wh_root, parent_id)
WHERE perms = 'callcenter:water:biz-config'
   OR component = 'callcenter/water-business-config/index';

UPDATE sys_menu
SET menu_name = CONVERT(UNHEX('E4BE9BE6B0B4E5AFB9E68EA5') USING utf8mb4),
    parent_id = IFNULL(@wh_root, parent_id),
    order_num = 21,
    path = 'water-integration',
    component = 'callcenter/water-integration/index',
    visible = '0',
    status = '0'
WHERE perms = 'callcenter:water:view'
   OR component = 'callcenter/water-integration/index';
