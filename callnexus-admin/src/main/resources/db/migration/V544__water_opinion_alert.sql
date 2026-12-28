-- 舆情分析前置预警：规则、台账、菜单

CREATE TABLE IF NOT EXISTS cc_water_opinion_rule (
    id BIGINT NOT NULL COMMENT '主键',
    tenant_id VARCHAR(20) NOT NULL COMMENT '租户编号',
    rule_name VARCHAR(128) NOT NULL COMMENT '规则名称',
    metric_code VARCHAR(32) NOT NULL COMMENT '指标编码',
    window_type VARCHAR(16) NOT NULL COMMENT '统计窗口：H2近2小时，DAY当日',
    group_by VARCHAR(16) NOT NULL DEFAULT 'DISTRICT' COMMENT '分组维度',
    watch_threshold DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '关注阈值',
    warn_threshold DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '预警阈值',
    urgent_threshold DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '紧急阈值',
    rise_rate DECIMAL(10,2) NULL COMMENT '升高比例',
    min_baseline DECIMAL(10,2) NULL COMMENT '最小对比基数',
    enabled TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否启用',
    remark VARCHAR(500) NULL COMMENT '备注',
    create_dept BIGINT NULL COMMENT '创建部门',
    create_by BIGINT NULL COMMENT '创建人',
    create_time DATETIME NULL COMMENT '创建时间',
    update_by BIGINT NULL COMMENT '更新人',
    update_time DATETIME NULL COMMENT '更新时间',
    version INT NOT NULL DEFAULT 0 COMMENT '版本号',
    deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT '删除标记',
    PRIMARY KEY (id),
    KEY idx_opinion_rule_enabled (tenant_id, enabled, metric_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='舆情前置预警规则';

CREATE TABLE IF NOT EXISTS cc_water_opinion_alert (
    id BIGINT NOT NULL COMMENT '主键',
    tenant_id VARCHAR(20) NOT NULL COMMENT '租户编号',
    rule_id BIGINT NOT NULL COMMENT '规则编号',
    rule_name VARCHAR(128) NOT NULL COMMENT '规则名称',
    metric_code VARCHAR(32) NOT NULL COMMENT '指标编码',
    window_type VARCHAR(16) NOT NULL COMMENT '统计窗口：H2近2小时，DAY当日',
    window_start DATETIME NOT NULL COMMENT '窗口开始时间',
    window_end DATETIME NOT NULL COMMENT '窗口结束时间',
    dim_key VARCHAR(191) NOT NULL COMMENT '维度键',
    district VARCHAR(64) NULL COMMENT '片区',
    biz_category VARCHAR(64) NULL COMMENT '业务类别',
    biz_topic VARCHAR(128) NULL COMMENT '业务主题',
    current_value DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '当前值',
    baseline_value DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '对比值',
    change_rate DECIMAL(10,2) NULL COMMENT '变化比例',
    alert_level VARCHAR(16) NOT NULL COMMENT '预警等级：WATCH关注，WARN预警，URGENT紧急',
    status VARCHAR(20) NOT NULL DEFAULT 'OPEN' COMMENT '状态：OPEN未关闭，ACKNOWLEDGED已确认，TRANSFERRED已转办，CLOSED已关闭',
    ticket_count INT NOT NULL DEFAULT 0 COMMENT '关联工单数',
    ticket_ids VARCHAR(2000) NULL COMMENT '关联工单编号列表',
    ticket_nos VARCHAR(2000) NULL COMMENT '关联工单号列表',
    summary VARCHAR(500) NULL COMMENT '预警摘要',
    triggered_at DATETIME NOT NULL COMMENT '触发时间',
    acknowledged_by BIGINT NULL COMMENT '确认人',
    acknowledged_name VARCHAR(64) NULL COMMENT '确认人姓名',
    acknowledged_at DATETIME NULL COMMENT '确认时间',
    transferred_to VARCHAR(64) NULL COMMENT '转办对象',
    transferred_at DATETIME NULL COMMENT '转办时间',
    closed_by BIGINT NULL COMMENT '关闭人',
    closed_name VARCHAR(64) NULL COMMENT '关闭人姓名',
    closed_at DATETIME NULL COMMENT '关闭时间',
    handle_remark VARCHAR(500) NULL COMMENT '处置说明',
    create_dept BIGINT NULL COMMENT '创建部门',
    create_by BIGINT NULL COMMENT '创建人',
    create_time DATETIME NULL COMMENT '创建时间',
    update_by BIGINT NULL COMMENT '更新人',
    update_time DATETIME NULL COMMENT '更新时间',
    version INT NOT NULL DEFAULT 0 COMMENT '版本号',
    deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT '删除标记',
    PRIMARY KEY (id),
    KEY idx_opinion_alert_open (tenant_id, status, alert_level, triggered_at),
    KEY idx_opinion_alert_dim (tenant_id, rule_id, dim_key, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='舆情前置预警台账';

SET @g_stats = 2096700000000000020;
SET @m_opinion = 2096700000000000040;
SET @p_view = 2096700000000000041;
SET @p_scan = 2096700000000000042;
SET @p_handle = 2096700000000000043;
SET @p_config = 2096700000000000044;

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon,
    create_dept, create_by, create_time, update_by, update_time, remark
)
SELECT @m_opinion, '舆情分析前置预警', @g_stats, 4, 'opinion', 'water-hotline/opinion/index', '',
       1, 0, 'C', '0', '0', 'callcenter:water-opinion:view', 'warning', 103, 1, SYSDATE(), NULL, NULL, '工单统计前置预警'
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @g_stats)
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @m_opinion OR (parent_id = @g_stats AND path = 'opinion'));

INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT @p_view, '预警查看', @m_opinion, 1, '', '', '', 1, 0, 'F', '0', '0', 'callcenter:water-opinion:view', '#', 103, 1, SYSDATE(), NULL, NULL, '查看舆情前置预警'
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @m_opinion)
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @p_view);

INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT @p_scan, '立即扫描', @m_opinion, 2, '', '', '', 1, 0, 'F', '0', '0', 'callcenter:water-opinion:scan', '#', 103, 1, SYSDATE(), NULL, NULL, '立即扫描舆情前置预警'
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @m_opinion)
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @p_scan);

INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT @p_handle, '预警处置', @m_opinion, 3, '', '', '', 1, 0, 'F', '0', '0', 'callcenter:water-opinion:handle', '#', 103, 1, SYSDATE(), NULL, NULL, '确认、转办或关闭预警'
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @m_opinion)
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @p_handle);

INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT @p_config, '规则配置', @m_opinion, 4, '', '', '', 1, 0, 'F', '0', '0', 'callcenter:water-opinion:config', '#', 103, 1, SYSDATE(), NULL, NULL, '配置舆情前置预警规则'
WHERE EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @m_opinion)
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = @p_config);

INSERT IGNORE INTO sys_role_menu(role_id, menu_id)
SELECT DISTINCT rm.role_id, m.menu_id
FROM sys_role_menu rm
JOIN sys_menu old_menu ON old_menu.menu_id = rm.menu_id
JOIN sys_menu m ON m.menu_id IN (@m_opinion, @p_view, @p_scan, @p_handle, @p_config)
WHERE old_menu.menu_id = @g_stats
   OR old_menu.perms LIKE 'callcenter:water-hotline:%';

INSERT IGNORE INTO sys_role_menu(role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
CROSS JOIN sys_menu m
WHERE r.role_key IN ('superadmin', 'admin', 'operator', 'bizadmin')
  AND m.menu_id IN (@m_opinion, @p_view, @p_scan, @p_handle, @p_config);
