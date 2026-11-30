-- 西宁供水对接：配置、二级工单状态、咨询流水；工单补报表维度列

ALTER TABLE cc_ticket
    ADD COLUMN ticket_kind VARCHAR(16) NULL COMMENT 'formal=推二级, simple=直接办结' AFTER template_id,
    ADD COLUMN biz_category VARCHAR(32) NULL COMMENT '一级业务类别' AFTER ticket_kind,
    ADD COLUMN biz_topic VARCHAR(64) NULL COMMENT '二级业务主题' AFTER biz_category,
    ADD COLUMN district VARCHAR(32) NULL COMMENT '片区' AFTER biz_topic,
    ADD COLUMN account_no VARCHAR(64) NULL COMMENT '供水户号' AFTER district,
    ADD COLUMN assign_dept_code VARCHAR(64) NULL COMMENT '建议/转办部门编码' AFTER account_no,
    ADD COLUMN assign_dept_name VARCHAR(128) NULL COMMENT '建议/转办部门名称' AFTER assign_dept_code,
    ADD COLUMN external_ticket_no VARCHAR(64) NULL COMMENT '客户二级工单号' AFTER assign_dept_name,
    ADD COLUMN outage_hit TINYINT NULL COMMENT '建单时是否命中停水 0/1' AFTER external_ticket_no,
    ADD KEY idx_cc_ticket_account (tenant_id, account_no),
    ADD KEY idx_cc_ticket_external (tenant_id, external_ticket_no),
    ADD KEY idx_cc_ticket_water_dims (tenant_id, biz_category, biz_topic, district),
    ADD KEY idx_cc_ticket_assign_dept (tenant_id, assign_dept_code, ticket_status);

CREATE TABLE cc_water_integration_config (
    id                  BIGINT          NOT NULL COMMENT '主键',
    tenant_id           VARCHAR(20)     NOT NULL COMMENT '租户',
    mode                VARCHAR(16)     NOT NULL DEFAULT 'MOCK' COMMENT 'MOCK|REAL',
    base_url            VARCHAR(512)    NOT NULL DEFAULT '' COMMENT '客户网关 Base URL',
    timeout_ms          INT             NOT NULL DEFAULT 8000 COMMENT '超时毫秒',
    auth_type           VARCHAR(16)     NOT NULL DEFAULT 'BEARER' COMMENT 'NONE|BEARER|API_KEY',
    auth_secret         VARCHAR(2048)   NULL COMMENT '出站鉴权密钥(可加密)',
    callback_secret     VARCHAR(2048)   NULL COMMENT '客户回调验签密钥(可加密)',
    endpoints_json      LONGTEXT        NULL COMMENT '8接口 path/启停 JSON',
    create_dept         BIGINT          NULL,
    create_by           BIGINT          NULL,
    create_time         DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by           BIGINT          NULL,
    update_time         DATETIME        NULL,
    version             INT             NOT NULL DEFAULT 0,
    deleted             TINYINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_cc_water_config_tenant (tenant_id, deleted)
) ENGINE=InnoDB COMMENT='供水客户对接配置';

CREATE TABLE cc_water_ticket_dispatch (
    id                          BIGINT          NOT NULL COMMENT '主键',
    tenant_id                   VARCHAR(20)     NOT NULL COMMENT '租户',
    ticket_id                   BIGINT          NULL COMMENT '平台工单ID',
    ticket_no                   VARCHAR(32)     NOT NULL COMMENT '平台工单号',
    external_ticket_no          VARCHAR(64)     NOT NULL COMMENT '客户二级工单号',
    dispatch_status             VARCHAR(32)     NOT NULL DEFAULT '待签收' COMMENT '二级办理状态',
    sign_dept                   VARCHAR(128)    NULL,
    sign_person                 VARCHAR(64)     NULL,
    sign_time                   DATETIME        NULL,
    assign_time                 DATETIME        NULL,
    responsible_person          VARCHAR(64)     NULL,
    responsible_phone           VARCHAR(32)     NULL,
    expected_arrival_time       DATETIME        NULL,
    expected_arrival_note       VARCHAR(255)    NULL,
    actual_arrival_time         DATETIME        NULL,
    actual_arrival_system_time  DATETIME        NULL,
    event_cause                 VARCHAR(512)    NULL,
    handle_measure              VARCHAR(1024)   NULL,
    handle_result               VARCHAR(1024)   NULL,
    attachments                 VARCHAR(1024)   NULL,
    report_time                 DATETIME        NULL,
    reporter                    VARCHAR(64)     NULL,
    arrival_on_time             VARCHAR(16)     NULL COMMENT '及时|未及时',
    overtime                    VARCHAR(16)     NULL COMMENT '未超时|超时',
    qualified                   VARCHAR(16)     NULL COMMENT '合格|不合格',
    resent                      VARCHAR(8)      NULL COMMENT '否|是',
    is_terminated               VARCHAR(8)      NULL COMMENT '否|是',
    urged                       VARCHAR(8)      NULL COMMENT '否|是',
    misjudged                   VARCHAR(16)     NULL COMMENT '没有误判|有误判',
    close_time                  DATETIME        NULL,
    closer                      VARCHAR(64)     NULL,
    work_hours                  DECIMAL(10,2)   NULL,
    satisfaction                VARCHAR(16)     NULL COMMENT '未评价|满意|不满意',
    responsibility              VARCHAR(16)     NULL COMMENT '我方|用户方',
    user_opinion                VARCHAR(1024)   NULL,
    remark                      VARCHAR(1024)   NULL,
    pushed_at                   DATETIME        NULL COMMENT '推送成功时间',
    last_callback_at            DATETIME        NULL COMMENT '末次回调时间',
    last_query_at               DATETIME        NULL COMMENT '末次补偿查询时间',
    events_json                 LONGTEXT        NULL COMMENT '催办/重发等事件',
    raw_json                    LONGTEXT        NULL COMMENT '末次回调/查询原文',
    create_dept                 BIGINT          NULL,
    create_by                   BIGINT          NULL,
    create_time                 DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by                   BIGINT          NULL,
    update_time                 DATETIME        NULL,
    version                     INT             NOT NULL DEFAULT 0,
    deleted                     TINYINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_cc_water_dispatch_ext (tenant_id, external_ticket_no, deleted),
    KEY idx_cc_water_dispatch_ticket (tenant_id, ticket_no),
    KEY idx_cc_water_dispatch_ticket_id (tenant_id, ticket_id),
    KEY idx_cc_water_dispatch_status (tenant_id, dispatch_status, update_time)
) ENGINE=InnoDB COMMENT='供水二级工单办理状态';

CREATE TABLE cc_water_query_log (
    id                  BIGINT          NOT NULL COMMENT '主键',
    tenant_id           VARCHAR(20)     NOT NULL COMMENT '租户',
    source_call_id      VARCHAR(64)     NULL COMMENT '来源通话',
    phone               VARCHAR(32)     NULL COMMENT '来电号码',
    account_no          VARCHAR(64)     NULL COMMENT '户号',
    query_type          VARCHAR(32)     NOT NULL COMMENT 'accountByPhone|billing|outage|accountProfile',
    district            VARCHAR(32)     NULL COMMENT '片区快照',
    result_code         VARCHAR(64)     NULL COMMENT '结果码/摘要',
    hit                 TINYINT         NULL COMMENT '是否命中有效数据 0/1',
    agent_user_id       BIGINT          NULL COMMENT '坐席用户',
    elapsed_ms          INT             NULL COMMENT '耗时',
    detail_json         LONGTEXT        NULL COMMENT '可选摘要 JSON',
    create_dept         BIGINT          NULL,
    create_by           BIGINT          NULL,
    create_time         DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by           BIGINT          NULL,
    update_time         DATETIME        NULL,
    PRIMARY KEY (id),
    KEY idx_cc_water_query_time (tenant_id, query_type, create_time),
    KEY idx_cc_water_query_call (tenant_id, source_call_id),
    KEY idx_cc_water_query_account (tenant_id, account_no, create_time)
) ENGINE=InnoDB COMMENT='供水咨询/查询流水(支撑未建单话务统计)';

-- 菜单与权限
SET @water_menu = (SELECT menu_id FROM sys_menu WHERE perms = 'callcenter:water:view' LIMIT 1);
SET @water_menu = IFNULL(@water_menu, (SELECT menu_id FROM sys_menu WHERE component = 'callcenter/water-integration/index' LIMIT 1));
SET @water_menu = IFNULL(@water_menu, (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$'));

INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, is_frame, is_cache,
    menu_type, visible, status, perms, icon, create_dept, create_by, create_time, remark)
SELECT @water_menu, '供水对接', 0, 13, 'water-integration', 'callcenter/water-integration/index', 1, 1,
    'C', '0', '0', 'callcenter:water:view', 'tool', 103, 1, SYSDATE(), '西宁供水客户接口对接配置'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water:view' OR component = 'callcenter/water-integration/index');

SET @water_menu = COALESCE(
    (SELECT menu_id FROM sys_menu WHERE perms = 'callcenter:water:view' LIMIT 1),
    (SELECT menu_id FROM sys_menu WHERE component = 'callcenter/water-integration/index' LIMIT 1)
);

SET @m1 = (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @m1, '供水配置查询', @water_menu, 1, '', 1, 1, 'F', '0', '0', 'callcenter:water:config:query', '#', 103, 1, SYSDATE()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water:config:query');

SET @m2 = (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @m2, '供水配置修改', @water_menu, 2, '', 1, 1, 'F', '0', '0', 'callcenter:water:config:edit', '#', 103, 1, SYSDATE()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water:config:edit');

SET @m3 = (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @m3, '供水接口试调', @water_menu, 3, '', 1, 1, 'F', '0', '0', 'callcenter:water:probe', '#', 103, 1, SYSDATE()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water:probe');

SET @m4 = (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @m4, '供水业务查询', @water_menu, 4, '', 1, 1, 'F', '0', '0', 'callcenter:water:query', '#', 103, 1, SYSDATE()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water:query');

SET @m5 = (SELECT COALESCE(MAX(CAST(menu_id AS UNSIGNED)), 10000) + 1 FROM sys_menu WHERE CAST(menu_id AS CHAR) REGEXP '^[0-9]+$');
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, is_frame, is_cache, menu_type, visible,
    status, perms, icon, create_dept, create_by, create_time)
SELECT @m5, '供水二级推送', @water_menu, 5, '', 1, 1, 'F', '0', '0', 'callcenter:water:dispatch', '#', 103, 1, SYSDATE()
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms = 'callcenter:water:dispatch');

INSERT IGNORE INTO sys_role_menu(role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
CROSS JOIN sys_menu m
WHERE r.role_key IN ('superadmin', 'admin')
  AND m.perms IN (
    'callcenter:water:view',
    'callcenter:water:config:query',
    'callcenter:water:config:edit',
    'callcenter:water:probe',
    'callcenter:water:query',
    'callcenter:water:dispatch'
  );
