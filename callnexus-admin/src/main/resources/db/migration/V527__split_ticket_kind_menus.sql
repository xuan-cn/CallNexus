-- Split ticket list tabs into independent sidebar menus.
-- ASCII-only SQL (Chinese via UNHEX) to avoid encoding corruption.
-- Same component callcenter/ticket/index; kind via query_param.ticketKind.

SET @ticket_menu_id = (
    SELECT menu_id FROM sys_menu
    WHERE component = 'callcenter/ticket/index' AND menu_type = 'C' AND parent_id <> 0
    ORDER BY menu_id
    LIMIT 1
);

SET @ticket_parent_id = (
    SELECT parent_id FROM sys_menu WHERE menu_id = @ticket_menu_id
);

SET @name_ticket_mgmt = CONVERT(UNHEX('E5B7A5E58D95E7AEA1E79086') USING utf8mb4);
SET @name_biz_ops = CONVERT(UNHEX('E4B89AE58AA1E8BF90E890A5') USING utf8mb4);

SET @ticket_parent_id = COALESCE(
    @ticket_parent_id,
    (SELECT menu_id FROM sys_menu WHERE menu_name = @name_ticket_mgmt AND menu_type = 'M' ORDER BY menu_id LIMIT 1),
    (SELECT menu_id FROM sys_menu WHERE menu_name = @name_biz_ops AND menu_type = 'M' ORDER BY menu_id LIMIT 1)
);

-- menu names / remarks (utf8)
SET @name_formal = CONVERT(UNHEX('E6ADA3E5BC8FE5B7A5E58D95') USING utf8mb4);
SET @name_simple = CONVERT(UNHEX('E7AE80E69893E5B7A5E58D95') USING utf8mb4);
SET @name_all = CONVERT(UNHEX('E585A8E983A8E5B7A5E58D95') USING utf8mb4);
SET @name_draft = CONVERT(UNHEX('E699BAE883BDE4BD93E88D89E7A8BF') USING utf8mb4);
SET @remark_formal = CONVERT(UNHEX('E6ADA3E5BC8FE5B7A5E58D95E58897E8A1A8E4B88EE58A9EE79086') USING utf8mb4);
SET @remark_simple = CONVERT(UNHEX('E7AE80E69893E5B7A5E58D95E58897E8A1A8EFBC88E590ABE58E86E58FB2E4BFA1E681AFE58F8DE9A688EFBC89') USING utf8mb4);
SET @remark_all = CONVERT(UNHEX('E585A8E983A8E5B7A5E58D95E59088E5B9B6E69FA5E79C8B') USING utf8mb4);
SET @remark_draft = CONVERT(UNHEX('E699BAE883BDE4BD93E5B7A5E58D95E88D89E7A8BFE5AEA1E6A0B8') USING utf8mb4);

-- 1) Rename existing ticket menu -> formal tickets
UPDATE sys_menu
SET menu_name = @name_formal,
    path = 'ticket',
    component = 'callcenter/ticket/index',
    query_param = '{"ticketKind":"formal"}',
    order_num = 1,
    remark = @remark_formal
WHERE menu_id = @ticket_menu_id;

-- 2) simple tickets
SET @simple_menu_id = (SELECT COALESCE(MAX(menu_id), 0) + 1 FROM sys_menu);
INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache,
    menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT
    @simple_menu_id,
    @name_simple,
    @ticket_parent_id,
    2,
    'ticket-simple',
    'callcenter/ticket/index',
    '{"ticketKind":"simple"}',
    1,
    0,
    'C',
    '0',
    '0',
    COALESCE((SELECT NULLIF(perms, '') FROM sys_menu WHERE menu_id = @ticket_menu_id), ''),
    'documentation',
    103,
    1,
    SYSDATE(),
    NULL,
    NULL,
    @remark_simple
WHERE @ticket_parent_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM sys_menu
      WHERE path = 'ticket-simple' AND component = 'callcenter/ticket/index'
  );

-- 3) all tickets
SET @all_menu_id = (SELECT COALESCE(MAX(menu_id), 0) + 1 FROM sys_menu);
INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache,
    menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT
    @all_menu_id,
    @name_all,
    @ticket_parent_id,
    3,
    'ticket-all',
    'callcenter/ticket/index',
    '{"ticketKind":"ALL"}',
    1,
    0,
    'C',
    '0',
    '0',
    COALESCE((SELECT NULLIF(perms, '') FROM sys_menu WHERE menu_id = @ticket_menu_id), ''),
    'list',
    103,
    1,
    SYSDATE(),
    NULL,
    NULL,
    @remark_all
WHERE @ticket_parent_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM sys_menu
      WHERE path = 'ticket-all' AND component = 'callcenter/ticket/index'
  );

-- 4) AI ticket drafts
SET @draft_menu_id = (SELECT COALESCE(MAX(menu_id), 0) + 1 FROM sys_menu);
INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache,
    menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT
    @draft_menu_id,
    @name_draft,
    @ticket_parent_id,
    4,
    'ticket-ai-drafts',
    'callcenter/ticket/index',
    '{"ticketKind":"aiDrafts"}',
    1,
    0,
    'C',
    '0',
    '0',
    'callcenter:ai-ticket-draft:list',
    'message',
    103,
    1,
    SYSDATE(),
    NULL,
    NULL,
    @remark_draft
WHERE @ticket_parent_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM sys_menu
      WHERE path = 'ticket-ai-drafts' AND component = 'callcenter/ticket/index'
  );

-- Grant new list menus to roles that already have the original ticket page
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT source.role_id, target.menu_id
FROM sys_role_menu source
JOIN sys_menu old_menu ON old_menu.menu_id = source.menu_id
JOIN sys_menu target ON target.path IN ('ticket-simple', 'ticket-all')
                    AND target.component = 'callcenter/ticket/index'
WHERE @ticket_menu_id IS NOT NULL
  AND (old_menu.menu_id = @ticket_menu_id
       OR old_menu.component = 'callcenter/ticket/index'
       OR old_menu.perms LIKE 'callcenter:ticket:%');

-- Grant AI drafts menu to roles that can list AI drafts
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT source.role_id, target.menu_id
FROM sys_role_menu source
JOIN sys_menu old_menu ON old_menu.menu_id = source.menu_id
JOIN sys_menu target ON target.path = 'ticket-ai-drafts'
                    AND target.component = 'callcenter/ticket/index'
WHERE old_menu.perms LIKE 'callcenter:ai-ticket-draft:%'
   OR old_menu.menu_id = @ticket_menu_id;
