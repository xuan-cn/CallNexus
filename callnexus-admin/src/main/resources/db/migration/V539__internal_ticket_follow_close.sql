-- Internal ticket: skip arrival + close judgment fields
SET @c1 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='skip_arrival');
SET @s1 := IF(@c1=0, 'ALTER TABLE cc_ticket ADD COLUMN skip_arrival TINYINT(1) NULL DEFAULT 0 COMMENT ''skip arrival (no site visit)'' AFTER reporter_name', 'SELECT 1');
PREPARE p1 FROM @s1; EXECUTE p1; DEALLOCATE PREPARE p1;

SET @c2 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='arrival_on_time');
SET @s2 := IF(@c2=0, 'ALTER TABLE cc_ticket ADD COLUMN arrival_on_time VARCHAR(32) NULL COMMENT ''arrival timely flag'' AFTER skip_arrival', 'SELECT 1');
PREPARE p2 FROM @s2; EXECUTE p2; DEALLOCATE PREPARE p2;

SET @c3 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='overtime_flag');
SET @s3 := IF(@c3=0, 'ALTER TABLE cc_ticket ADD COLUMN overtime_flag VARCHAR(32) NULL COMMENT ''overtime flag'' AFTER arrival_on_time', 'SELECT 1');
PREPARE p3 FROM @s3; EXECUTE p3; DEALLOCATE PREPARE p3;

SET @c4 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='qualified_flag');
SET @s4 := IF(@c4=0, 'ALTER TABLE cc_ticket ADD COLUMN qualified_flag VARCHAR(32) NULL COMMENT ''qualified flag'' AFTER overtime_flag', 'SELECT 1');
PREPARE p4 FROM @s4; EXECUTE p4; DEALLOCATE PREPARE p4;

SET @c5 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='resent_flag');
SET @s5 := IF(@c5=0, 'ALTER TABLE cc_ticket ADD COLUMN resent_flag VARCHAR(8) NULL COMMENT ''resent flag'' AFTER qualified_flag', 'SELECT 1');
PREPARE p5 FROM @s5; EXECUTE p5; DEALLOCATE PREPARE p5;

SET @c6 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='terminated_flag');
SET @s6 := IF(@c6=0, 'ALTER TABLE cc_ticket ADD COLUMN terminated_flag VARCHAR(8) NULL COMMENT ''terminated flag'' AFTER resent_flag', 'SELECT 1');
PREPARE p6 FROM @s6; EXECUTE p6; DEALLOCATE PREPARE p6;

SET @c7 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='urged_flag');
SET @s7 := IF(@c7=0, 'ALTER TABLE cc_ticket ADD COLUMN urged_flag VARCHAR(8) NULL COMMENT ''urged flag'' AFTER terminated_flag', 'SELECT 1');
PREPARE p7 FROM @s7; EXECUTE p7; DEALLOCATE PREPARE p7;

SET @c8 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='misjudged_flag');
SET @s8 := IF(@c8=0, 'ALTER TABLE cc_ticket ADD COLUMN misjudged_flag VARCHAR(32) NULL COMMENT ''misjudged flag'' AFTER urged_flag', 'SELECT 1');
PREPARE p8 FROM @s8; EXECUTE p8; DEALLOCATE PREPARE p8;

SET @c9 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='work_hours');
SET @s9 := IF(@c9=0, 'ALTER TABLE cc_ticket ADD COLUMN work_hours DECIMAL(10,1) NULL COMMENT ''close work hours'' AFTER misjudged_flag', 'SELECT 1');
PREPARE p9 FROM @s9; EXECUTE p9; DEALLOCATE PREPARE p9;

SET @c10 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='close_satisfaction');
SET @s10 := IF(@c10=0, 'ALTER TABLE cc_ticket ADD COLUMN close_satisfaction VARCHAR(32) NULL COMMENT ''close satisfaction'' AFTER work_hours', 'SELECT 1');
PREPARE p10 FROM @s10; EXECUTE p10; DEALLOCATE PREPARE p10;

SET @c11 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='close_responsibility');
SET @s11 := IF(@c11=0, 'ALTER TABLE cc_ticket ADD COLUMN close_responsibility VARCHAR(32) NULL COMMENT ''close responsibility'' AFTER close_satisfaction', 'SELECT 1');
PREPARE p11 FROM @s11; EXECUTE p11; DEALLOCATE PREPARE p11;

SET @c12 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='close_user_opinion');
SET @s12 := IF(@c12=0, 'ALTER TABLE cc_ticket ADD COLUMN close_user_opinion VARCHAR(1000) NULL COMMENT ''close user opinion'' AFTER close_responsibility', 'SELECT 1');
PREPARE p12 FROM @s12; EXECUTE p12; DEALLOCATE PREPARE p12;

SET @c13 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='close_remark');
SET @s13 := IF(@c13=0, 'ALTER TABLE cc_ticket ADD COLUMN close_remark VARCHAR(1000) NULL COMMENT ''close remark'' AFTER close_user_opinion', 'SELECT 1');
PREPARE p13 FROM @s13; EXECUTE p13; DEALLOCATE PREPARE p13;

SET @c14 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE table_schema=DATABASE() AND table_name='cc_ticket' AND column_name='closer_name');
SET @s14 := IF(@c14=0, 'ALTER TABLE cc_ticket ADD COLUMN closer_name VARCHAR(64) NULL COMMENT ''closer display name'' AFTER close_remark', 'SELECT 1');
PREPARE p14 FROM @s14; EXECUTE p14; DEALLOCATE PREPARE p14;
