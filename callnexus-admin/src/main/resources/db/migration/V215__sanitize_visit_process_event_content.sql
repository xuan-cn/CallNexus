-- Trim customer-visible auto-visit process content to conclusion only.
-- Fullwidth colon U+FF1A = EFBC9A
-- 对接状态 = E5AFB9E68EA5E78AB6E68081
-- 触发建议 = E8A7A6E58F91E5BBBAE8AEAE
-- 智能回访 = E699BAE883BDE59B9EE8AEBF
-- 人工回访 = E4BABAE5B7A5E59B9EE8AEBF
-- 暂不回访 = E6682E4E0DE59B9EE8AEBF  (fix: 暂不=E6682EE4E0D)

SET @trigger := CONVERT(UNHEX('E8A7A6E58F91E5BBBAE8AEAE') USING utf8mb4);
SET @colon := CONVERT(UNHEX('EFBC9A') USING utf8mb4);
SET @ai := CONVERT(UNHEX('E699BAE883BDE59B9EE8AEBF') USING utf8mb4);
SET @manual := CONVERT(UNHEX('E4BABAE5B7A5E59B9EE8AEBF') USING utf8mb4);
SET @dock := CONVERT(UNHEX('E5AFB9E68EA5E78AB6E68081') USING utf8mb4);

UPDATE cc_ticket_process_event
SET content = CONCAT(
  SUBSTRING_INDEX(content, CONCAT(@trigger, @colon), 1),
  @trigger, @colon,
  CASE
    WHEN content LIKE CONCAT('%', @trigger, @colon, @ai, '%') THEN @ai
    WHEN content LIKE CONCAT('%', @trigger, @colon, CONVERT(UNHEX('E699BAE883BDE4BD93E59B9EE8AEBF') USING utf8mb4), '%') THEN @ai
    ELSE @manual
  END
)
WHERE event_type = 'VISIT'
  AND content LIKE CONCAT('%', @dock, '%')
  AND content LIKE CONCAT('%', @trigger, '%')
  AND (
       content LIKE '%primaryFacts%'
    OR content LIKE '%handleResult%'
    OR content LIKE '%conditions%'
    OR content LIKE CONCAT('%', CHAR(0xEF, 0xBF, 0xBD), '%')
    OR CHAR_LENGTH(content) > 48
  );
