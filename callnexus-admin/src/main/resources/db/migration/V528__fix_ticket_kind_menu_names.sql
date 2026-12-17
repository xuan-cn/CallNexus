-- Repair ticket-kind menu Chinese names (if V527 was applied with wrong file encoding).
-- Match by path/component only; ASCII-only SQL.

SET @name_formal = CONVERT(UNHEX('E6ADA3E5BC8FE5B7A5E58D95') USING utf8mb4);
SET @name_simple = CONVERT(UNHEX('E7AE80E69893E5B7A5E58D95') USING utf8mb4);
SET @name_all = CONVERT(UNHEX('E585A8E983A8E5B7A5E58D95') USING utf8mb4);
SET @name_draft = CONVERT(UNHEX('E699BAE883BDE4BD93E88D89E7A8BF') USING utf8mb4);
SET @remark_formal = CONVERT(UNHEX('E6ADA3E5BC8FE5B7A5E58D95E58897E8A1A8E4B88EE58A9EE79086') USING utf8mb4);
SET @remark_simple = CONVERT(UNHEX('E7AE80E69893E5B7A5E58D95E58897E8A1A8EFBC88E590ABE58E86E58FB2E4BFA1E681AFE58F8DE9A688EFBC89') USING utf8mb4);
SET @remark_all = CONVERT(UNHEX('E585A8E983A8E5B7A5E58D95E59088E5B9B6E69FA5E79C8B') USING utf8mb4);
SET @remark_draft = CONVERT(UNHEX('E699BAE883BDE4BD93E5B7A5E58D95E88D89E7A8BFE5AEA1E6A0B8') USING utf8mb4);

UPDATE sys_menu
SET menu_name = @name_formal,
    query_param = '{"ticketKind":"formal"}',
    remark = @remark_formal
WHERE component = 'callcenter/ticket/index'
  AND path = 'ticket'
  AND menu_type = 'C';

UPDATE sys_menu
SET menu_name = @name_simple,
    query_param = '{"ticketKind":"simple"}',
    remark = @remark_simple
WHERE component = 'callcenter/ticket/index'
  AND path = 'ticket-simple'
  AND menu_type = 'C';

UPDATE sys_menu
SET menu_name = @name_all,
    query_param = '{"ticketKind":"ALL"}',
    remark = @remark_all
WHERE component = 'callcenter/ticket/index'
  AND path = 'ticket-all'
  AND menu_type = 'C';

UPDATE sys_menu
SET menu_name = @name_draft,
    query_param = '{"ticketKind":"aiDrafts"}',
    remark = @remark_draft
WHERE component = 'callcenter/ticket/index'
  AND path = 'ticket-ai-drafts'
  AND menu_type = 'C';
