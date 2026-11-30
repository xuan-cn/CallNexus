-- 供水回访分流词典：来电来源、匹配短语、人工提示词、默认示例条件（可在系统字典维护）

-- 1) 来电来源
INSERT INTO sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, remark)
SELECT COALESCE((SELECT MAX(dict_id) FROM sys_dict_type), 1000) + 1,
       '000000', '供水来电来源', 'water_call_source', 103, 1, NOW(),
       'dict_value=来源码；dict_label=展示名；remark=aliases=别名1,别名2'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type WHERE dict_type = 'water_call_source' AND tenant_id = '000000');

SET @wcs = (SELECT COALESCE(MAX(dict_code), 20000) FROM sys_dict_data);

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wcs + 1, '000000', 1, '用户来电', 'USER', 'water_call_source', '', 'default', 'Y', 103, 1, NOW(), 'aliases=用户来电'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_call_source' AND dict_value = 'USER' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wcs + 2, '000000', 2, '12345转办', 'GOV_12345', 'water_call_source', '', 'primary', 'N', 103, 1, NOW(), 'aliases=12345,12345转办'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_call_source' AND dict_value = 'GOV_12345' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wcs + 3, '000000', 3, '媒体来电', 'MEDIA', 'water_call_source', '', 'warning', 'N', 103, 1, NOW(), 'aliases=媒体,媒体来电'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_call_source' AND dict_value = 'MEDIA' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wcs + 4, '000000', 4, '部门反馈', 'DEPT', 'water_call_source', '', 'info', 'N', 103, 1, NOW(), 'aliases=部门反馈,部门'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_call_source' AND dict_value = 'DEPT' AND tenant_id = '000000');

-- 2) 条件匹配短语：dict_label=条件里出现的词；remark 描述命中规则
INSERT INTO sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, remark)
SELECT COALESCE((SELECT MAX(dict_id) FROM sys_dict_type), 1000) + 1,
       '000000', '供水回访匹配短语', 'water_visit_phrase', 103, 1, NOW(),
       'remark uses pipe separator: field=urgency|names=..|codes=..'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type WHERE dict_type = 'water_visit_phrase' AND tenant_id = '000000');

SET @wvp = (SELECT COALESCE(MAX(dict_code), 21000) FROM sys_dict_data);

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 1, '000000', 10, '非常紧急', 'urgency_critical', 'water_visit_phrase', '', 'danger', 'N', 103, 1, NOW(),
       'field=urgency|names=非常紧急|codes=CRITICAL,EMERGENCY'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'urgency_critical' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 2, '000000', 20, '特急', 'urgency_special', 'water_visit_phrase', '', 'danger', 'N', 103, 1, NOW(),
       'field=urgency|names=特急'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'urgency_special' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 3, '000000', 30, '紧急', 'urgency_urgent', 'water_visit_phrase', '', 'warning', 'N', 103, 1, NOW(),
       'field=urgency|names=紧急,非常紧急,特急|codes=URGENT,EMERGENCY,CRITICAL'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'urgency_urgent' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 4, '000000', 40, '12345转办', 'source_12345_full', 'water_visit_phrase', '', 'primary', 'N', 103, 1, NOW(),
       'field=callSource|codes=GOV_12345|labels=12345转办'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'source_12345_full' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 5, '000000', 50, '媒体来电', 'source_media_full', 'water_visit_phrase', '', 'warning', 'N', 103, 1, NOW(),
       'field=callSource|codes=MEDIA|labels=媒体来电'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'source_media_full' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 6, '000000', 60, '部门反馈', 'source_dept_full', 'water_visit_phrase', '', 'info', 'N', 103, 1, NOW(),
       'field=callSource|codes=DEPT|labels=部门反馈'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'source_dept_full' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 7, '000000', 70, '用户来电', 'source_user_full', 'water_visit_phrase', '', 'default', 'N', 103, 1, NOW(),
       'field=callSource|codes=USER|labels=用户来电'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'source_user_full' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 8, '000000', 80, '12345', 'source_12345', 'water_visit_phrase', '', 'primary', 'N', 103, 1, NOW(),
       'field=callSource|codes=GOV_12345|contains=12345'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'source_12345' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 9, '000000', 90, '媒体', 'source_media', 'water_visit_phrase', '', 'warning', 'N', 103, 1, NOW(),
       'field=callSource|codes=MEDIA|contains=媒体'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'source_media' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 10, '000000', 100, '投诉', 'biz_complaint', 'water_visit_phrase', '', 'danger', 'N', 103, 1, NOW(),
       'field=bizCategory|categories=业务投诉|topicContains=投诉'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'biz_complaint' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 11, '000000', 110, '报修', 'biz_repair', 'water_visit_phrase', '', 'warning', 'N', 103, 1, NOW(),
       'field=bizCategory|categories=业务报修'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'biz_repair' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 12, '000000', 120, '咨询', 'biz_consult', 'water_visit_phrase', '', 'success', 'N', 103, 1, NOW(),
       'field=bizCategory|categories=业务咨询'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'biz_consult' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvp + 13, '000000', 130, '手机号', 'caller_mobile', 'water_visit_phrase', '', 'info', 'N', 103, 1, NOW(),
       'field=mobile'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_phrase' AND dict_value = 'caller_mobile' AND tenant_id = '000000');

-- 3) 「先人工」类提示词：命中短语且含这些词 → 条件表示要分流到人工
INSERT INTO sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, remark)
SELECT COALESCE((SELECT MAX(dict_id) FROM sys_dict_type), 1000) + 1,
       '000000', '供水回访人工提示词', 'water_visit_manual_hint', 103, 1, NOW(),
       'dict_label 为条件文本中表示「走人工」的词，如：先人工、转人工'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type WHERE dict_type = 'water_visit_manual_hint' AND tenant_id = '000000');

SET @wvm = (SELECT COALESCE(MAX(dict_code), 22000) FROM sys_dict_data);

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 1, '000000', 1, '先人工', 'hint_manual_first', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_manual_first' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 2, '000000', 2, '转人工', 'hint_transfer', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_transfer' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 3, '000000', 3, '人工处理', 'hint_handle', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_handle' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 4, '000000', 4, '人工判断', 'hint_judge', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_judge' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 5, '000000', 5, '人工回访', 'hint_callback', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_callback' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 6, '000000', 6, '不走', 'hint_skip', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_skip' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 7, '000000', 7, '不进入', 'hint_not_enter', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_not_enter' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 8, '000000', 8, '不能走', 'hint_cannot', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_cannot' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 9, '000000', 9, '不可以', 'hint_forbid', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_forbid' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 10, '000000', 10, '除外', 'hint_except', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_except' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 11, '000000', 11, '不包括', 'hint_exclude', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_exclude' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 12, '000000', 12, '不等于', 'hint_ne', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_ne' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 13, '000000', 13, '不是', 'hint_not', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_not' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 14, '000000', 14, '不含', 'hint_without', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_without' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 15, '000000', 15, '不包含', 'hint_not_contain', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_not_contain' AND tenant_id = '000000');
INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvm + 16, '000000', 16, '不要', 'hint_dont', 'water_visit_manual_hint', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_manual_hint' AND dict_value = 'hint_dont' AND tenant_id = '000000');

-- 4) 新建策略时的默认/示例条件
INSERT INTO sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, remark)
SELECT COALESCE((SELECT MAX(dict_id) FROM sys_dict_type), 1000) + 1,
       '000000', '供水回访示例条件', 'water_visit_sample_condition', 103, 1, NOW(),
       'dict_value=条件ID；dict_label=示例文案；用于新建策略默认值与页面快捷芯片'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type WHERE dict_type = 'water_visit_sample_condition' AND tenant_id = '000000');

SET @wvs = (SELECT COALESCE(MAX(dict_code), 23000) FROM sys_dict_data);

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvs + 1, '000000', 1, '非常紧急的先人工', 'c1', 'water_visit_sample_condition', '', 'default', 'Y', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_sample_condition' AND dict_value = 'c1' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvs + 2, '000000', 2, '12345的单子先人工', 'c2', 'water_visit_sample_condition', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_sample_condition' AND dict_value = 'c2' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvs + 3, '000000', 3, '媒体来电先人工', 'c3', 'water_visit_sample_condition', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_sample_condition' AND dict_value = 'c3' AND tenant_id = '000000');

INSERT INTO sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, remark)
SELECT @wvs + 4, '000000', 4, '联系电话必须是手机号', 'c4', 'water_visit_sample_condition', '', 'default', 'N', 103, 1, NOW(), NULL
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data WHERE dict_type = 'water_visit_sample_condition' AND dict_value = 'c4' AND tenant_id = '000000');
