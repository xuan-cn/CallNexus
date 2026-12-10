-- Unified incoming-call intake ticket template (tenant-wide, configured in water visit policy).
ALTER TABLE cc_water_visit_policy
    ADD COLUMN intake_template_id BIGINT NULL
        COMMENT 'Default ticket template for incoming-call business intake'
        AFTER formal_urgency_codes_json;
