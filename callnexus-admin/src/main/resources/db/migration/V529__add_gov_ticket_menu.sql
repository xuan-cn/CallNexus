-- Add government ticket list menu (callSource=GOV group filter).
-- ASCII-only SQL (Chinese via UNHEX).

SET @ticket_parent_id = (
    SELECT parent_id FROM sys_menu
    WHERE component = 'callcenter/ticket/index' AND menu_type = 'C' AND parent_id <> 0
    ORDER BY menu_id
    LIMIT 1
);

SET @name_gov = CONVERT(UNHEX('E694BFE5BA9CE5B7A5E58D95') USING utf8mb4);
SET @remark_gov = CONVERT(UNHEX('E694BFE5BA9CE7B1BBE69DA5E6BA90E5B7A5E58D95EFBC883132333435202F20E5B882E694BFE5BA9CE7AD89EFBC89') USING utf8mb4);

SET @gov_menu_id = (SELECT COALESCE(MAX(menu_id), 0) + 1 FROM sys_menu);
INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache,
    menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT
    @gov_menu_id,
    @name_gov,
    @ticket_parent_id,
    5,
    'ticket-gov',
    'callcenter/ticket/index',
    '{"ticketKind":"ALL","callSource":"GOV"}',
    1,
    0,
    'C',
    '0',
    '0',
    COALESCE((SELECT NULLIF(perms, '') FROM sys_menu WHERE component = 'callcenter/ticket/index' AND path = 'ticket' LIMIT 1), ''),
    'peoples',
    103,
    1,
    SYSDATE(),
    NULL,
    NULL,
    @remark_gov
WHERE @ticket_parent_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM sys_menu
      WHERE path = 'ticket-gov' AND component = 'callcenter/ticket/index'
  );

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT source.role_id, target.menu_id
FROM sys_role_menu source
JOIN sys_menu old_menu ON old_menu.menu_id = source.menu_id
JOIN sys_menu target ON target.path = 'ticket-gov' AND target.component = 'callcenter/ticket/index'
WHERE old_menu.component = 'callcenter/ticket/index'
   OR old_menu.perms LIKE 'callcenter:ticket:%';

-- Keep names correct if menu already inserted with bad encoding
UPDATE sys_menu
SET menu_name = @name_gov,
    query_param = '{"ticketKind":"ALL","callSource":"GOV"}',
    remark = @remark_gov,
    order_num = 5
WHERE component = 'callcenter/ticket/index'
  AND path = 'ticket-gov'
  AND menu_type = 'C';
