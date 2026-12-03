ALTER TABLE cc_ai_agent
    ADD COLUMN guided_handoff_guidance VARCHAR(2000) NULL COMMENT 'Business criteria for semantic handoff';
