ALTER TABLE cc_ai_agent
    ADD COLUMN guided_fault_handoff_timeout_seconds INT NOT NULL DEFAULT 5 COMMENT 'Guided voice fault handoff timeout in seconds';
