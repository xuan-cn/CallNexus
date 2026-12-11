-- 欠费停水按状态生效（ACTIVE 直至缴费后通水）
-- start_time / end_time 仅作留痕，通水时写入 end_time

ALTER TABLE cc_water_arrears_outage
  MODIFY COLUMN start_time DATETIME NULL COMMENT '列入名单时间（留痕）',
  MODIFY COLUMN end_time DATETIME NULL COMMENT '通水时间（留痕）';
