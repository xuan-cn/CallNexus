-- Internal ticket: sign -> dispatch handler -> process result/attachments

SET @col_handler := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'cc_ticket' AND column_name = 'internal_handler_id'
);
SET @sql_handler := IF(
  @col_handler = 0,
  'ALTER TABLE cc_ticket ADD COLUMN internal_handler_id BIGINT NULL COMMENT ''internal handler user id'' AFTER claim_at',
  'SELECT 1'
);
PREPARE stmt_handler FROM @sql_handler;
EXECUTE stmt_handler;
DEALLOCATE PREPARE stmt_handler;

SET @col_handler_name := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'cc_ticket' AND column_name = 'internal_handler_name'
);
SET @sql_handler_name := IF(
  @col_handler_name = 0,
  'ALTER TABLE cc_ticket ADD COLUMN internal_handler_name VARCHAR(64) NULL COMMENT ''internal handler name'' AFTER internal_handler_id',
  'SELECT 1'
);
PREPARE stmt_handler_name FROM @sql_handler_name;
EXECUTE stmt_handler_name;
DEALLOCATE PREPARE stmt_handler_name;

SET @col_result := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'cc_ticket' AND column_name = 'handle_result'
);
SET @sql_result := IF(
  @col_result = 0,
  'ALTER TABLE cc_ticket ADD COLUMN handle_result TEXT NULL COMMENT ''internal handle result'' AFTER internal_handler_name',
  'SELECT 1'
);
PREPARE stmt_result FROM @sql_result;
EXECUTE stmt_result;
DEALLOCATE PREPARE stmt_result;

SET @col_att := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'cc_ticket' AND column_name = 'handle_attachments'
);
SET @sql_att := IF(
  @col_att = 0,
  'ALTER TABLE cc_ticket ADD COLUMN handle_attachments VARCHAR(2000) NULL COMMENT ''internal handle attachment oss ids'' AFTER handle_result',
  'SELECT 1'
);
PREPARE stmt_att FROM @sql_att;
EXECUTE stmt_att;
DEALLOCATE PREPARE stmt_att;

-- Rename legacy internal node names to the new flow
UPDATE cc_ticket
SET current_node_name = CONVERT(UNHEX('E5BE85E7ADBEE694B6') USING utf8mb4),
    current_node_code = 'PENDING_SIGN'
WHERE handle_path = 'INTERNAL'
  AND (
    current_node_name = CONVERT(UNHEX('E5BE85E68EA5E58D95') USING utf8mb4)
    OR current_node_name = CONVERT(UNHEX('E5B7B2E9A9B3E59B9E') USING utf8mb4)
  );

UPDATE cc_ticket
SET current_node_name = CONVERT(UNHEX('E5B7B2E7ADBEE694B6') USING utf8mb4),
    current_node_code = 'SIGNED'
WHERE handle_path = 'INTERNAL'
  AND current_node_name = CONVERT(UNHEX('E5BE85E5AEA1E689B9') USING utf8mb4);
