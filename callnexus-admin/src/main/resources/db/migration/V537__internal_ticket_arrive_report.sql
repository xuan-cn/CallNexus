-- Internal ticket: arrival / process / report fields

SET @col_arrival_at := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'cc_ticket' AND column_name = 'arrival_at'
);
SET @sql_arrival_at := IF(
  @col_arrival_at = 0,
  'ALTER TABLE cc_ticket ADD COLUMN arrival_at DATETIME NULL COMMENT ''internal arrival time'' AFTER handle_attachments',
  'SELECT 1'
);
PREPARE stmt_arrival_at FROM @sql_arrival_at;
EXECUTE stmt_arrival_at;
DEALLOCATE PREPARE stmt_arrival_at;

SET @col_arrival_note := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'cc_ticket' AND column_name = 'arrival_note'
);
SET @sql_arrival_note := IF(
  @col_arrival_note = 0,
  'ALTER TABLE cc_ticket ADD COLUMN arrival_note TEXT NULL COMMENT ''internal arrival note'' AFTER arrival_at',
  'SELECT 1'
);
PREPARE stmt_arrival_note FROM @sql_arrival_note;
EXECUTE stmt_arrival_note;
DEALLOCATE PREPARE stmt_arrival_note;

SET @col_arrival_att := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'cc_ticket' AND column_name = 'arrival_attachments'
);
SET @sql_arrival_att := IF(
  @col_arrival_att = 0,
  'ALTER TABLE cc_ticket ADD COLUMN arrival_attachments VARCHAR(2000) NULL COMMENT ''internal arrival attachment oss ids'' AFTER arrival_note',
  'SELECT 1'
);
PREPARE stmt_arrival_att FROM @sql_arrival_att;
EXECUTE stmt_arrival_att;
DEALLOCATE PREPARE stmt_arrival_att;
