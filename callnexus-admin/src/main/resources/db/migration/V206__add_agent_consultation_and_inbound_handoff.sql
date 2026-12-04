ALTER TABLE cc_ai_agent
    ADD COLUMN guided_consultation_auto_create TINYINT(1) NOT NULL DEFAULT 0,
    ADD COLUMN guided_consultation_template_id BIGINT NULL,
    ADD COLUMN inbound_handoff_numbers TEXT NULL,
    ADD COLUMN inbound_handoff_queue_code VARCHAR(64) NULL;
