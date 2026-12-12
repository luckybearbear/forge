-- 任务中心菜单翻转（tenant-admin-console-identity Task 8 = 冻结计划 exchange-web-components Task 3）：
-- exchange:task:view 既有 BUTTON 行（exchange 域 V202611191100 seed，id perm-node-exch-task）UPDATE
-- 补菜单列 + 显式 type='MENU' 翻转——visibleMenus 只认 MENU 型，漏翻=菜单对所有人不可见且无测试红
-- （Review Focus 5）；照 role:manage 先例（V202611190000），该先例实际含 SET type='MENU'，
-- 冻结文本漏写，本迁移显式补正。既有授权关系不动，菜单列即生效。
UPDATE auth_permission
SET type = 'MENU', parent_id = 'perm-node-dir-sys', path = '/exchange/tasks',
    component = 'exchange/task/index', icon = 'Tickets', sort = 130
WHERE code = 'exchange:task:view' AND deleted = FALSE;
