-- Add AI draft titles to the ticket list and detail views. Safe to run again.
-- 工单标题：承接 AI 草稿「草稿标题」，列表/详情展示
-- 可重复执行

SET @sql = IF(
    EXISTS (
      SELECT 1 FROM information_schema.columns
      WHERE table_schema = DATABASE() AND table_name = 'cc_ticket' AND column_name = 'title'
    ),
    'SELECT 1',
    'ALTER TABLE cc_ticket ADD COLUMN title VARCHAR(256) NULL COMMENT ''Ticket title'' AFTER ticket_no'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- Backfill titles on tickets already converted from a draft.
UPDATE cc_ticket t
INNER JOIN cc_ai_ticket_draft d ON d.id = t.source_draft_id
SET t.title = LEFT(d.title, 256)
WHERE (t.title IS NULL OR t.title = '')
  AND d.title IS NOT NULL
  AND TRIM(d.title) <> '';

UPDATE cc_ticket t
INNER JOIN cc_ai_ticket_draft d ON d.formal_ticket_id = t.id
SET t.title = LEFT(d.title, 256)
WHERE (t.title IS NULL OR t.title = '')
  AND d.title IS NOT NULL
  AND TRIM(d.title) <> '';
