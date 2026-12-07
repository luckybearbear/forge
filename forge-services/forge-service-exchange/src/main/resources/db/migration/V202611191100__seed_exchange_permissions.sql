-- 引入引出域平台级权限点（spec §7.2；字典归 authorization 域管，本特性仅新增行）
INSERT INTO auth_permission (id, code, name, type, created_at, version, deleted)
VALUES ('perm-node-exch-import', 'exchange:import', '导入任务-发起', 'BUTTON', now(), 0, FALSE),
       ('perm-node-exch-export', 'exchange:export', '导出任务-发起', 'BUTTON', now(), 0, FALSE),
       ('perm-node-exch-task',   'exchange:task:view', '任务中心-查看与下载', 'BUTTON', now(), 0, FALSE);
