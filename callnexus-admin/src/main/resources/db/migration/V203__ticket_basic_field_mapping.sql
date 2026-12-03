-- 工单基础信息字段映射：模板 fieldCode → cc_ticket 列（按模板配置，不写死中文名）
-- 可重复执行

SET @sql = IF(
    EXISTS (
      SELECT 1 FROM information_schema.columns
      WHERE table_schema = DATABASE() AND table_name = 'cc_ticket_routing_policy' AND column_name = 'reason_field'
    ),
    'SELECT 1',
    'ALTER TABLE cc_ticket_routing_policy ADD COLUMN reason_field VARCHAR(64) NOT NULL DEFAULT '''' COMMENT ''问题描述/来电原因表单字段编码'''
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    EXISTS (
      SELECT 1 FROM information_schema.columns
      WHERE table_schema = DATABASE() AND table_name = 'cc_ticket_routing_policy' AND column_name = 'account_field'
    ),
    'SELECT 1',
    'ALTER TABLE cc_ticket_routing_policy ADD COLUMN account_field VARCHAR(64) NOT NULL DEFAULT '''' COMMENT ''户号表单字段编码'''
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF(
    EXISTS (
      SELECT 1 FROM information_schema.columns
      WHERE table_schema = DATABASE() AND table_name = 'cc_ticket_routing_policy' AND column_name = 'phone_field'
    ),
    'SELECT 1',
    'ALTER TABLE cc_ticket_routing_policy ADD COLUMN phone_field VARCHAR(64) NOT NULL DEFAULT '''' COMMENT ''联系电话/来电号码表单字段编码'''
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 西宁供水工单模板映射
INSERT INTO cc_ticket_routing_policy (
    tenant_id, template_id, enabled, topic_field, region_field, enabled_since,
    category_field, category_values_json, reason_field, account_field, phone_field
)
SELECT
    '000000',
    2125887812610863105,
    1,
    'fld_4a4534ef9e3657c8cd18e914',
    'fld_f3bcc0567352698c280f1676',
    NOW(3),
    'fld_1694c3ff3c9a13af67460876',
    NULL,
    'fld_3227fe740946c30da1e28944',
    'accountNo',
    'fld_e04abcbf96de7b2e0948cd20'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM cc_ticket_routing_policy
    WHERE tenant_id = '000000' AND template_id = 2125887812610863105
);

UPDATE cc_ticket_routing_policy
SET
    category_field = 'fld_1694c3ff3c9a13af67460876',
    topic_field = 'fld_4a4534ef9e3657c8cd18e914',
    region_field = 'fld_f3bcc0567352698c280f1676',
    reason_field = 'fld_3227fe740946c30da1e28944',
    account_field = 'accountNo',
    phone_field = 'fld_e04abcbf96de7b2e0948cd20',
    enabled = 1
WHERE tenant_id = '000000' AND template_id = 2125887812610863105;
