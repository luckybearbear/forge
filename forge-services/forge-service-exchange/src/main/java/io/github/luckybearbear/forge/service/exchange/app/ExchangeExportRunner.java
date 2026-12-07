package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.contract.exchange.ExchangeTaskCompleted;
import io.github.luckybearbear.forge.platform.excel.StreamingSheetWriter;
import io.github.luckybearbear.forge.platform.security.TenantContextHolder;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeFileEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskRepository;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeTaskStatus;
import io.github.luckybearbear.forge.service.exchange.spi.ExchangeModels;
import io.github.luckybearbear.forge.service.exchange.spi.ExportModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;
import java.util.function.BiConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 导出执行管线（spec §6.4）：markRunning → {@link ExportModel#count}（-1 = 未知，进度退化为已写
 * 行数）→ {@link ExportModel#fetchPage} 分页循环写 {@link StreamingSheetWriter}（SXSSF 滑动窗口
 * 内存有界；autoCloseStream(false)，流生命周期归本类——finish 落盘收尾）→ 产物 store
 * （文件名 {@code 导出_<modelKey>_<taskId>.xlsx}）→ 关联任务行 → finish(SUCCESS) + 发布
 * {@link ExchangeTaskCompleted}。
 *
 * <p><b>页间隙取消观测</b>：每页取数前探针读任务状态，CANCELED 即停（行已被取消方迁移，无终态
 * 迁移/事件）；行不可见同样视为停止。事务单元与计数语义同 {@link ExchangeImportRunner}
 * （TransactionTemplate 短事务：起步/逐页进度/终态+事件；终值取本地累计，不回读实体计数列）。
 *
 * <p>产物经内存缓冲后 store（StorageClient 接口为流式入参的缓冲语义），大小受
 * forge.exchange.max-file-size-bytes 封顶——超限 store 抛 EXCH-0415 → 任务 FAILED（诚实失败）。
 */
@Service
public class ExchangeExportRunner {

    private static final Logger log = LoggerFactory.getLogger(ExchangeExportRunner.class);

    private final ExchangeTaskRepository tasks;
    private final ExchangeModelRegistry registry;
    private final ExchangeFileService fileService;
    private final ExchangeProperties properties;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;

    public ExchangeExportRunner(ExchangeTaskRepository tasks, ExchangeModelRegistry registry,
            ExchangeFileService fileService, ExchangeProperties properties,
            TransactionTemplate transactions, ApplicationEventPublisher events) {
        this.tasks = tasks;
        this.registry = registry;
        this.fileService = fileService;
        this.properties = properties;
        this.transactions = transactions;
        this.events = events;
    }

    /** 执行导出任务（worker 线程，租户上下文由执行器重放）；异常 → finish(FAILED, 消息)。 */
    public void run(String taskId) {
        ExchangeTaskEntity task = tasks.findById(taskId)
                .orElseThrow(() -> new IllegalStateException("exchange task not found: " + taskId));
        TenantContextHolder.setTenantId(task.getTenantId());
        Counters counters = new Counters();
        try {
            if (markRunning(taskId) == 0) {
                log.info("导出任务已被并发迁移（取消/终态），执行器退出: {}", taskId);
                return;
            }
            doExport(task, registry.exportModel(task.getModelKey()), counters);
        } catch (Exception e) {
            log.error("导出任务执行失败: {}", taskId, e);
            finishAndPublish(task, ExchangeTaskStatus.FAILED, counters, messageOf(e));
        } finally {
            TenantContextHolder.clear();
        }
    }

    // ---------------------------------------------------------------- 管线

    private <T> void doExport(ExchangeTaskEntity task, ExportModel<T> model, Counters counters) {
        long total = model.count(); // -1 = 未知：进度退化为已写行数（count>=0 时写满即止）
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        StreamingSheetWriter<T> writer = new StreamingSheetWriter<>(rowTypeOf(model), out,
                ExchangeModels.providers(registry.providersOf(rowTypeOf(model))));
        try {
            long offset = 0;
            int limit = properties.getChunkSize();
            while (true) {
                if (cancelObserved(task.getId())) {
                    log.info("导出任务已取消，页间隙退出（行已是 CANCELED，无终态迁移）: {}", task.getId());
                    return;
                }
                List<T> page = model.fetchPage(offset, limit);
                if (page.isEmpty()) {
                    break;
                }
                writer.writeBatch(page);
                counters.add(page.size(), page.size(), 0);
                bumpProgress(task.getId(), page.size(), page.size(), 0);
                if (properties.getMaxRows() > 0 && counters.success > properties.getMaxRows()) {
                    throw new IllegalStateException(
                            "导出行数超出上限 " + properties.getMaxRows());
                }
                if (total >= 0 && counters.success >= total) {
                    break;
                }
                if (page.size() < limit) {
                    break; // 短页 = 末页
                }
                offset += page.size();
            }
        } finally {
            writer.finish(); // 幂等收尾：正常/异常路径均刷出并释放 SXSSF 临时资源
        }
        ExchangeFileEntity result = fileService.store(new ByteArrayInputStream(out.toByteArray()),
                "导出_" + task.getModelKey() + "_" + task.getId() + ".xlsx",
                ExchangeImportRunner.XLSX_CONTENT_TYPE);
        attach(task.getId(), ExchangeTaskEntity::setResultFileId, result.getId());
        finishAndPublish(task, ExchangeTaskStatus.SUCCESS, counters, null);
    }

    // ---------------------------------------------------------------- 状态机短事务单元

    /** PENDING→RUNNING 起步迁移；0 行 = 已被取消/终态。 */
    private int markRunning(String taskId) {
        Integer updated = transactions.execute(status -> tasks.markRunning(taskId, Instant.now()));
        return updated == null ? 0 : updated;
    }

    /** 每页进度增量（processed/success 均为已写行数增量；导出无错误行）。 */
    private void bumpProgress(String taskId, long processed, long success, long error) {
        transactions.executeWithoutResult(
                status -> tasks.bumpProgress(taskId, processed, success, error));
    }

    /** 终态迁移 + 完成事件（同一事务，AFTER_COMMIT 投递）；0 行（已取消/终态）不发布。 */
    private void finishAndPublish(ExchangeTaskEntity task, ExchangeTaskStatus status,
            Counters counters, String errorMessage) {
        String message = truncate(errorMessage);
        transactions.executeWithoutResult(txStatus -> {
            if (tasks.finish(task.getId(), status, counters.processed, counters.success,
                    counters.error, message, Instant.now()) == 1) {
                events.publishEvent(new ExchangeTaskCompleted(task.getTenantId(), task.getId(),
                        task.getType().name(), task.getModelKey(), status.name(),
                        counters.success, counters.error, Instant.now()));
            } else {
                log.info("导出任务终态迁移 0 行（已被取消/已终态），跳过完成事件: {}", task.getId());
            }
        });
    }

    /** 产物文件 id 关联回任务行（新事务重读-改-存；时序在 finish 前，状态守卫仍 RUNNING）。 */
    private void attach(String taskId, BiConsumer<ExchangeTaskEntity, String> setter, String fileId) {
        if (fileId == null) {
            return;
        }
        transactions.executeWithoutResult(txStatus -> tasks.findById(taskId).ifPresent(fresh -> {
            setter.accept(fresh, fileId);
            tasks.save(fresh);
        }));
    }

    /** 取消探针：行不可见（软删/跨租户异常）同样视为停止信号。 */
    private boolean cancelObserved(String taskId) {
        return tasks.findById(taskId)
                .map(task -> task.getStatus() == ExchangeTaskStatus.CANCELED)
                .orElse(true);
    }

    // ---------------------------------------------------------------- 内部

    @SuppressWarnings("unchecked")
    private static <T> Class<T> rowTypeOf(ExportModel<T> model) {
        return (Class<T>) model.meta().rowType();
    }

    private static String messageOf(Exception e) {
        return e.getMessage() != null ? e.getMessage() : e.toString();
    }

    private static String truncate(String message) {
        if (message == null || message.length() <= 1024) {
            return message;
        }
        return message.substring(0, 1024);
    }

    /** 运行器本地计数（终值来源；不回读实体计数列）。 */
    private static final class Counters {
        private long processed;
        private long success;
        private long error;

        void add(long processed, long success, long error) {
            this.processed += processed;
            this.success += success;
            this.error += error;
        }
    }
}
