-- revenue platform endpoints
UPDATE cc_water_integration_config
SET mode = 'REAL',
    platforms_json = JSON_ARRAY(
        JSON_OBJECT(
            'code', 'P1',
            'name', '营收系统',
            'enabled', TRUE,
            'baseUrl', 'http://192.168.0.6:15687/revenue/api',
            'timeoutMs', 8000,
            'authType', 'PASSWORD_LOGIN',
            'authSecret', '',
            'username', 'test',
            'password', 'test',
            'tokenUrl', '/login',
            'remark', 'POST /login; userInfo/pay/bill/waterBill'
        ),
        JSON_OBJECT(
            'code', 'P2',
            'name', '平台二',
            'enabled', TRUE,
            'baseUrl', '',
            'timeoutMs', 8000,
            'authType', 'API_KEY',
            'authSecret', '',
            'username', '',
            'password', '',
            'tokenUrl', '',
            'remark', ''
        ),
        JSON_OBJECT(
            'code', 'P3',
            'name', '平台三',
            'enabled', TRUE,
            'baseUrl', '',
            'timeoutMs', 8000,
            'authType', 'BEARER',
            'authSecret', '',
            'username', '',
            'password', '',
            'tokenUrl', '',
            'remark', ''
        )
    ),
    endpoints_json = JSON_ARRAY(
        JSON_OBJECT('key', 'accountByPhone', 'name', '手机号查户号', 'enabled', TRUE, 'path', '/account-by-phone', 'direction', '平台→客户', 'platformCode', NULL),
        JSON_OBJECT('key', 'accountProfile', 'name', '用户基础信息', 'enabled', TRUE, 'path', '/userInfo', 'direction', '平台→客户', 'platformCode', 'P1'),
        JSON_OBJECT('key', 'billing', 'name', '欠费信息', 'enabled', TRUE, 'path', '/bill', 'direction', '平台→客户', 'platformCode', 'P1'),
        JSON_OBJECT('key', 'pay', 'name', '缴费记录', 'enabled', TRUE, 'path', '/pay', 'direction', '平台→客户', 'platformCode', 'P1'),
        JSON_OBJECT('key', 'waterBill', 'name', '用水信息', 'enabled', TRUE, 'path', '/waterBill', 'direction', '平台→客户', 'platformCode', 'P1'),
        JSON_OBJECT('key', 'outage', 'name', '停水信息', 'enabled', TRUE, 'path', '/outage', 'direction', '平台→客户', 'platformCode', NULL),
        JSON_OBJECT('key', 'outageMap', 'name', '计划停水地图', 'enabled', TRUE, 'path', '', 'direction', '二级天地图入口', 'platformCode', NULL),
        JSON_OBJECT('key', 'departments', 'name', '转办部门树', 'enabled', TRUE, 'path', '/departments', 'direction', '平台→客户', 'platformCode', NULL),
        JSON_OBJECT('key', 'departmentSuggest', 'name', '转办部门建议', 'enabled', TRUE, 'path', '/departments/suggest', 'direction', '平台→客户', 'platformCode', NULL),
        JSON_OBJECT('key', 'ticketPush', 'name', '二级工单推送', 'enabled', TRUE, 'path', '/tickets/push', 'direction', '平台→客户', 'platformCode', NULL),
        JSON_OBJECT('key', 'ticketUrge', 'name', '工单催办', 'enabled', TRUE, 'path', '/tickets/urge', 'direction', '平台→客户', 'platformCode', NULL),
        JSON_OBJECT('key', 'ticketResend', 'name', '工单重发补充', 'enabled', TRUE, 'path', '/tickets/resend', 'direction', '平台→客户', 'platformCode', NULL),
        JSON_OBJECT('key', 'ticketTerminate', 'name', '工单终止', 'enabled', TRUE, 'path', '/tickets/terminate', 'direction', '平台→客户', 'platformCode', NULL),
        JSON_OBJECT('key', 'ticketFollow', 'name', '工单跟进/新诉求', 'enabled', TRUE, 'path', '/tickets/follow', 'direction', '平台→客户', 'platformCode', NULL),
        JSON_OBJECT('key', 'ticketCallback', 'name', '工单状态回调', 'enabled', TRUE, 'path', '/tickets/callback', 'direction', '客户→平台', 'platformCode', NULL),
        JSON_OBJECT('key', 'ticketStatus', 'name', '工单状态查询', 'enabled', TRUE, 'path', '/tickets/status', 'direction', '平台→客户', 'platformCode', NULL)
    )
WHERE id IS NOT NULL;
