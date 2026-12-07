ALTER TABLE cc_ai_agent_business_capability
    DROP PRIMARY KEY,
    ADD COLUMN id BIGINT NOT NULL AUTO_INCREMENT FIRST,
    ADD PRIMARY KEY (id),
    ADD UNIQUE KEY uk_ai_agent_capability_name (tenant_id, ai_agent_id, capability_name);
