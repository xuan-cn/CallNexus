-- 停水通知按日编号：yyyyMMdd + 当日流水，如 2026122401。
ALTER TABLE cc_water_outage_notice
    ADD COLUMN notice_no VARCHAR(20) NULL COMMENT '停水通知编号，按日生成' AFTER id;

UPDATE cc_water_outage_notice n
INNER JOIN (
    SELECT id,
           CONCAT(
               DATE_FORMAT(create_time, '%Y%m%d'),
               LPAD(ROW_NUMBER() OVER (PARTITION BY tenant_id, DATE(create_time) ORDER BY create_time, id), 2, '0')
           ) AS notice_no
    FROM cc_water_outage_notice
) t ON t.id = n.id
SET n.notice_no = t.notice_no
WHERE n.notice_no IS NULL OR n.notice_no = '';

ALTER TABLE cc_water_outage_notice
    MODIFY COLUMN notice_no VARCHAR(20) NOT NULL COMMENT '停水通知编号，按日生成',
    ADD UNIQUE KEY uk_cc_water_outage_notice_no (tenant_id, notice_no);
