-- 欠费停水独立户号台账 + 菜单
-- 迁移通知里 template_code=ARREARS 且 ACTIVE 的户号子表

CREATE TABLE IF NOT EXISTS cc_water_arrears_outage (
    id                      BIGINT          NOT NULL COMMENT '主键',
    tenant_id               VARCHAR(20)     NOT NULL COMMENT '租户编号',
    account_no              VARCHAR(64)     NOT NULL COMMENT '户号',
    account_name            VARCHAR(128)    NOT NULL COMMENT '用户姓名',
    meter_no                VARCHAR(64)     NOT NULL COMMENT '水表编号',
    arrears_months          INT             NOT NULL COMMENT '欠费月数',
    arrears_period          VARCHAR(64)     NOT NULL COMMENT '欠费周期',
    arrears_amount          DECIMAL(12,2)   NOT NULL COMMENT '欠费合计',
    address                 VARCHAR(512)    NOT NULL COMMENT '用户地址',
    phone                   VARCHAR(32)     NOT NULL COMMENT '联系电话',
    remark                  VARCHAR(255)    NULL COMMENT '备注',
    start_time              DATETIME        NOT NULL COMMENT '列入名单时间（留痕）',
    end_time                DATETIME        NULL COMMENT '通水时间（留痕）',
    status                  VARCHAR(16)     NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE生效中/RESTORED已通水/VOID已作废',
    create_dept             BIGINT          NULL COMMENT '创建部门',
    create_by               BIGINT          NULL COMMENT '创建者',
    create_time             DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by               BIGINT          NULL COMMENT '更新者',
    update_time             DATETIME        NULL COMMENT '更新时间',
    deleted                 TINYINT         NOT NULL DEFAULT 0 COMMENT '删除标志',
    PRIMARY KEY (id),
    KEY idx_arrears_outage_acct (tenant_id, account_no, deleted, status),
    KEY idx_arrears_outage_status (tenant_id, status, start_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='欠费停水户号台账';

INSERT INTO cc_water_arrears_outage (
  id, tenant_id, account_no, account_name, meter_no, arrears_months, arrears_period, arrears_amount,
  address, phone, remark, start_time, end_time, status,
  create_dept, create_by, create_time, update_by, update_time, deleted
)
SELECT
  a.id,
  a.tenant_id,
  a.account_no,
  IFNULL(NULLIF(TRIM(a.account_name), ''), '-'),
  IFNULL(NULLIF(TRIM(a.meter_no), ''), '-'),
  IFNULL(a.arrears_months, 0),
  IFNULL(NULLIF(TRIM(a.arrears_period), ''), '-'),
  IFNULL(a.arrears_amount, 0),
  IFNULL(NULLIF(TRIM(a.address), ''), '-'),
  IFNULL(NULLIF(TRIM(a.phone), ''), '-'),
  a.remark,
  IFNULL(n.start_time, NOW()),
  n.end_time,
  'ACTIVE',
  a.create_dept, a.create_by, IFNULL(a.create_time, NOW()), a.update_by, a.update_time, 0
FROM cc_water_outage_account a
INNER JOIN cc_water_outage_notice n ON n.id = a.notice_id AND IFNULL(n.deleted, 0) = 0
WHERE IFNULL(a.deleted, 0) = 0
  AND n.template_code = 'ARREARS'
  AND n.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM cc_water_arrears_outage x WHERE x.id = a.id);

SET @parent := (
  SELECT parent_id FROM sys_menu
  WHERE component = 'callcenter/water-outage/index'
     OR perms = 'callcenter:water-outage:query'
  ORDER BY menu_id
  LIMIT 1
);
SET @parent := IFNULL(@parent, 0);

SET @menu_id := (
  SELECT menu_id FROM sys_menu
  WHERE component = 'callcenter/water-arrears-outage/index'
  LIMIT 1
);
SET @menu_id := IFNULL(
  @menu_id,
  (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1
   FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$')
);

INSERT INTO sys_menu (
  menu_id, menu_name, parent_id, order_num, path, component, is_frame, is_cache,
  menu_type, visible, status, perms, icon, create_dept, create_by, create_time, remark
)
SELECT
  @menu_id,
  CONVERT(UNHEX('E6ACA0E8B4B9E5819CE6B0B4E5908DE58D95') USING utf8mb4),
  @parent,
  16,
  'water-arrears-outage',
  'callcenter/water-arrears-outage/index',
  1, 0, 'C', '0', '0',
  'callcenter:water-arrears-outage:query',
  'list',
  103, 1, NOW(),
  CONVERT(UNHEX('E6ACA0E8B4B9E5819CE6B0B4E688B7E58FB7E58FB0E8B4A6') USING utf8mb4)
FROM DUAL
WHERE NOT EXISTS (
  SELECT 1 FROM sys_menu
  WHERE component = 'callcenter/water-arrears-outage/index'
);

SET @btn := (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @btn, CONVERT(UNHEX('E69FA5E8AFA2') USING utf8mb4), @menu_id, 1, '', 1, 1, 'F', '0', '0',
       'callcenter:water-arrears-outage:query', '#', 103, 1, NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water-arrears-outage:query' AND menu_type = 'F');

SET @btn := (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @btn, CONVERT(UNHEX('E696B0E5A29E') USING utf8mb4), @menu_id, 2, '', 1, 1, 'F', '0', '0',
       'callcenter:water-arrears-outage:add', '#', 103, 1, NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water-arrears-outage:add');

SET @btn := (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @btn, CONVERT(UNHEX('E4BFAEE694B9') USING utf8mb4), @menu_id, 3, '', 1, 1, 'F', '0', '0',
       'callcenter:water-arrears-outage:edit', '#', 103, 1, NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water-arrears-outage:edit');

SET @btn := (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @btn, CONVERT(UNHEX('E588A0E999A4') USING utf8mb4), @menu_id, 4, '', 1, 1, 'F', '0', '0',
       'callcenter:water-arrears-outage:remove', '#', 103, 1, NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water-arrears-outage:remove');

SET @btn := (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @btn, CONVERT(UNHEX('E5AFBCE585A5') USING utf8mb4), @menu_id, 5, '', 1, 1, 'F', '0', '0',
       'callcenter:water-arrears-outage:import', '#', 103, 1, NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water-arrears-outage:import');

INSERT IGNORE INTO sys_role_menu(role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
CROSS JOIN sys_menu m
WHERE (r.role_key IN ('superadmin', 'admin', 'water_operator', 'operator')
    OR r.role_name LIKE '%admin%')
  AND m.perms IN (
    'callcenter:water-arrears-outage:query',
    'callcenter:water-arrears-outage:add',
    'callcenter:water-arrears-outage:edit',
    'callcenter:water-arrears-outage:remove',
    'callcenter:water-arrears-outage:import'
  );
