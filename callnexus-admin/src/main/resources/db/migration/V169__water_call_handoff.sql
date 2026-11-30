-- 人工来电交接：工单来源/原因字段 + 强制转人工规则

ALTER TABLE cc_ticket
    ADD COLUMN call_source VARCHAR(32) NULL COMMENT 'USER|GOV_12345|MEDIA|DEPT' AFTER outage_hit,
    ADD COLUMN source_ref_no VARCHAR(64) NULL COMMENT '12345/媒体来源单号' AFTER call_source,
    ADD COLUMN call_reason VARCHAR(512) NULL COMMENT '来电原因摘要' AFTER source_ref_no,
    ADD KEY idx_cc_ticket_call_source (tenant_id, call_source);

ALTER TABLE cc_water_integration_config
    ADD COLUMN force_human_rules_json LONGTEXT NULL COMMENT '强制转人工号码规则 JSON' AFTER endpoints_json;
