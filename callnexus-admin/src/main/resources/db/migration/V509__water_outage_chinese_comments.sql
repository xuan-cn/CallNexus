-- Update water outage table/column comments to Chinese (UTF-8).

ALTER TABLE cc_water_outage_notice COMMENT = '停水通知台账';

ALTER TABLE cc_water_outage_notice
    MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键',
    MODIFY COLUMN tenant_id VARCHAR(20) NOT NULL COMMENT '租户编号',
    MODIFY COLUMN template_code VARCHAR(16) NOT NULL COMMENT '类型：计划/临时/欠费',
    MODIFY COLUMN sub_template VARCHAR(32) NULL COMMENT '临时子类型：维修关阀/加压站清洗',
    MODIFY COLUMN title VARCHAR(200) NOT NULL DEFAULT '' COMMENT '标题',
    MODIFY COLUMN reason VARCHAR(1000) NULL COMMENT '停水事由',
    MODIFY COLUMN source_unit VARCHAR(128) NULL COMMENT '发布单位',
    MODIFY COLUMN start_time DATETIME NULL COMMENT '开始时间',
    MODIFY COLUMN end_time DATETIME NULL COMMENT '预计恢复时间',
    MODIFY COLUMN expected_hours DECIMAL(10, 2) NULL COMMENT '预计小时数',
    MODIFY COLUMN impact_scope VARCHAR(2000) NULL COMMENT '影响范围摘要',
    MODIFY COLUMN geom_json LONGTEXT NULL COMMENT '二级地图范围 GeoJSON',
    MODIFY COLUMN emergency_points_json LONGTEXT NULL COMMENT '应急取水点 JSON',
    MODIFY COLUMN announce_body LONGTEXT NULL COMMENT '公告正文',
    MODIFY COLUMN warm_tips_json LONGTEXT NULL COMMENT '温馨提示 JSON',
    MODIFY COLUMN publish_status VARCHAR(16) NOT NULL DEFAULT 'NONE' COMMENT '发布状态：无/未发布/已发布',
    MODIFY COLUMN published_at DATETIME NULL COMMENT '发布时间',
    MODIFY COLUMN visibility VARCHAR(16) NOT NULL DEFAULT 'INTERNAL' COMMENT '可见范围：对内/对外',
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT '状态：草稿/生效/已通水/作废',
    MODIFY COLUMN extra_json LONGTEXT NULL COMMENT '扩展字段 JSON',
    MODIFY COLUMN account_count INT NOT NULL DEFAULT 0 COMMENT '关联户号数';

ALTER TABLE cc_water_outage_account COMMENT = '停水通知关联户号';

ALTER TABLE cc_water_outage_account
    MODIFY COLUMN id BIGINT NOT NULL COMMENT '主键',
    MODIFY COLUMN tenant_id VARCHAR(20) NOT NULL COMMENT '租户编号',
    MODIFY COLUMN notice_id BIGINT NOT NULL COMMENT '停水通知ID',
    MODIFY COLUMN account_no VARCHAR(64) NOT NULL COMMENT '户号',
    MODIFY COLUMN account_name VARCHAR(128) NULL COMMENT '户名',
    MODIFY COLUMN address VARCHAR(512) NULL COMMENT '地址',
    MODIFY COLUMN remark VARCHAR(255) NULL COMMENT '备注';
