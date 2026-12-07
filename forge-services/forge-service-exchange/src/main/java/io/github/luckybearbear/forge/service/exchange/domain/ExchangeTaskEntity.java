package io.github.luckybearbear.forge.service.exchange.domain;

import io.github.luckybearbear.forge.platform.data.AbstractTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * 引入引出任务实体——<b>租户表</b>（spec §6.1/§5.3）：继承 {@link AbstractTenantEntity}，
 * {@code @TenantId} 判别式自动过滤/注入；软删除/审计/乐观锁/UUIDv7 主键由基类机制承载。
 *
 * <p><b>纯数据载体</b>：状态迁移（markRunning/bump/finish/cancel）由仓储 @Modifying 查询承担
 * （Task 13 定签名）——分块进度高频 bump 不经过实体加载/乐观锁（无 version 冲突、不触发
 * 全列 UPDATE）；实体侧不设任何状态迁移业务方法，避免旁路直改绕过迁移查询。
 *
 * <p>三个 file_id 均为逻辑引用 exchange_file.id（无物理 FK，跨表运维不因约束锁死）；
 * {@code started_at/finished_at} 由仓储迁移查询写入（PENDING 阶段均为 null）。
 */
@Entity
@Table(name = "exchange_task")
public class ExchangeTaskEntity extends AbstractTenantEntity {

    @Enumerated(EnumType.STRING) // 默认 ORDINAL 会在枚举重排时静默错位，明确按名存储
    @Column(nullable = false, length = 16)
    private ExchangeTaskType type;

    /** 业务模型键（如 "mold"、"org_unit"）：导入解析/导出查询的路由依据。 */
    @Column(name = "model_key", nullable = false, length = 64)
    private String modelKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ExchangeTaskStatus status;

    @Column(name = "processed_rows", nullable = false)
    private long processedRows;

    @Column(name = "success_rows", nullable = false)
    private long successRows;

    @Column(name = "error_rows", nullable = false)
    private long errorRows;

    /** 导入=上传的源文件；导出无源文件。 */
    @Column(name = "source_file_id", length = 36)
    private String sourceFileId;

    /** 导出=生成的结果 Excel；导入可无。 */
    @Column(name = "result_file_id", length = 36)
    private String resultFileId;

    /** 行校验失败的错误清单文件（可选）。 */
    @Column(name = "error_report_file_id", length = 36)
    private String errorReportFileId;

    @Column(name = "error_message", length = 1024)
    private String errorMessage;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    protected ExchangeTaskEntity() {} // JPA

    /** 新建任务（PENDING 起步；三计数列由列默认与基元默认双保险置 0）。 */
    public ExchangeTaskEntity(ExchangeTaskType type, String modelKey) {
        this.type = type;
        this.modelKey = modelKey;
        this.status = ExchangeTaskStatus.PENDING;
    }

    public ExchangeTaskType getType() { return type; }
    public void setType(ExchangeTaskType type) { this.type = type; }
    public String getModelKey() { return modelKey; }
    public void setModelKey(String modelKey) { this.modelKey = modelKey; }
    public ExchangeTaskStatus getStatus() { return status; }
    public void setStatus(ExchangeTaskStatus status) { this.status = status; }
    public long getProcessedRows() { return processedRows; }
    public void setProcessedRows(long processedRows) { this.processedRows = processedRows; }
    public long getSuccessRows() { return successRows; }
    public void setSuccessRows(long successRows) { this.successRows = successRows; }
    public long getErrorRows() { return errorRows; }
    public void setErrorRows(long errorRows) { this.errorRows = errorRows; }
    public String getSourceFileId() { return sourceFileId; }
    public void setSourceFileId(String sourceFileId) { this.sourceFileId = sourceFileId; }
    public String getResultFileId() { return resultFileId; }
    public void setResultFileId(String resultFileId) { this.resultFileId = resultFileId; }
    public String getErrorReportFileId() { return errorReportFileId; }
    public void setErrorReportFileId(String errorReportFileId) { this.errorReportFileId = errorReportFileId; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
}
