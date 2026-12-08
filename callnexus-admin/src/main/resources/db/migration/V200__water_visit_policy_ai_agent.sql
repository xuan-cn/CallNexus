-- 正式分流判定绑定 AI 机器人（用其聊天模型做条件判定）
SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'cc_water_visit_policy'
      AND COLUMN_NAME = 'ai_agent_id'
);
SET @ddl := IF(
    @col_exists = 0,
    'ALTER TABLE cc_water_visit_policy ADD COLUMN ai_agent_id BIGINT NULL COMMENT ''分流判定使用的 AI 机器人'' AFTER ai_enabled',
    'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
