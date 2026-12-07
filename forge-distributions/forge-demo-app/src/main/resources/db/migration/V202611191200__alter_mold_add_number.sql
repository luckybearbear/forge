-- mold 业务键（Task 16 引入引出首接入）：导入 UPSERT 按 mold_number 合并；唯一索引限未删除行
-- （软删除行不占号——@SoftDelete 查询自动过滤，重注册同号不被历史行阻塞）。存量行回填 id
-- （demo 数据，id 唯一），NULL 不入部分索引、亦不与回填值冲突。
ALTER TABLE mold ADD COLUMN mold_number VARCHAR(64);
CREATE UNIQUE INDEX uk_mold_tenant_number ON mold (tenant_id, mold_number) WHERE deleted = FALSE;
UPDATE mold SET mold_number = id WHERE mold_number IS NULL; -- 存量行回填（demo 数据，id 唯一）
