-- 供水热线：操作员角色 + 用户（仅业务菜单）
-- 账号 operator / 密码 666666

SET @op_role = 2096700000000000100;
SET @op_user = 2096700000000000101;

INSERT INTO sys_role (
    role_id, tenant_id, role_name, role_key, role_sort, data_scope,
    menu_check_strictly, dept_check_strictly, status, del_flag,
    create_dept, create_by, create_time, remark
)
SELECT @op_role, '000000', '操作员', 'operator', 20, '1',
       1, 1, '0', '0', 103, 1, SYSDATE(), '供水热线坐席：客户/工单/通话/供水报表'
WHERE NOT EXISTS (SELECT 1 FROM sys_role WHERE role_id = @op_role OR role_key = 'operator');

SET @op_role = COALESCE(
    (SELECT role_id FROM sys_role WHERE role_id = 2096700000000000100 LIMIT 1),
    (SELECT role_id FROM sys_role WHERE role_key = 'operator' LIMIT 1)
);

INSERT INTO sys_user (
    user_id, tenant_id, dept_id, user_name, nick_name, user_type,
    email, phonenumber, sex, avatar, password, status, del_flag,
    login_ip, login_date, create_dept, create_by, create_time, remark
)
SELECT @op_user, '000000', 100, 'operator', '操作员', 'sys_user',
       '', '', '0', NULL,
       '$2a$10$b8yUzN0C71sbz.PhNOCgJe.Tu1yWC3RNrTyjSQ8p1W0.aaUXUJ.Ne',
       '0', '0', '127.0.0.1', SYSDATE(), 103, 1, SYSDATE(), '供水热线操作员'
WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE user_id = @op_user OR user_name = 'operator');

SET @op_user = COALESCE(
    (SELECT user_id FROM sys_user WHERE user_id = 2096700000000000101 LIMIT 1),
    (SELECT user_id FROM sys_user WHERE user_name = 'operator' LIMIT 1)
);

INSERT IGNORE INTO sys_user_role (user_id, role_id) VALUES (@op_user, @op_role);

-- 先清再授，保证只含操作员菜单
DELETE FROM sys_role_menu WHERE role_id = @op_role;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT @op_role, m.menu_id
FROM sys_menu m
WHERE m.menu_id IN (
    -- 客户管理
    2083002869484634113,
    9004,
    9490,
    2091400000000000007,
    -- 工单管理（列表办理，不含流程定义/分类）
    2083003767048912898,
    9005,
    9491,
    2096800000000000126,
    2091400000000000014,
    2091400000000000015,
    -- 通话管理
    2083004791084040194,
    9009,
    9091,
    2096500000000000001,
    -- 供水热线
    2096700000000000000,
    2096700000000000001,
    2096700000000000002,
    2096700000000000003,
    2096700000000000004,
    2096700000000000005,
    2096700000000000006,
    -- 供水业务按钮（认户/推单，不含对接配置页）
    2099000000000000176,
    2099000000000000177
)
AND EXISTS (SELECT 1 FROM sys_menu x WHERE x.menu_id = m.menu_id);
