-- Ticket callback uniqueness: one active member per task + ticket id (not customer).
-- Soft-delete older duplicates first so the unique index can be created.

UPDATE cc_outbound_member m
    INNER JOIN (
        SELECT tenant_id, task_id, source_id, MAX(id) AS keep_id
        FROM cc_outbound_member
        WHERE deleted = 0
          AND source_type = 'TICKET_CALLBACK'
          AND source_id IS NOT NULL
        GROUP BY tenant_id, task_id, source_id
        HAVING COUNT(*) > 1
    ) d ON d.tenant_id = m.tenant_id
        AND d.task_id = m.task_id
        AND d.source_id = m.source_id
SET m.deleted = 1,
    m.update_time = CURRENT_TIMESTAMP
WHERE m.deleted = 0
  AND m.source_type = 'TICKET_CALLBACK'
  AND m.id <> d.keep_id;

ALTER TABLE cc_outbound_member
    ADD COLUMN active_callback_ticket_id BIGINT
        GENERATED ALWAYS AS (
            CASE
                WHEN deleted = 0 AND source_type = 'TICKET_CALLBACK' THEN source_id
                ELSE NULL
            END
        ) STORED
        COMMENT 'Active ticket-callback ticket id for uniqueness'
        AFTER active_customer_id;

ALTER TABLE cc_outbound_member
    ADD UNIQUE KEY uk_cc_outbound_member_ticket_callback (tenant_id, task_id, active_callback_ticket_id);
