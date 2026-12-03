CREATE TABLE cc_ticket_routing_department (
    tenant_id VARCHAR(20) NOT NULL,
    department_code VARCHAR(64) NOT NULL,
    department_name VARCHAR(128) NOT NULL,
    enabled TINYINT NOT NULL DEFAULT 1,
    topics VARCHAR(1000) NOT NULL DEFAULT '',
    region VARCHAR(128) NOT NULL DEFAULT '',
    guidance VARCHAR(2000) NOT NULL DEFAULT '',
    PRIMARY KEY (tenant_id, department_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE cc_ticket_routing_policy (
    tenant_id VARCHAR(20) NOT NULL,
    template_id BIGINT NOT NULL,
    enabled TINYINT NOT NULL DEFAULT 0,
    topic_field VARCHAR(64) NOT NULL,
    region_field VARCHAR(64) NOT NULL DEFAULT '',
    enabled_since DATETIME(3) NOT NULL,
    PRIMARY KEY (tenant_id, template_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE cc_ticket_routing_result (
    tenant_id VARCHAR(20) NOT NULL,
    ticket_id BIGINT NOT NULL,
    recommended_code VARCHAR(64) NULL,
    candidates_json JSON NOT NULL,
    reason VARCHAR(255) NOT NULL,
    confirmed_code VARCHAR(64) NULL,
    confirmed_name VARCHAR(128) NULL,
    confirmed_by BIGINT NULL,
    confirmed_at DATETIME(3) NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (tenant_id, ticket_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @routing_ticket_menu = COALESCE(
    (SELECT menu_id FROM sys_menu WHERE component = 'callcenter/ticket/index' AND menu_type = 'C' LIMIT 1),
    (SELECT menu_id FROM sys_menu WHERE path = 'ticket' AND menu_type = 'C' LIMIT 1)
);
SET @routing_menu_id = (SELECT MAX(menu_id) + 1 FROM sys_menu);
INSERT INTO sys_menu
SELECT @routing_menu_id, '工单转派配置', @routing_ticket_menu, '22', '', '', '', 1, 0, 'F', '0', '0',
       'callcenter:ticket-routing:manage', '#', 103, 1, SYSDATE(), NULL, NULL, ''
WHERE @routing_ticket_menu IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:ticket-routing:manage');
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT source.role_id, target.menu_id FROM sys_role_menu source
JOIN sys_menu target ON target.perms = 'callcenter:ticket-routing:manage'
WHERE source.menu_id IN (SELECT menu_id FROM sys_menu WHERE perms = 'callcenter:ticket-urgency:manage');
