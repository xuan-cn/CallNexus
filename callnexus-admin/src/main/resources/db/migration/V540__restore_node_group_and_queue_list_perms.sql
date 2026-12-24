-- 节点组、呼叫队列的列表权限原先挂在菜单上，后来菜单 perms 被清空，
-- 只剩查询/新增/修改/删除按钮。IVR 流程页加载节点组和队列时会按 list 权限校验。
UPDATE sys_menu
SET perms = 'callcenter:freeswitch-node-group:list'
WHERE menu_id = 9110
  AND (perms IS NULL OR perms = '');

UPDATE sys_menu
SET perms = 'callcenter:call-queue:list'
WHERE menu_id = 9140
  AND (perms IS NULL OR perms = '');
