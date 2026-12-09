-- 供水对接：多平台连接配置 JSON
ALTER TABLE cc_water_integration_config
    ADD COLUMN platforms_json LONGTEXT NULL COMMENT '多平台连接配置 JSON' AFTER endpoints_json;
