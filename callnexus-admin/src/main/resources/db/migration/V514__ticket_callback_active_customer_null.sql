-- Ensure ticket-callback members never occupy uk(task, active_customer).
-- Some environments still treat customer_id as active for TICKET_CALLBACK inserts.
ALTER TABLE cc_outbound_member
    MODIFY COLUMN active_customer_id BIGINT
        GENERATED ALWAYS AS (
            CASE
                WHEN deleted = 0 AND source_type <> 'TICKET_CALLBACK' THEN customer_id
                ELSE NULL
            END
        ) STORED;
