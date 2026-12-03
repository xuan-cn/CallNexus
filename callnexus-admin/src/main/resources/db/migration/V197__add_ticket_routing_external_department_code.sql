ALTER TABLE cc_ticket_routing_department
    ADD COLUMN external_department_code VARCHAR(64) NULL AFTER system_dept_id;
