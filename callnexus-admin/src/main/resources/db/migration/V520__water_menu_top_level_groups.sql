-- Promote 统计报表 / 业务管理 to top-level; hide 供水热线 wrapper.
-- Applied on callhub-xngsj via scripts/promote_water_menu_groups.py.

UPDATE sys_menu
SET parent_id = 0,
    order_num = 12,
    path = 'water-report',
    component = NULL,
    menu_type = 'M',
    visible = '0',
    status = '0',
    icon = 'chart',
    menu_name = '\u7edf\u8ba1\u62a5\u8868'
WHERE menu_id = '2096700000000000020';

UPDATE sys_menu
SET parent_id = 0,
    order_num = 13,
    path = 'water-manage',
    component = NULL,
    menu_type = 'M',
    visible = '0',
    status = '0',
    icon = 'tool',
    menu_name = '\u4e1a\u52a1\u7ba1\u7406'
WHERE menu_id = '2096700000000000021';

UPDATE sys_menu
SET visible = '1',
    status = '1'
WHERE menu_id = '2096700000000000000';
