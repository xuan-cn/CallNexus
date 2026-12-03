ALTER TABLE cc_ticket_sample_index_config
    ADD COLUMN draft_category_field VARCHAR(32) NULL,
    ADD COLUMN draft_topic_field VARCHAR(32) NULL;
