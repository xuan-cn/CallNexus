ALTER TABLE cc_ai_agent
    ADD COLUMN guided_handoff_media_id BIGINT NOT NULL DEFAULT 0 COMMENT 'Media to play before guided handoff; zero disables it';
