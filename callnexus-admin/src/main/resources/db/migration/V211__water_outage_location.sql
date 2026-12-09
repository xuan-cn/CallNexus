CREATE TABLE IF NOT EXISTS cc_water_outage_location (
    tenant_id      VARCHAR(20)  NOT NULL,
    notice_id      BIGINT       NOT NULL,
    location_key   VARCHAR(128) NOT NULL,
    lookup_name    VARCHAR(160) NOT NULL,
    PRIMARY KEY (tenant_id, notice_id, location_key, lookup_name),
    KEY idx_water_outage_location_lookup (tenant_id, lookup_name, location_key, notice_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
