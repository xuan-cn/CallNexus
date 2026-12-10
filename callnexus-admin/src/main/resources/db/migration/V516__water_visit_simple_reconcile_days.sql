-- How many recent days of open simple tickets may be auto-resolved for callback reconcile.
ALTER TABLE cc_water_visit_policy
    ADD COLUMN simple_reconcile_days INT NOT NULL DEFAULT 2
        COMMENT 'Simple auto-callback: only auto-resolve open tickets created within N days'
        AFTER intake_template_id;
