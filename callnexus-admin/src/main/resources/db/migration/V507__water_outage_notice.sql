-- Water outage notice ledger + menu. Menu names via UNHEX; comments UTF-8 Chinese.

CREATE TABLE IF NOT EXISTS cc_water_outage_notice (
    id                      BIGINT          NOT NULL COMMENT '主键',
    tenant_id               VARCHAR(20)     NOT NULL COMMENT '租户编号',
    template_code           VARCHAR(16)     NOT NULL COMMENT '类型：计划/临时/欠费',
    sub_template            VARCHAR(32)     NULL COMMENT '临时子类型：维修关阀/加压站清洗',
    title                   VARCHAR(200)    NOT NULL DEFAULT '' COMMENT '标题',
    reason                  VARCHAR(1000)   NULL COMMENT '停水事由',
    source_unit             VARCHAR(128)    NULL COMMENT '发布单位',
    start_time              DATETIME        NULL COMMENT '开始时间',
    end_time                DATETIME        NULL COMMENT '预计恢复时间',
    expected_hours          DECIMAL(10,2)   NULL COMMENT '预计小时数',
    impact_scope            VARCHAR(2000)   NULL COMMENT '影响范围摘要',
    geom_json               LONGTEXT        NULL COMMENT '二级地图范围 GeoJSON',
    emergency_points_json   LONGTEXT        NULL COMMENT '应急取水点 JSON',
    status                  VARCHAR(16)     NOT NULL DEFAULT 'DRAFT' COMMENT '状态：草稿/生效/已通水/作废',
    extra_json              LONGTEXT        NULL COMMENT '扩展字段 JSON',
    account_count           INT             NOT NULL DEFAULT 0 COMMENT '关联户号数',
    create_dept             BIGINT          NULL,
    create_by               BIGINT          NULL,
    create_time             DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by               BIGINT          NULL,
    update_time             DATETIME        NULL,
    version                 INT             NOT NULL DEFAULT 0,
    deleted                 TINYINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_cc_water_outage_status (tenant_id, status, template_code),
    KEY idx_cc_water_outage_time (tenant_id, start_time, end_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='停水通知台账';

CREATE TABLE IF NOT EXISTS cc_water_outage_account (
    id                      BIGINT          NOT NULL COMMENT '主键',
    tenant_id               VARCHAR(20)     NOT NULL COMMENT '租户编号',
    notice_id               BIGINT          NOT NULL COMMENT '停水通知ID',
    account_no              VARCHAR(64)     NOT NULL COMMENT '户号',
    account_name            VARCHAR(128)    NULL COMMENT '户名',
    address                 VARCHAR(512)    NULL COMMENT '地址',
    remark                  VARCHAR(255)    NULL COMMENT '备注',
    create_dept             BIGINT          NULL,
    create_by               BIGINT          NULL,
    create_time             DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by               BIGINT          NULL,
    update_time             DATETIME        NULL,
    deleted                 TINYINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_cc_water_outage_acct_notice (tenant_id, notice_id, deleted),
    KEY idx_cc_water_outage_acct_no (tenant_id, account_no, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='停水通知关联户号';

SET @wh_root := (
  SELECT menu_id FROM sys_menu
  WHERE path = 'water-hotline' AND menu_type = 'M'
  ORDER BY parent_id ASC
  LIMIT 1
);

SET @outage_menu := (
  SELECT menu_id FROM sys_menu
  WHERE perms = 'callcenter:water-outage:query'
     OR component = 'callcenter/water-outage/index'
  LIMIT 1
);
SET @outage_menu := IFNULL(
  @outage_menu,
  (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1
   FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$')
);

INSERT INTO sys_menu (
  menu_id, menu_name, parent_id, order_num, path, component, is_frame, is_cache,
  menu_type, visible, status, perms, icon, create_dept, create_by, create_time, remark
)
SELECT
  @outage_menu,
  CONVERT(UNHEX('E5819CE6B0B4E7AEA1E79086') USING utf8mb4),
  IFNULL(@wh_root, 0),
  15,
  'water-outage',
  'callcenter/water-outage/index',
  1, 1, 'C', '0', '0',
  'callcenter:water-outage:query',
  'warning',
  103, 1, SYSDATE(),
  'planned/temporary/arrears outage notices'
WHERE NOT EXISTS (
  SELECT 1 FROM sys_menu
  WHERE perms = 'callcenter:water-outage:query'
     OR component = 'callcenter/water-outage/index'
);

SET @outage_menu := COALESCE(
  (SELECT menu_id FROM sys_menu WHERE perms = 'callcenter:water-outage:query' LIMIT 1),
  (SELECT menu_id FROM sys_menu WHERE component = 'callcenter/water-outage/index' LIMIT 1)
);

UPDATE sys_menu
SET parent_id = IFNULL(@wh_root, parent_id),
    menu_name = CONVERT(UNHEX('E5819CE6B0B4E7AEA1E79086') USING utf8mb4),
    order_num = 15,
    path = 'water-outage',
    component = 'callcenter/water-outage/index',
    visible = '0',
    status = '0'
WHERE menu_id = @outage_menu;

SET @btn := (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @btn, CONVERT(UNHEX('E69FA5E8AFA2') USING utf8mb4), @outage_menu, 1, '', 1, 1, 'F', '0', '0',
       'callcenter:water-outage:query', '#', 103, 1, SYSDATE()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water-outage:query' AND menu_type = 'F');

SET @btn := (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @btn, CONVERT(UNHEX('E696B0E5A29E') USING utf8mb4), @outage_menu, 2, '', 1, 1, 'F', '0', '0',
       'callcenter:water-outage:add', '#', 103, 1, SYSDATE()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water-outage:add');

SET @btn := (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @btn, CONVERT(UNHEX('E4BFAEE694B9') USING utf8mb4), @outage_menu, 3, '', 1, 1, 'F', '0', '0',
       'callcenter:water-outage:edit', '#', 103, 1, SYSDATE()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water-outage:edit');

SET @btn := (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @btn, CONVERT(UNHEX('E588A0E999A4') USING utf8mb4), @outage_menu, 4, '', 1, 1, 'F', '0', '0',
       'callcenter:water-outage:remove', '#', 103, 1, SYSDATE()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water-outage:remove');

SET @btn := (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @btn, CONVERT(UNHEX('E5AFBCE585A5') USING utf8mb4), @outage_menu, 5, '', 1, 1, 'F', '0', '0',
       'callcenter:water-outage:import', '#', 103, 1, SYSDATE()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water-outage:import');

INSERT IGNORE INTO sys_role_menu(role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
CROSS JOIN sys_menu m
WHERE (r.role_key IN ('superadmin', 'admin', 'water_operator', 'operator')
    OR r.role_name LIKE CONCAT('%', CONVERT(UNHEX('E4BE9BE6B0B4E6938DE4BD9C') USING utf8mb4), '%')
    OR r.role_name LIKE CONCAT('%', CONVERT(UNHEX('E6938DE4BD9CE59198') USING utf8mb4), '%'))
  AND m.perms IN (
    'callcenter:water-outage:query',
    'callcenter:water-outage:add',
    'callcenter:water-outage:edit',
    'callcenter:water-outage:remove',
    'callcenter:water-outage:import'
  );
