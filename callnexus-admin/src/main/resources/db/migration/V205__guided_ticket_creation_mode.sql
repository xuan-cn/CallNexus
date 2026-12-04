ALTER TABLE cc_ai_agent
    ADD COLUMN guided_ticket_creation_mode VARCHAR(24) NOT NULL DEFAULT 'DRAFT_REVIEW';
