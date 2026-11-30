-- AI 草稿转办部门与正式工单 assign_dept 分表字段，便于 AI 侧读写而不碰工单主表
ALTER TABLE cc_ai_ticket_draft
    ADD COLUMN suggested_dept_code VARCHAR(64) NULL COMMENT 'AI建议转办部门编码（草稿态，未写入正式工单）' AFTER summary,
    ADD COLUMN suggested_dept_name VARCHAR(128) NULL COMMENT 'AI建议转办部门名称（草稿态，未写入正式工单）' AFTER suggested_dept_code;

CREATE INDEX idx_cc_ai_ticket_draft_suggested_dept
    ON cc_ai_ticket_draft (tenant_id, suggested_dept_code, status);
