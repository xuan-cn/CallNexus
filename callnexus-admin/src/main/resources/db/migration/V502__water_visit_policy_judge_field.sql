-- Formal visit judge source field (default: handleResult). ASCII only to avoid encoding issues.
SET @col_exists := (
  SELECT COUNT(1)
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'cc_water_visit_policy'
    AND COLUMN_NAME = 'judge_field'
);
SET @ddl := IF(
  @col_exists = 0,
  'ALTER TABLE cc_water_visit_policy ADD COLUMN judge_field VARCHAR(32) NOT NULL DEFAULT ''handleResult'' COMMENT ''dispatch field used as LLM judge primary value'' AFTER trigger_status',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE cc_water_visit_policy
SET judge_field = 'handleResult'
WHERE IFNULL(judge_field, '') = ''
  AND (deleted = 0 OR deleted IS NULL);
