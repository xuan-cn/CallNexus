-- 正式单智能回访按紧急程度多选（JSON 数组，如 ["URGENT","CRITICAL"]）
ALTER TABLE cc_water_visit_policy
    ADD COLUMN formal_urgency_codes_json VARCHAR(512) NULL
        COMMENT 'Formal ticket urgency codes eligible for AI visit (JSON array)'
        AFTER require_visit_before_close;

UPDATE cc_water_visit_policy
SET formal_urgency_codes_json = '["URGENT"]'
WHERE deleted = 0
  AND (formal_urgency_codes_json IS NULL OR formal_urgency_codes_json = '' OR formal_urgency_codes_json = '[]');
