-- 引入引出域表（spec §6.1/§5.3）：两表均为租户表。
CREATE TABLE exchange_task (
    id VARCHAR(36) PRIMARY KEY, tenant_id VARCHAR(36) NOT NULL,
    type VARCHAR(16) NOT NULL, model_key VARCHAR(64) NOT NULL, status VARCHAR(16) NOT NULL,
    processed_rows BIGINT NOT NULL DEFAULT 0, success_rows BIGINT NOT NULL DEFAULT 0, error_rows BIGINT NOT NULL DEFAULT 0,
    source_file_id VARCHAR(36), result_file_id VARCHAR(36), error_report_file_id VARCHAR(36),
    error_message VARCHAR(1024), started_at TIMESTAMPTZ, finished_at TIMESTAMPTZ,
    version BIGINT, created_by VARCHAR(36), created_at TIMESTAMPTZ, updated_by VARCHAR(36), updated_at TIMESTAMPTZ, deleted BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_exchange_task_tenant_status ON exchange_task (tenant_id, status, created_at) WHERE deleted = FALSE;
CREATE INDEX idx_exchange_task_tenant_creator ON exchange_task (tenant_id, created_by) WHERE deleted = FALSE;

CREATE TABLE exchange_file (
    id VARCHAR(36) PRIMARY KEY, tenant_id VARCHAR(36) NOT NULL,
    storage_key VARCHAR(512) NOT NULL, filename VARCHAR(256) NOT NULL, content_type VARCHAR(128), size_bytes BIGINT NOT NULL DEFAULT 0,
    version BIGINT, created_by VARCHAR(36), created_at TIMESTAMPTZ, updated_by VARCHAR(36), updated_at TIMESTAMPTZ, deleted BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_exchange_file_tenant ON exchange_file (tenant_id) WHERE deleted = FALSE;
