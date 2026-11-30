-- 供水回访分流策略：智能体开关 + 动态条件（对齐原示例「回访列表」）
CREATE TABLE IF NOT EXISTS cc_water_visit_policy (
    id BIGINT NOT NULL PRIMARY KEY,
    tenant_id VARCHAR(20) NOT NULL,
    ai_enabled TINYINT(1) NOT NULL DEFAULT 1 COMMENT '智能体回访总开关',
    conditions_json TEXT NULL COMMENT '动态条件 JSON 数组 [{id,text}]',
    trigger_stage VARCHAR(16) NOT NULL DEFAULT 'REPORT' COMMENT 'REPORT=上报后建议分流 RESOLVED=办结后',
    simple_default_callback TINYINT(1) NOT NULL DEFAULT 0 COMMENT '咨询/简易默认是否回访',
    require_visit_before_close TINYINT(1) NOT NULL DEFAULT 0 COMMENT '正式单是否要求回访后再关闭',
    create_dept BIGINT NULL,
    create_by BIGINT NULL,
    create_time DATETIME NULL,
    update_by BIGINT NULL,
    update_time DATETIME NULL,
    version INT NULL DEFAULT 0,
    deleted TINYINT(1) NULL DEFAULT 0,
    UNIQUE KEY uk_water_visit_policy_tenant (tenant_id, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='供水回访分流策略';

-- 菜单：挂在「供水热线」下，名称「业务配置」
SET @wh_root = (SELECT menu_id FROM sys_menu WHERE parent_id = '0' AND path = 'water-hotline' AND menu_type = 'M' LIMIT 1);
SET @wh_root = IFNULL(@wh_root, (SELECT menu_id FROM sys_menu WHERE path = 'water-hotline' AND menu_type = 'M' LIMIT 1));

SET @biz_menu = (SELECT menu_id FROM sys_menu WHERE perms = 'callcenter:water:biz-config' LIMIT 1);
SET @biz_menu = IFNULL(@biz_menu, (SELECT menu_id FROM sys_menu WHERE component = 'callcenter/water-business-config/index' LIMIT 1));
SET @biz_menu = IFNULL(@biz_menu, (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$'));

INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, is_frame, is_cache,
    menu_type, visible, status, perms, icon, create_dept, create_by, create_time, remark)
SELECT @biz_menu, '业务配置', IFNULL(@wh_root, 0), 20, 'business-config', 'callcenter/water-business-config/index', 1, 1,
    'C', '0', '0', 'callcenter:water:biz-config', 'edit', 103, 1, SYSDATE(), '回访分流条件、简易默认回访等业务开关'
WHERE NOT EXISTS (
    SELECT 1 FROM sys_menu
    WHERE perms = 'callcenter:water:biz-config' OR component = 'callcenter/water-business-config/index'
);

-- 若已存在但挂错父级，纠正到供水热线下
UPDATE sys_menu
SET parent_id = IFNULL(@wh_root, parent_id),
    menu_name = '业务配置',
    order_num = 20,
    path = 'business-config',
    visible = '0',
    status = '0'
WHERE perms = 'callcenter:water:biz-config' OR component = 'callcenter/water-business-config/index';

SET @biz_menu = COALESCE(
    (SELECT menu_id FROM sys_menu WHERE perms = 'callcenter:water:biz-config' LIMIT 1),
    (SELECT menu_id FROM sys_menu WHERE component = 'callcenter/water-business-config/index' LIMIT 1)
);

INSERT IGNORE INTO sys_role_menu(role_id, menu_id)
SELECT r.role_id, @biz_menu
FROM sys_role r
WHERE r.role_key IN ('superadmin', 'admin', 'water_operator', 'operator')
   OR r.role_name LIKE '%供水操作%'
   OR r.role_name LIKE '%操作员%';