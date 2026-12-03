ALTER TABLE cc_ticket_routing_department
    ADD COLUMN system_dept_id BIGINT NULL COMMENT 'Linked sys_dept ID; NULL means an unlinked legacy routing rule',
    ADD UNIQUE KEY uk_ticket_routing_system_dept (tenant_id, system_dept_id);
