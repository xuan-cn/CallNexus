-- 欠费停水户号子表：对齐营收导出名单字段（水表/欠费/电话）

SET @sql := (
  SELECT IF(
    EXISTS(
      SELECT 1 FROM information_schema.columns
      WHERE table_schema = DATABASE()
        AND table_name = 'cc_water_outage_account'
        AND column_name = 'meter_no'
    ),
    'SELECT 1',
    'ALTER TABLE cc_water_outage_account ADD COLUMN meter_no VARCHAR(64) NULL COMMENT ''水表编号'' AFTER account_name'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql := (
  SELECT IF(
    EXISTS(
      SELECT 1 FROM information_schema.columns
      WHERE table_schema = DATABASE()
        AND table_name = 'cc_water_outage_account'
        AND column_name = 'phone'
    ),
    'SELECT 1',
    'ALTER TABLE cc_water_outage_account ADD COLUMN phone VARCHAR(32) NULL COMMENT ''联系电话'' AFTER address'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql := (
  SELECT IF(
    EXISTS(
      SELECT 1 FROM information_schema.columns
      WHERE table_schema = DATABASE()
        AND table_name = 'cc_water_outage_account'
        AND column_name = 'arrears_months'
    ),
    'SELECT 1',
    'ALTER TABLE cc_water_outage_account ADD COLUMN arrears_months INT NULL COMMENT ''欠费月数'' AFTER phone'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql := (
  SELECT IF(
    EXISTS(
      SELECT 1 FROM information_schema.columns
      WHERE table_schema = DATABASE()
        AND table_name = 'cc_water_outage_account'
        AND column_name = 'arrears_period'
    ),
    'SELECT 1',
    'ALTER TABLE cc_water_outage_account ADD COLUMN arrears_period VARCHAR(64) NULL COMMENT ''欠费周期'' AFTER arrears_months'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql := (
  SELECT IF(
    EXISTS(
      SELECT 1 FROM information_schema.columns
      WHERE table_schema = DATABASE()
        AND table_name = 'cc_water_outage_account'
        AND column_name = 'arrears_amount'
    ),
    'SELECT 1',
    'ALTER TABLE cc_water_outage_account ADD COLUMN arrears_amount DECIMAL(12,2) NULL COMMENT ''欠费合计'' AFTER arrears_period'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
