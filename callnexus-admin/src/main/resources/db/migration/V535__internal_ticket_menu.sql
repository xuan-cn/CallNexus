-- Internal ticket list menu (handlePath=INTERNAL).
-- ASCII-only SQL (Chinese via UNHEX).

SET @ticket_parent_id = (
    SELECT parent_id FROM sys_menu
    WHERE component = 'callcenter/ticket/index' AND menu_type = 'C' AND parent_id <> 0
    ORDER BY menu_id
    LIMIT 1
);

SET @name_internal = CONVERT(UNHEX('E58685E983A8E5B7A5E58D95') USING utf8mb4);
SET @remark_internal = CONVERT(UNHEX('E69CACE7B3BBE7BB9FE58685E983A8E8BDACE58A9EE5B7A5E58D95EFBC88E68C89E8BDACE58A9EE983A8E997AEE58FAFE8A781EFBC89') USING utf8mb4);

SET @internal_menu_id = (SELECT COALESCE(MAX(menu_id), 0) + 1 FROM sys_menu);
INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache,
    menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT
    @internal_menu_id,
    @name_internal,
    @ticket_parent_id,
    4,
    'ticket-internal',
    'callcenter/ticket/index',
    '{"ticketKind":"formal","handlePath":"INTERNAL"}',
    1,
    0,
    'C',
    '0',
    '0',
    COALESCE((SELECT NULLIF(perms, '') FROM sys_menu WHERE component = 'callcenter/ticket/index' AND path = 'ticket' LIMIT 1), ''),
    'tree',
    103,
    1,
    SYSDATE(),
    NULL,
    NULL,
    @remark_internal
WHERE @ticket_parent_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM sys_menu
      WHERE path = 'ticket-internal' AND component = 'callcenter/ticket/index'
  );

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT source.role_id, target.menu_id
FROM sys_role_menu source
JOIN sys_menu old_menu ON old_menu.menu_id = source.menu_id
JOIN sys_menu target ON target.path = 'ticket-internal' AND target.component = 'callcenter/ticket/index'
WHERE old_menu.component = 'callcenter/ticket/index'
   OR old_menu.perms LIKE 'callcenter:ticket:%';

UPDATE sys_menu
SET menu_name = @name_internal,
    query_param = '{"ticketKind":"formal","handlePath":"INTERNAL"}',
    remark = @remark_internal,
    order_num = 4,
    visible = '0',
    status = '0'
WHERE component = 'callcenter/ticket/index'
  AND path = 'ticket-internal'
  AND menu_type = 'C';
