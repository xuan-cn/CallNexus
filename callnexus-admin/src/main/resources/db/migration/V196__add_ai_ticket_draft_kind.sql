ALTER TABLE cc_ai_ticket_draft
    ADD COLUMN ticket_kind VARCHAR(16) NULL COMMENT 'Reviewed handling category: formal, simple or feedback';
