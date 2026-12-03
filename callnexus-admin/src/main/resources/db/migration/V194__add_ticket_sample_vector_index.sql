ALTER TABLE cc_ticket_sample
    ADD COLUMN index_generation CHAR(32) NULL,
    ADD COLUMN indexed_version INT NULL;

CREATE TABLE cc_ticket_sample_index_config (
    tenant_id VARCHAR(20) NOT NULL,
    template_id BIGINT NOT NULL,
    enabled TINYINT(1) NOT NULL DEFAULT 0,
    generation CHAR(32) NULL,
    model_key CHAR(32) NULL,
    approved_model_key CHAR(32) NULL,
    last_run_at DATETIME(3) NULL,
    last_error VARCHAR(300) NULL,
    PRIMARY KEY (tenant_id, template_id),
    KEY idx_ticket_sample_index_run (last_run_at)
) ENGINE=InnoDB COMMENT='工单样本索引范围和运行状态';
