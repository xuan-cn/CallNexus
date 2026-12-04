ALTER TABLE cc_ticket_routing_policy
    ADD COLUMN auto_dispatch_enabled TINYINT NOT NULL DEFAULT 0,
    ADD COLUMN auto_dispatch_since DATETIME(3) NULL;

ALTER TABLE cc_ticket_routing_result
    ADD COLUMN auto_dispatch_state VARCHAR(24) NULL,
    ADD COLUMN auto_dispatch_department VARCHAR(64) NULL,
    ADD COLUMN auto_dispatch_time DATETIME(3) NULL;
