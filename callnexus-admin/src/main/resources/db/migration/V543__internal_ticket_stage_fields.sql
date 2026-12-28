-- 内部工单环节：责任人、电话、完成照片、上报总结

SET @c1 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='dispatch_person');
SET @s1 := IF(@c1=0, 'ALTER TABLE cc_ticket ADD COLUMN dispatch_person VARCHAR(64) NULL COMMENT ''派单人'' AFTER closer_name', 'SELECT 1');
PREPARE p1 FROM @s1; EXECUTE p1; DEALLOCATE PREPARE p1;

SET @c2 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='dispatch_phone');
SET @s2 := IF(@c2=0, 'ALTER TABLE cc_ticket ADD COLUMN dispatch_phone VARCHAR(32) NULL COMMENT ''派单人电话'' AFTER dispatch_person', 'SELECT 1');
PREPARE p2 FROM @s2; EXECUTE p2; DEALLOCATE PREPARE p2;

SET @c3 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='dispatch_at');
SET @s3 := IF(@c3=0, 'ALTER TABLE cc_ticket ADD COLUMN dispatch_at DATETIME NULL COMMENT ''派单时间'' AFTER dispatch_phone', 'SELECT 1');
PREPARE p3 FROM @s3; EXECUTE p3; DEALLOCATE PREPARE p3;

SET @c4 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='sign_phone');
SET @s4 := IF(@c4=0, 'ALTER TABLE cc_ticket ADD COLUMN sign_phone VARCHAR(32) NULL COMMENT ''签收人电话'' AFTER sign_person', 'SELECT 1');
PREPARE p4 FROM @s4; EXECUTE p4; DEALLOCATE PREPARE p4;

SET @c5 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='arrive_person');
SET @s5 := IF(@c5=0, 'ALTER TABLE cc_ticket ADD COLUMN arrive_person VARCHAR(64) NULL COMMENT ''进场人'' AFTER arrival_attachments', 'SELECT 1');
PREPARE p5 FROM @s5; EXECUTE p5; DEALLOCATE PREPARE p5;

SET @c6 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='arrive_phone');
SET @s6 := IF(@c6=0, 'ALTER TABLE cc_ticket ADD COLUMN arrive_phone VARCHAR(32) NULL COMMENT ''进场人电话'' AFTER arrive_person', 'SELECT 1');
PREPARE p6 FROM @s6; EXECUTE p6; DEALLOCATE PREPARE p6;

SET @c7 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='process_at');
SET @s7 := IF(@c7=0, 'ALTER TABLE cc_ticket ADD COLUMN process_at DATETIME NULL COMMENT ''处理中开始时间'' AFTER handle_attachments', 'SELECT 1');
PREPARE p7 FROM @s7; EXECUTE p7; DEALLOCATE PREPARE p7;

SET @c8 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='process_person');
SET @s8 := IF(@c8=0, 'ALTER TABLE cc_ticket ADD COLUMN process_person VARCHAR(64) NULL COMMENT ''处理人'' AFTER process_at', 'SELECT 1');
PREPARE p8 FROM @s8; EXECUTE p8; DEALLOCATE PREPARE p8;

SET @c9 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='process_phone');
SET @s9 := IF(@c9=0, 'ALTER TABLE cc_ticket ADD COLUMN process_phone VARCHAR(32) NULL COMMENT ''处理人电话'' AFTER process_person', 'SELECT 1');
PREPARE p9 FROM @s9; EXECUTE p9; DEALLOCATE PREPARE p9;

SET @c10 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='complete_at');
SET @s10 := IF(@c10=0, 'ALTER TABLE cc_ticket ADD COLUMN complete_at DATETIME NULL COMMENT ''处理完毕时间'' AFTER process_phone', 'SELECT 1');
PREPARE p10 FROM @s10; EXECUTE p10; DEALLOCATE PREPARE p10;

SET @c11 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='complete_person');
SET @s11 := IF(@c11=0, 'ALTER TABLE cc_ticket ADD COLUMN complete_person VARCHAR(64) NULL COMMENT ''处理完毕人'' AFTER complete_at', 'SELECT 1');
PREPARE p11 FROM @s11; EXECUTE p11; DEALLOCATE PREPARE p11;

SET @c12 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='complete_phone');
SET @s12 := IF(@c12=0, 'ALTER TABLE cc_ticket ADD COLUMN complete_phone VARCHAR(32) NULL COMMENT ''处理完毕人电话'' AFTER complete_person', 'SELECT 1');
PREPARE p12 FROM @s12; EXECUTE p12; DEALLOCATE PREPARE p12;

SET @c13 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='complete_note');
SET @s13 := IF(@c13=0, 'ALTER TABLE cc_ticket ADD COLUMN complete_note TEXT NULL COMMENT ''处理完毕说明'' AFTER complete_phone', 'SELECT 1');
PREPARE p13 FROM @s13; EXECUTE p13; DEALLOCATE PREPARE p13;

SET @c14 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='complete_attachments');
SET @s14 := IF(@c14=0, 'ALTER TABLE cc_ticket ADD COLUMN complete_attachments VARCHAR(2000) NULL COMMENT ''处理完毕附件OSS编号'' AFTER complete_note', 'SELECT 1');
PREPARE p14 FROM @s14; EXECUTE p14; DEALLOCATE PREPARE p14;

SET @c15 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='report_phone');
SET @s15 := IF(@c15=0, 'ALTER TABLE cc_ticket ADD COLUMN report_phone VARCHAR(32) NULL COMMENT ''上报人电话'' AFTER reporter_name', 'SELECT 1');
PREPARE p15 FROM @s15; EXECUTE p15; DEALLOCATE PREPARE p15;

SET @c16 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='report_summary');
SET @s16 := IF(@c16=0, 'ALTER TABLE cc_ticket ADD COLUMN report_summary TEXT NULL COMMENT ''上报总结'' AFTER report_phone', 'SELECT 1');
PREPARE p16 FROM @s16; EXECUTE p16; DEALLOCATE PREPARE p16;

SET @c17 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='closer_phone');
SET @s17 := IF(@c17=0, 'ALTER TABLE cc_ticket ADD COLUMN closer_phone VARCHAR(32) NULL COMMENT ''办结人电话'' AFTER closer_name', 'SELECT 1');
PREPARE p17 FROM @s17; EXECUTE p17; DEALLOCATE PREPARE p17;

-- 字段已存在时，把备注统一改成中文
ALTER TABLE cc_ticket
    MODIFY COLUMN dispatch_person VARCHAR(64) NULL COMMENT '派单人',
    MODIFY COLUMN dispatch_phone VARCHAR(32) NULL COMMENT '派单人电话',
    MODIFY COLUMN dispatch_at DATETIME NULL COMMENT '派单时间',
    MODIFY COLUMN sign_phone VARCHAR(32) NULL COMMENT '签收人电话',
    MODIFY COLUMN arrive_person VARCHAR(64) NULL COMMENT '进场人',
    MODIFY COLUMN arrive_phone VARCHAR(32) NULL COMMENT '进场人电话',
    MODIFY COLUMN process_at DATETIME NULL COMMENT '处理中开始时间',
    MODIFY COLUMN process_person VARCHAR(64) NULL COMMENT '处理人',
    MODIFY COLUMN process_phone VARCHAR(32) NULL COMMENT '处理人电话',
    MODIFY COLUMN complete_at DATETIME NULL COMMENT '处理完毕时间',
    MODIFY COLUMN complete_person VARCHAR(64) NULL COMMENT '处理完毕人',
    MODIFY COLUMN complete_phone VARCHAR(32) NULL COMMENT '处理完毕人电话',
    MODIFY COLUMN complete_note TEXT NULL COMMENT '处理完毕说明',
    MODIFY COLUMN complete_attachments VARCHAR(2000) NULL COMMENT '处理完毕附件OSS编号',
    MODIFY COLUMN report_phone VARCHAR(32) NULL COMMENT '上报人电话',
    MODIFY COLUMN report_summary TEXT NULL COMMENT '上报总结',
    MODIFY COLUMN closer_phone VARCHAR(32) NULL COMMENT '办结人电话';

UPDATE cc_ticket
SET dispatch_at = COALESCE(submitted_at, create_time)
WHERE handle_path = 'INTERNAL'
  AND dispatch_at IS NULL;
