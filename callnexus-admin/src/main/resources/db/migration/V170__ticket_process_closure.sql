-- 工单闭环：过程事件子表 + 审核回传/回访/满意度字段

CREATE TABLE IF NOT EXISTS cc_ticket_process_event (
    id              BIGINT          NOT NULL COMMENT '主键',
    tenant_id       VARCHAR(20)     NOT NULL COMMENT '租户',
    ticket_id       BIGINT          NOT NULL COMMENT '工单ID',
    ticket_no       VARCHAR(32)     NULL COMMENT '工单号',
    event_type      VARCHAR(32)     NOT NULL COMMENT 'URGE|RESEND|TERMINATE|FOLLOW|AUDIT|RETURN|MEDIA_CHECK|VISIT|SATISFACTION|EDIT',
    title           VARCHAR(128)    NULL COMMENT '标题',
    content         VARCHAR(2000)   NULL COMMENT '说明',
    extra_json      LONGTEXT        NULL COMMENT '扩展JSON',
    operator_id     BIGINT          NULL COMMENT '操作人',
    operator_name   VARCHAR(64)     NULL COMMENT '操作人姓名',
    create_dept     BIGINT          NULL,
    create_by       BIGINT          NULL,
    create_time     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by       BIGINT          NULL,
    update_time     DATETIME        NULL,
    PRIMARY KEY (id),
    KEY idx_cc_ticket_event_ticket (tenant_id, ticket_id, create_time),
    KEY idx_cc_ticket_event_type (tenant_id, event_type, create_time)
) ENGINE=InnoDB COMMENT='工单过程事件(催办/重发/终止/审核/回传等)';

ALTER TABLE cc_ticket
    ADD COLUMN audit_status VARCHAR(32) NULL COMMENT 'NONE|PENDING|SECTION_PASS|DIRECTOR_PASS' AFTER call_reason,
    ADD COLUMN return_status VARCHAR(32) NULL COMMENT 'NONE|PENDING|DONE' AFTER audit_status,
    ADD COLUMN return_channel VARCHAR(32) NULL COMMENT 'GOV_12345|MEDIA|OTHER' AFTER return_status,
    ADD COLUMN return_ref_no VARCHAR(64) NULL COMMENT '回传单号' AFTER return_channel,
    ADD COLUMN return_content VARCHAR(1000) NULL COMMENT '回传内容' AFTER return_ref_no,
    ADD COLUMN media_checked TINYINT NULL COMMENT '媒体刊登核对 0/1' AFTER return_content,
    ADD COLUMN media_check_note VARCHAR(500) NULL COMMENT '媒体核对说明' AFTER media_checked,
    ADD COLUMN visit_mode VARCHAR(16) NULL COMMENT 'NONE|MANUAL|AI' AFTER media_check_note,
    ADD COLUMN ai_satisfaction VARCHAR(32) NULL COMMENT 'AI满意度' AFTER visit_mode,
    ADD COLUMN ai_customer_opinion VARCHAR(1000) NULL COMMENT 'AI客户意见' AFTER ai_satisfaction,
    ADD KEY idx_cc_ticket_audit (tenant_id, audit_status, return_status);
