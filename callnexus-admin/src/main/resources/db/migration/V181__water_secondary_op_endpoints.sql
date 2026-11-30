-- 供水对接：库内 endpoints_json 补齐催办/重发/终止/跟进（若尚缺）
-- 后端 WaterDefaults 与前端 DEFAULT_WATER_ENDPOINTS 已含这四项；此处保证已保存配置也能试调/启停

UPDATE cc_water_integration_config
SET endpoints_json = JSON_ARRAY_APPEND(
        endpoints_json,
        '$', CAST('{"key":"ticketUrge","name":"工单催办","enabled":true,"path":"/tickets/urge","direction":"平台→客户"}' AS JSON),
        '$', CAST('{"key":"ticketResend","name":"工单重发补充","enabled":true,"path":"/tickets/resend","direction":"平台→客户"}' AS JSON),
        '$', CAST('{"key":"ticketTerminate","name":"工单终止","enabled":true,"path":"/tickets/terminate","direction":"平台→客户"}' AS JSON),
        '$', CAST('{"key":"ticketFollow","name":"工单跟进/新诉求","enabled":true,"path":"/tickets/follow","direction":"平台→客户"}' AS JSON)
    ),
    update_time = NOW()
WHERE endpoints_json IS NOT NULL
  AND JSON_SEARCH(endpoints_json, 'one', 'ticketUrge', NULL, '$[*].key') IS NULL;

UPDATE cc_water_integration_config
SET endpoints_json = CAST(
        '[{"key":"accountByPhone","name":"手机号查户号","enabled":true,"path":"/account-by-phone","direction":"平台→客户"},{"key":"billing","name":"水费查询","enabled":true,"path":"/billing","direction":"平台→客户"},{"key":"outage","name":"停水信息","enabled":true,"path":"/outage","direction":"平台→客户"},{"key":"accountProfile","name":"用户基础信息","enabled":true,"path":"/account-profile","direction":"平台→客户"},{"key":"departments","name":"转办部门树","enabled":true,"path":"/departments","direction":"平台→客户"},{"key":"departmentSuggest","name":"转办部门建议","enabled":true,"path":"/departments/suggest","direction":"平台→客户"},{"key":"ticketPush","name":"二级工单推送","enabled":true,"path":"/tickets/push","direction":"平台→客户"},{"key":"ticketUrge","name":"工单催办","enabled":true,"path":"/tickets/urge","direction":"平台→客户"},{"key":"ticketResend","name":"工单重发补充","enabled":true,"path":"/tickets/resend","direction":"平台→客户"},{"key":"ticketTerminate","name":"工单终止","enabled":true,"path":"/tickets/terminate","direction":"平台→客户"},{"key":"ticketFollow","name":"工单跟进/新诉求","enabled":true,"path":"/tickets/follow","direction":"平台→客户"},{"key":"ticketCallback","name":"工单状态回调","enabled":true,"path":"/tickets/callback","direction":"客户→平台"},{"key":"ticketStatus","name":"工单状态查询","enabled":true,"path":"/tickets/status","direction":"平台→客户"}]'
        AS JSON
    ),
    update_time = NOW()
WHERE endpoints_json IS NULL
   OR endpoints_json = ''
   OR endpoints_json = '[]';
