-- 内部旧单补齐派单人。电话取建单账号手机号，账号未登记时保持为空。
UPDATE cc_ticket t
JOIN sys_user u ON u.user_id = t.create_by AND u.del_flag = '0'
SET t.dispatch_person = COALESCE(NULLIF(TRIM(t.dispatch_person), ''), NULLIF(TRIM(u.nick_name), ''), u.user_name),
    t.dispatch_phone = COALESCE(NULLIF(TRIM(t.dispatch_phone), ''), NULLIF(TRIM(u.phonenumber), ''))
WHERE t.deleted = 0
  AND t.handle_path = 'INTERNAL'
  AND (t.dispatch_person IS NULL OR TRIM(t.dispatch_person) = '');
