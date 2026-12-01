-- 供水报表按时间范围扫描加速（Flyway 关闭时请手工执行）
-- cc_ticket 缺 create_time 组合索引时，月报会全表扫

SET @sql := (
  SELECT IF(
    EXISTS(
      SELECT 1 FROM information_schema.statistics
      WHERE table_schema = DATABASE()
        AND table_name = 'cc_ticket'
        AND index_name = 'idx_cc_ticket_create_time'
    ),
    'SELECT 1',
    'ALTER TABLE cc_ticket ADD KEY idx_cc_ticket_create_time (tenant_id, create_time)'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql := (
  SELECT IF(
    EXISTS(
      SELECT 1 FROM information_schema.statistics
      WHERE table_schema = DATABASE()
        AND table_name = 'cc_ai_realtime_call_session'
        AND index_name = 'idx_cc_ai_realtime_create_time'
    ),
    'SELECT 1',
    'ALTER TABLE cc_ai_realtime_call_session ADD KEY idx_cc_ai_realtime_create_time (tenant_id, create_time)'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql := (
  SELECT IF(
    EXISTS(
      SELECT 1 FROM information_schema.statistics
      WHERE table_schema = DATABASE()
        AND table_name = 'cc_voicemail_message'
        AND index_name = 'idx_cc_voicemail_create_time'
    ),
    'SELECT 1',
    'ALTER TABLE cc_voicemail_message ADD KEY idx_cc_voicemail_create_time (tenant_id, create_time)'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
