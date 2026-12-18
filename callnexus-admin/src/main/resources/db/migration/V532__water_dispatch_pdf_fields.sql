-- water dispatch fields: pending sign dept / assign dept / expected arrival system time
ALTER TABLE cc_water_ticket_dispatch
  ADD COLUMN pending_sign_dept VARCHAR(128) NULL COMMENT 'pending sign dept' AFTER dispatch_status,
  ADD COLUMN assign_dept VARCHAR(128) NULL COMMENT 'assign dept' AFTER sign_time,
  ADD COLUMN expected_arrival_system_time DATETIME NULL COMMENT 'expected arrival system time' AFTER expected_arrival_note;
