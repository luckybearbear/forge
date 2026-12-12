-- 模具管理菜单 seed + 存量 ADMIN 角色授权回填（tenant-admin-console-identity Task 8 =
-- 冻结计划 exchange-web-components Task 3）。菜单行列清单照 V202611190000 的 INSERT，visible TRUE。
-- mold:list 一行兼任 MENU（code 即权限码，唯一索引禁同码两行）——授权面与菜单面单点，
-- Task 7 的 /admin-api/molds 门禁码由此行承载（夹具行 ON CONFLICT (code) DO NOTHING 自动命中）。
-- version 显式赋 0（task8-review I-1）：V202611190000 先例漏列致 seed 行 version=NULL，复现
-- DEFECT-1 乐观锁 NPE（@Version(Long) 首脏更新增量 NPE → 提交期 500，V202611190100 补丁迁移
-- 已文档化该缺陷且只回填其时点存量行、对本迁移新行无效）——照 V202611181300 基线 seed 与
-- Task 7 夹具 INSERT 的既定口径显式带 version=0。
INSERT INTO auth_permission (id, code, name, type, parent_id, path, component, icon, sort, visible, version, created_at, deleted)
VALUES ('perm-node-mold-dir',  'mold-dir',  '模具管理', 'DIR',  NULL,                '/mold',     NULL,             'Coin', 50,  TRUE, 0, now(), FALSE),
       ('perm-node-mold-list', 'mold:list', '模具管理', 'MENU', 'perm-node-mold-dir', '/mold/list', 'demo/mold/index', 'Grid', 110, TRUE, 0, now(), FALSE);

-- 存量租户授权缺口回填（裁缓 v2）：compose forge-pgdata 持久卷下，租户创建时快照授权的
-- 存量 ADMIN 角色迁移后须能看到新菜单/新端点。所有 code='ADMIN' 且未持有的角色补
-- mold-dir/mold:list/mold:import/mold:export 四码的 auth_role_permission 行；
-- gen_random_uuid()::varchar 生成 id；WHERE NOT EXISTS 幂等（重跑/重放不重）；
-- join 限定 p.deleted = FALSE AND r.deleted = FALSE（软删行不参与）。
INSERT INTO auth_role_permission (id, tenant_id, role_id, permission_id, version, created_at, deleted)
SELECT gen_random_uuid()::varchar, r.tenant_id, r.id, p.id, 0, now(), FALSE
FROM auth_role r
JOIN auth_permission p ON p.code IN ('mold-dir', 'mold:list', 'mold:import', 'mold:export')
                       AND p.deleted = FALSE
WHERE r.code = 'ADMIN' AND r.deleted = FALSE
  AND NOT EXISTS (
      SELECT 1 FROM auth_role_permission rp
      WHERE rp.tenant_id = r.tenant_id AND rp.role_id = r.id
        AND rp.permission_id = p.id AND rp.deleted = FALSE);
