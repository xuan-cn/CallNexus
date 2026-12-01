-- 工单回访状态字段（仅结构）
SET @sql := (
  SELECT IF(
    EXISTS(
      SELECT 1 FROM information_schema.columns
      WHERE table_schema = DATABASE() AND table_name = 'cc_ticket' AND column_name = 'visit_status'
    ),
    'SELECT 1',
    'ALTER TABLE cc_ticket ADD COLUMN visit_status VARCHAR(16) NULL COMMENT ''NONE|PENDING|IN_PROGRESS|DONE|FAILED'' AFTER visit_mode'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
