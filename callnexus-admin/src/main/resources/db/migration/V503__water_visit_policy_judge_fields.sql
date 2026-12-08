-- Formal visit judge fields (multi-select JSON). ASCII only.
SET @col_exists := (
  SELECT COUNT(1)
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'cc_water_visit_policy'
    AND COLUMN_NAME = 'judge_fields_json'
);
SET @ddl := IF(
  @col_exists = 0,
  'ALTER TABLE cc_water_visit_policy ADD COLUMN judge_fields_json TEXT NULL COMMENT ''JSON array of dispatch fields for LLM judge'' AFTER judge_field',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE cc_water_visit_policy
SET judge_fields_json = CONCAT('["', IFNULL(NULLIF(judge_field, ''), 'handleResult'), '"]')
WHERE (judge_fields_json IS NULL OR judge_fields_json = '')
  AND (deleted = 0 OR deleted IS NULL);
