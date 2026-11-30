-- 二次操作：重发可带建议处置单位（对齐客户第二版接口字段）
ALTER TABLE cc_water_ticket_secondary_op
    ADD COLUMN suggested_dept_code VARCHAR(64)  DEFAULT NULL COMMENT '建议处置单位编码（重发改派）' AFTER district,
    ADD COLUMN suggested_dept_name VARCHAR(128) DEFAULT NULL COMMENT '建议处置单位名称（重发改派）' AFTER suggested_dept_code;
