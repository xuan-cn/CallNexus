-- 供水服务片区：系统管理 → 字典管理 可增删改排序
-- dict_label = 片区显示名（写入工单 district）
-- dict_value = 报表列编码（east/west/...）
-- remark     = scope=traffic,detail;lat=36.584;lng=101.832
--              scope 含 traffic=话务量一览列；含 detail=办理详单列（客户详单无装备园区）

INSERT INTO sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, remark)
SELECT COALESCE((SELECT MAX(dict_id) FROM sys_dict_type), 1000) + 1,
       '000000', '供水服务片区', 'water_district', 103, 1, NOW(),
       '标签=片区名；键值=报表列编码；备注 scope=traffic,detail;lat=;lng='
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type WHERE dict_type = 'water_district' AND tenant_id = '000000');

SET @wd_base := COALESCE((SELECT MAX(dict_code) FROM sys_dict_data), 20000);

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wd_base + 1, '000000', 1, '城东区', 'east', 'water_district', '', 'default', 'N', 103, 1, NOW(), 'scope=traffic,detail;lat=36.584;lng=101.832'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_district' AND dict_value = 'east' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wd_base + 2, '000000', 2, '城西区', 'west', 'water_district', '', 'default', 'N', 103, 1, NOW(), 'scope=traffic,detail;lat=36.632;lng=101.724'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_district' AND dict_value = 'west' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wd_base + 3, '000000', 3, '城北区', 'north', 'water_district', '', 'default', 'N', 103, 1, NOW(), 'scope=traffic,detail;lat=36.678;lng=101.766'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_district' AND dict_value = 'north' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wd_base + 4, '000000', 4, '城南新区', 'south', 'water_district', '', 'default', 'N', 103, 1, NOW(), 'scope=traffic,detail;lat=36.528;lng=101.732'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_district' AND dict_value = 'south' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wd_base + 5, '000000', 5, '经开区', 'jk', 'water_district', '', 'default', 'N', 103, 1, NOW(), 'scope=traffic,detail;lat=36.546;lng=101.868'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_district' AND dict_value = 'jk' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wd_base + 6, '000000', 6, '海湖新区', 'hh', 'water_district', '', 'default', 'N', 103, 1, NOW(), 'scope=traffic,detail;lat=36.652;lng=101.682'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_district' AND dict_value = 'hh' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wd_base + 7, '000000', 7, '生物园区', 'sw', 'water_district', '', 'default', 'N', 103, 1, NOW(), 'scope=traffic,detail;lat=36.724;lng=101.792'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_district' AND dict_value = 'sw' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wd_base + 8, '000000', 8, '装备园区', 'zb', 'water_district', '', 'default', 'N', 103, 1, NOW(), 'scope=traffic;lat=36.498;lng=101.668'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_district' AND dict_value = 'zb' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wd_base + 9, '000000', 9, '多巴', 'db', 'water_district', '', 'default', 'N', 103, 1, NOW(), 'scope=traffic,detail;lat=36.662;lng=101.522'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_district' AND dict_value = 'db' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wd_base + 10, '000000', 10, '其他', 'other', 'water_district', '', 'info', 'Y', 103, 1, NOW(), 'scope=traffic,detail;lat=36.708;lng=101.548'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_district' AND dict_value = 'other' AND tenant_id = '000000');
