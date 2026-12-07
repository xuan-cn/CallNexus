zxsCREATE TABLE IF NOT EXISTS cc_ai_agent_business_capability (
    ai_agent_id BIGINT NOT NULL,
    tenant_id VARCHAR(20) NOT NULL DEFAULT '000000',
    workflow_version_id BIGINT NOT NULL,
    workflow_id BIGINT NOT NULL,
    capability_name VARCHAR(120) NOT NULL,
    trigger_guidance VARCHAR(2000) NOT NULL,
    input_guidance VARCHAR(2000) NOT NULL DEFAULT '',
    fallback_action VARCHAR(32) NOT NULL DEFAULT 'RETURN_TO_DIALOGUE',
    enabled TINYINT(1) NOT NULL DEFAULT 0,
    create_dept BIGINT NULL,
    create_by BIGINT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by BIGINT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ai_agent_id),
    KEY idx_ai_agent_capability_workflow (tenant_id, workflow_id)
) ENGINE=InnoDB COMMENT='AI agent saved business capability binding';
