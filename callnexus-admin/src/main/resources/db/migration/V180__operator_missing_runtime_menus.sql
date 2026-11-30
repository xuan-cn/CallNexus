-- 操作员补齐坐席日常所需：待办/已办、语音留言、短信、AI工单草稿办理
-- 仍不开放：供水对接、资料导入/分配、表单模板、流程定义、紧急程度配置

SET @op_role = COALESCE(
    (SELECT role_id FROM sys_role WHERE role_key = 'operator' LIMIT 1),
    2096700000000000100
);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT @op_role, m.menu_id
FROM sys_menu m
WHERE @op_role IS NOT NULL
  AND m.menu_id IN (
    -- 工单办理
    11619, -- 我的待办
    11632, -- 我的已办
    2091400000000000016, -- AI工单草稿修改
    2091400000000000017, -- AI工单草稿审核
    2091400000000000018, -- AI工单草稿重新生成
    -- 通话
    9260, -- 语音留言
    9261, -- 语音留言查询
    9265, -- 语音留言处理
    -- 坐席弹屏短信
    2099000000000000171
  )
  AND EXISTS (SELECT 1 FROM sys_menu x WHERE x.menu_id = m.menu_id);
