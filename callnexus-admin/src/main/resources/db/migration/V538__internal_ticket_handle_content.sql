-- Internal ticket handle-content fields (align secondary 办理内容)

SET @c1 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='sign_person');
SET @s1 := IF(@c1=0, 'ALTER TABLE cc_ticket ADD COLUMN sign_person VARCHAR(64) NULL COMMENT ''internal sign person'' AFTER arrival_attachments', 'SELECT 1');
PREPARE p1 FROM @s1; EXECUTE p1; DEALLOCATE PREPARE p1;

SET @c2 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='sign_time');
SET @s2 := IF(@c2=0, 'ALTER TABLE cc_ticket ADD COLUMN sign_time DATETIME NULL COMMENT ''internal sign time'' AFTER sign_person', 'SELECT 1');
PREPARE p2 FROM @s2; EXECUTE p2; DEALLOCATE PREPARE p2;

SET @c3 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='assign_time');
SET @s3 := IF(@c3=0, 'ALTER TABLE cc_ticket ADD COLUMN assign_time DATETIME NULL COMMENT ''internal assign time'' AFTER sign_time', 'SELECT 1');
PREPARE p3 FROM @s3; EXECUTE p3; DEALLOCATE PREPARE p3;

SET @c4 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='responsible_phone');
SET @s4 := IF(@c4=0, 'ALTER TABLE cc_ticket ADD COLUMN responsible_phone VARCHAR(32) NULL COMMENT ''internal responsible phone'' AFTER assign_time', 'SELECT 1');
PREPARE p4 FROM @s4; EXECUTE p4; DEALLOCATE PREPARE p4;

SET @c5 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='expected_arrival_at');
SET @s5 := IF(@c5=0, 'ALTER TABLE cc_ticket ADD COLUMN expected_arrival_at DATETIME NULL COMMENT ''internal expected arrival'' AFTER responsible_phone', 'SELECT 1');
PREPARE p5 FROM @s5; EXECUTE p5; DEALLOCATE PREPARE p5;

SET @c6 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='expected_arrival_system_at');
SET @s6 := IF(@c6=0, 'ALTER TABLE cc_ticket ADD COLUMN expected_arrival_system_at DATETIME NULL COMMENT ''internal expected arrival system time'' AFTER expected_arrival_at', 'SELECT 1');
PREPARE p6 FROM @s6; EXECUTE p6; DEALLOCATE PREPARE p6;

SET @c7 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='actual_arrival_system_at');
SET @s7 := IF(@c7=0, 'ALTER TABLE cc_ticket ADD COLUMN actual_arrival_system_at DATETIME NULL COMMENT ''internal actual arrival system time'' AFTER expected_arrival_system_at', 'SELECT 1');
PREPARE p7 FROM @s7; EXECUTE p7; DEALLOCATE PREPARE p7;

SET @c8 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='event_cause');
SET @s8 := IF(@c8=0, 'ALTER TABLE cc_ticket ADD COLUMN event_cause TEXT NULL COMMENT ''internal event cause'' AFTER actual_arrival_system_at', 'SELECT 1');
PREPARE p8 FROM @s8; EXECUTE p8; DEALLOCATE PREPARE p8;

SET @c9 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='handle_measure');
SET @s9 := IF(@c9=0, 'ALTER TABLE cc_ticket ADD COLUMN handle_measure TEXT NULL COMMENT ''internal handle measure'' AFTER event_cause', 'SELECT 1');
PREPARE p9 FROM @s9; EXECUTE p9; DEALLOCATE PREPARE p9;

SET @c10 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='report_time');
SET @s10 := IF(@c10=0, 'ALTER TABLE cc_ticket ADD COLUMN report_time DATETIME NULL COMMENT ''internal report time'' AFTER handle_measure', 'SELECT 1');
PREPARE p10 FROM @s10; EXECUTE p10; DEALLOCATE PREPARE p10;

SET @c11 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='reporter_name');
SET @s11 := IF(@c11=0, 'ALTER TABLE cc_ticket ADD COLUMN reporter_name VARCHAR(64) NULL COMMENT ''internal reporter'' AFTER report_time', 'SELECT 1');
PREPARE p11 FROM @s11; EXECUTE p11; DEALLOCATE PREPARE p11;
