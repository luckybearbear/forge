package io.github.luckybearbear.forge.service.exchange.domain;

import io.github.luckybearbear.forge.platform.data.AbstractTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * 引入引出文件实体——<b>租户表</b>（spec §6.1/§5.3）：任务产出的文件登记（源上传/导出结果/
 * 错误清单共用一表，由任务的三个 file_id 列逻辑引用）。
 *
 * <p>{@code storageKey} 为对象存储键（实体化文件本体在 storage-starter 管的对象存储侧，
 * 本表只登记元数据）；继承 {@link AbstractTenantEntity} 得 @TenantId 判别式过滤/注入、
 * 软删除/审计/乐观锁/UUIDv7 主键。
 */
@Entity
@Table(name = "exchange_file")
public class ExchangeFileEntity extends AbstractTenantEntity {

    @Column(name = "storage_key", nullable = false, length = 512)
    private String storageKey;

    @Column(nullable = false, length = 256)
    private String filename;

    @Column(name = "content_type", length = 128)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    protected ExchangeFileEntity() {} // JPA

    public ExchangeFileEntity(String storageKey, String filename, String contentType, long sizeBytes) {
        this.storageKey = storageKey;
        this.filename = filename;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
    }

    public String getStorageKey() { return storageKey; }
    public void setStorageKey(String storageKey) { this.storageKey = storageKey; }
    public String getFilename() { return filename; }
    public void setFilename(String filename) { this.filename = filename; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public void setSizeBytes(long sizeBytes) { this.sizeBytes = sizeBytes; }
}
