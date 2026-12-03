-- 二级办理附件可能含多张现场照片 URL，VARCHAR(1024) 易截断（Flyway 关闭时请手工执行）
SET @col_type := (
    SELECT DATA_TYPE
    FROM information_schema.COLUMNS
    WHERE table_schema = DATABASE()
      AND table_name = 'cc_water_ticket_dispatch'
      AND column_name = 'attachments'
    LIMIT 1
);
SET @sql := IF(
    @col_type IS NOT NULL AND @col_type <> 'text' AND @col_type <> 'longtext' AND @col_type <> 'mediumtext',
    'ALTER TABLE cc_water_ticket_dispatch MODIFY COLUMN attachments TEXT NULL COMMENT ''办理附件：逗号分隔URL或JSON数组''',
    'SELECT 1'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
