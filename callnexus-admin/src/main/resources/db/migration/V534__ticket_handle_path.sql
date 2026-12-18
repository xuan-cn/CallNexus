-- Ticket handle path: SECONDARY (push water secondary) | INTERNAL (in-system nodes)
SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'cc_ticket' AND column_name = 'handle_path'
);
SET @sql := IF(
  @col_exists = 0,
  'ALTER TABLE cc_ticket ADD COLUMN handle_path VARCHAR(16) NULL COMMENT ''SECONDARY|INTERNAL'' AFTER assign_dept_name',
  'SELECT 1'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE cc_ticket
SET handle_path = 'SECONDARY'
WHERE (handle_path IS NULL OR handle_path = '')
  AND ticket_kind = 'formal';

SET @idx_exists := (
  SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE table_schema = DATABASE() AND table_name = 'cc_ticket' AND index_name = 'idx_cc_ticket_handle_path'
);
SET @sql_idx := IF(
  @idx_exists = 0,
  'CREATE INDEX idx_cc_ticket_handle_path ON cc_ticket (handle_path)',
  'SELECT 1'
);
PREPARE stmt_idx FROM @sql_idx;
EXECUTE stmt_idx;
DEALLOCATE PREPARE stmt_idx;
