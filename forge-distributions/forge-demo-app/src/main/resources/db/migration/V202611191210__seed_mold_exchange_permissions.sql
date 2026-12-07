-- 模具引入引出模型级权限点（与平台级 exchange:import/export 双查，spec §7.2）
INSERT INTO auth_permission (id, code, name, type, created_at, version, deleted)
VALUES ('perm-node-mold-import', 'mold:import', '模具-导入', 'BUTTON', now(), 0, FALSE),
       ('perm-node-mold-export', 'mold:export', '模具-导出', 'BUTTON', now(), 0, FALSE);
