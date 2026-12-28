-- 停水通知复水：人工复水或预计恢复满 48 小时后自动复水，并保留复水通知正文。
ALTER TABLE cc_water_outage_notice
    ADD COLUMN restored_at DATETIME NULL COMMENT '实际复水时间' AFTER status,
    ADD COLUMN restore_mode VARCHAR(16) NULL COMMENT '复水方式：MANUAL/AUTO' AFTER restored_at,
    ADD COLUMN restore_announce_body LONGTEXT NULL COMMENT '复水通知正文' AFTER restore_mode,
    ADD COLUMN restore_publish_status VARCHAR(16) NOT NULL DEFAULT 'NONE' COMMENT '复水通知发布状态' AFTER restore_announce_body,
    ADD COLUMN restore_published_at DATETIME NULL COMMENT '复水通知发布时间' AFTER restore_publish_status;
