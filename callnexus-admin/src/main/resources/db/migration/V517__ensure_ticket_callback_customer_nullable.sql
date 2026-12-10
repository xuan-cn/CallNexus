-- Safety net for environments that missed V163/V514/V515:
-- ticket-callback members may insert without customer_id.
ALTER TABLE cc_outbound_member
    MODIFY COLUMN customer_id BIGINT NULL COMMENT 'customer id; nullable for ticket callback';

ALTER TABLE cc_outbound_member
    MODIFY COLUMN active_customer_id BIGINT
        GENERATED ALWAYS AS (
            CASE
                WHEN deleted = 0 AND source_type <> 'TICKET_CALLBACK' THEN customer_id
                ELSE NULL
            END
        ) STORED;

ALTER TABLE cc_outbound_attempt
    MODIFY COLUMN customer_id BIGINT NULL COMMENT 'customer id; nullable for ticket callback';
