-- Planned announce body / warm tips / publish status. UTF-8 Chinese comments.

ALTER TABLE cc_water_outage_notice
    ADD COLUMN announce_body LONGTEXT NULL COMMENT '公告正文' AFTER emergency_points_json,
    ADD COLUMN warm_tips_json LONGTEXT NULL COMMENT '温馨提示 JSON' AFTER announce_body,
    ADD COLUMN publish_status VARCHAR(16) NOT NULL DEFAULT 'NONE' COMMENT '发布状态：无/未发布/已发布' AFTER warm_tips_json,
    ADD COLUMN published_at DATETIME NULL COMMENT '发布时间' AFTER publish_status,
    ADD COLUMN visibility VARCHAR(16) NOT NULL DEFAULT 'INTERNAL' COMMENT '可见范围：对内/对外' AFTER published_at;

UPDATE cc_water_outage_notice
SET publish_status = 'UNPUBLISHED',
    visibility = 'EXTERNAL'
WHERE template_code = 'PLANNED'
  AND (publish_status IS NULL OR publish_status = 'NONE' OR publish_status = '');

UPDATE cc_water_outage_notice
SET publish_status = 'NONE',
    visibility = 'INTERNAL'
WHERE template_code IN ('TEMPORARY', 'ARREARS');
