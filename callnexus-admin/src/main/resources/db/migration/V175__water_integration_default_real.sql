-- 供水对接默认 REAL

UPDATE cc_water_integration_config
SET mode = 'REAL'
WHERE deleted = 0
  AND (mode IS NULL OR UPPER(mode) = 'MOCK');

ALTER TABLE cc_water_integration_config
    MODIFY COLUMN mode VARCHAR(16) NOT NULL DEFAULT 'REAL' COMMENT 'MOCK|REAL';
