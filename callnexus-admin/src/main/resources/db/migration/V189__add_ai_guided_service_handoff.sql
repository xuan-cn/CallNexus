ALTER TABLE cc_ai_agent
    ADD COLUMN guided_service_enabled TINYINT(1) NOT NULL DEFAULT 0 COMMENT 'Enable guided voice service instead of workflow',
    ADD COLUMN guided_handoff_queue_code VARCHAR(32) NOT NULL DEFAULT '' COMMENT 'Queue for guided voice service handoff',
    ADD COLUMN guided_handoff_phrases VARCHAR(2000) NULL COMMENT 'Additional exact transfer phrases, one per line';

ALTER TABLE cc_ai_realtime_call_session
    ADD COLUMN guided_review_required TINYINT(1) NOT NULL DEFAULT 0 COMMENT 'Snapshot: this call requires human ticket review';
