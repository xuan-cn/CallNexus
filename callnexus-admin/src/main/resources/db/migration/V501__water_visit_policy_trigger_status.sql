-- Formal visit trigger status (default: report node). Chinese literals via UNHEX to avoid encoding issues.
SET @col_exists := (
  SELECT COUNT(1)
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'cc_water_visit_policy'
    AND COLUMN_NAME = 'trigger_status'
);
SET @report_status := CONVERT(UNHEX('E4B88AE68AA5') USING utf8mb4);
SET @closed_status := CONVERT(UNHEX('E58A9EE7BB93') USING utf8mb4);
SET @ddl := IF(
  @col_exists = 0,
  CONCAT(
    'ALTER TABLE cc_water_visit_policy ADD COLUMN trigger_status VARCHAR(32) NOT NULL DEFAULT ''',
    @report_status,
    ''' COMMENT ''secondary dispatch status that arms visit routing'' AFTER trigger_stage'
  ),
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE cc_water_visit_policy
SET trigger_status = CASE
  WHEN UPPER(IFNULL(trigger_stage, '')) = 'RESOLVED' THEN @closed_status
  WHEN IFNULL(trigger_status, '') = '' THEN @report_status
  ELSE trigger_status
END
WHERE deleted = 0 OR deleted IS NULL;
