-- 测试专用夹具（仅测试 classpath 生效）：exchange 种子迁移 V202611191100 向 auth_permission
-- （授权域集中字典）插入平台级权限点。本模块测试不引 service-authorization——services 互不
-- 依赖、服务模块测试亦不引整套 security（T15 brief 裁定）——故以与 V202611181300 逐字一致的
-- auth_permission DDL 供种子 INSERT 落地；种子 INSERT 列集若变化，本夹具缺失列会令迁移失败，
-- 漂移即时可见。
CREATE TABLE auth_permission (
    id VARCHAR(36) PRIMARY KEY,
    code VARCHAR(64) NOT NULL, name VARCHAR(128) NOT NULL, type VARCHAR(8) NOT NULL,
    version BIGINT, created_by VARCHAR(36), created_at TIMESTAMPTZ, updated_by VARCHAR(36), updated_at TIMESTAMPTZ, deleted BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_auth_permission_code ON auth_permission (code) WHERE deleted = FALSE;
