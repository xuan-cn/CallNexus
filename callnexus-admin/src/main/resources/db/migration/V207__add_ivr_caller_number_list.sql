CREATE TABLE cc_ivr_caller_number_list (
    id BIGINT NOT NULL PRIMARY KEY,
    tenant_id VARCHAR(20) NOT NULL DEFAULT '000000',
    name VARCHAR(80) NOT NULL,
    caller_numbers TEXT NOT NULL,
    enabled TINYINT(1) NOT NULL DEFAULT 1,
    create_dept BIGINT NULL,
    create_by BIGINT NULL,
    create_time DATETIME NULL,
    update_by BIGINT NULL,
    update_time DATETIME NULL,
    KEY idx_ivr_caller_list_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO cc_ivr_caller_number_list (id, tenant_id, name, caller_numbers, enabled, create_time)
SELECT id, tenant_id, LEFT(CONCAT('AI: ', agent_name), 80), inbound_handoff_numbers, 1, CURRENT_TIMESTAMP
FROM cc_ai_agent
WHERE deleted = 0 AND inbound_handoff_numbers IS NOT NULL AND TRIM(inbound_handoff_numbers) <> '';
