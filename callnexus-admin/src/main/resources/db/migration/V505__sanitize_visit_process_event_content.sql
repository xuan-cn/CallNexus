-- Trim customer-visible auto-visit process content to conclusion only.
-- Fullwidth colon U+FF1A = EFBC9A
-- 对接状态 = E5AFB9E68EA5E78AB6E68081
-- 触发建议 = E8A7A6E58F91E5BBBAE8AEAE
-- 智能回访 = E699BAE883BDE59B9EE8AEBF
-- 人工回访 = E4BABAE5B7A5E59B9EE8AEBF
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

SET @trigger := CONVERT(UNHEX('E8A7A6E58F91E5BBBAE8AEAE') USING utf8mb4) COLLATE utf8mb4_unicode_ci;
SET @colon := CONVERT(UNHEX('EFBC9A') USING utf8mb4) COLLATE utf8mb4_unicode_ci;
SET @ai := CONVERT(UNHEX('E699BAE883BDE59B9EE8AEBF') USING utf8mb4) COLLATE utf8mb4_unicode_ci;
SET @ai_extended := CONVERT(UNHEX('E699BAE883BDE4BD93E59B9EE8AEBF') USING utf8mb4) COLLATE utf8mb4_unicode_ci;
SET @manual := CONVERT(UNHEX('E4BABAE5B7A5E59B9EE8AEBF') USING utf8mb4) COLLATE utf8mb4_unicode_ci;
SET @dock := CONVERT(UNHEX('E5AFB9E68EA5E78AB6E68081') USING utf8mb4) COLLATE utf8mb4_unicode_ci;
SET @replacement := CONVERT(UNHEX('EFBFBD') USING utf8mb4) COLLATE utf8mb4_unicode_ci;

UPDATE cc_ticket_process_event
SET content = CONCAT(
  SUBSTRING_INDEX(content COLLATE utf8mb4_unicode_ci, CONCAT(@trigger, @colon), 1),
  @trigger, @colon,
  CASE
    WHEN content COLLATE utf8mb4_unicode_ci LIKE CONCAT('%', @trigger, @colon, @ai, '%') THEN @ai
    WHEN content COLLATE utf8mb4_unicode_ci LIKE CONCAT('%', @trigger, @colon, @ai_extended, '%') THEN @ai
    ELSE @manual
  END
)
WHERE event_type = 'VISIT'
  AND content COLLATE utf8mb4_unicode_ci LIKE CONCAT('%', @dock, '%')
  AND content COLLATE utf8mb4_unicode_ci LIKE CONCAT('%', @trigger, '%')
  AND (
       content COLLATE utf8mb4_unicode_ci LIKE '%primaryFacts%'
    OR content COLLATE utf8mb4_unicode_ci LIKE '%handleResult%'
    OR content COLLATE utf8mb4_unicode_ci LIKE '%conditions%'
    OR content COLLATE utf8mb4_unicode_ci LIKE CONCAT('%', @replacement, '%')
    OR CHAR_LENGTH(content) > 48
  );
