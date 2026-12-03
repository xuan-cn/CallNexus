CREATE TABLE cc_ticket_sample (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(20) NOT NULL,
    source_key VARCHAR(120) NOT NULL,
    template_id BIGINT NOT NULL,
    category_field VARCHAR(32) NOT NULL,
    topic_field VARCHAR(32) NOT NULL,
    original_category VARCHAR(128) NOT NULL,
    original_topic VARCHAR(128) NOT NULL,
    original_department VARCHAR(128) NOT NULL,
    region VARCHAR(128) NOT NULL,
    sample_text TEXT NOT NULL,
    category_value VARCHAR(64) NULL,
    topic_value VARCHAR(64) NULL,
    department_id BIGINT NULL,
    classification_approved TINYINT(1) NOT NULL DEFAULT 0,
    department_approved TINYINT(1) NOT NULL DEFAULT 0,
    withdrawn TINYINT(1) NOT NULL DEFAULT 0,
    version INT NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ticket_sample_source (tenant_id, source_key),
    KEY idx_ticket_sample_template (tenant_id, template_id, id)
) ENGINE=InnoDB COMMENT='工单样本，仅审核版本可供后续匹配';

CREATE TABLE cc_ticket_sample_revision (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(20) NOT NULL,
    sample_id BIGINT NOT NULL,
    version INT NOT NULL,
    action_name VARCHAR(32) NOT NULL,
    operator_id BIGINT NOT NULL,
    snapshot_json JSON NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ticket_sample_revision (tenant_id, sample_id, version)
) ENGINE=InnoDB COMMENT='工单样本修订留痕';
