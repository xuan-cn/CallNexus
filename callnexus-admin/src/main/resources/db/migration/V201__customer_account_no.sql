-- 客户主表增加供水户号（仅结构；历史回填请按需手工执行）
SET @sql = IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'cc_customer' AND COLUMN_NAME = 'account_no'),
    'SELECT 1',
    'ALTER TABLE cc_customer ADD COLUMN account_no VARCHAR(64) NULL COMMENT ''供水户号'' AFTER customer_name'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(
    EXISTS(SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'cc_customer' AND INDEX_NAME = 'idx_cc_customer_account_no'),
    'SELECT 1',
    'ALTER TABLE cc_customer ADD KEY idx_cc_customer_account_no (tenant_id, account_no)'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
