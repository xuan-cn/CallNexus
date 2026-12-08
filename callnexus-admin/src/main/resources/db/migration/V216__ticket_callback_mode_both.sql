-- Formal + simple share one outbound task. Upgrade legacy MANUAL/AUTO with task to BOTH.
UPDATE cc_ticket_callback_policy
SET mode = 'BOTH'
WHERE mode IN ('MANUAL', 'AUTO')
  AND task_id IS NOT NULL;
